package com.example.doan1.sensor

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.doan1.presentation.MainActivity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.ml.TfliteEcgClassifier
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sin

data class HeartRateData(
    val bpm: Int = 0,
    val accuracy: Int = 0,
    val isMeasuring: Boolean = false,
    val isSensorAvailable: Boolean = true,
    val isSimulated: Boolean = false,
    val isOffBody: Boolean = false,
    val isEcgLeadContact: Boolean = false,
    val isSamsungBioActiveActive: Boolean = false,
    val statusMessage: String = "Sẵn sàng đo ECG",
    val totalBeatsAnalyzed: Int = 0,
    val sessionElapsedSeconds: Int = 0,
    val sessionTargetSeconds: Int = 30,
    val isSessionActive: Boolean = false,
    val isSessionCompleted: Boolean = false,
    val isPoorFitOrFlatline: Boolean = false,
    val hrvResult: HrvResult? = null,
    val activeModelId: String = "ecg_1d_cnn",
    val activeModelName: String = "ECG 1D-CNN (Chẩn đoán loạn nhịp)"
)

class HeartRateSensorManager(private val context: Context) : 
    SensorEventListener, 
    MessageClient.OnMessageReceivedListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    
    // Cảm biến phát hiện tiếp xúc cơ thể trên Wear OS
    @Suppress("DEPRECATION")
    private val offBodySensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val classifier = TfliteEcgClassifier(context)
    private val messageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)

    // Bộ xử lý tín hiệu ECG thời gian thực (Butterworth 0.5 - 45 Hz + Decimation 4x)
    private val signalProcessor = EcgSignalProcessor()

    // Samsung Health Tracking Service & ECG Tracker
    private var healthTrackingService: HealthTrackingService? = null
    private var ecgTracker: HealthTracker? = null
    private var isSamsungServiceConnected = false

    private val _heartRateData = MutableStateFlow(
        HeartRateData(
            isSensorAvailable = true,
            isOffBody = false,
            bpm = 0,
            statusMessage = "Sẵn sàng đo ECG",
            activeModelId = classifier.activeModelId,
            activeModelName = classifier.activeModelName
        )
    )
    val heartRateData: StateFlow<HeartRateData> = _heartRateData.asStateFlow()

    private val TAG = "EcgSensor"
    private val maxPoints = 360
    private val _waveformPoints = MutableStateFlow<List<Float>>(List(maxPoints) { 0.5f })
    val waveformPoints: StateFlow<List<Float>> = _waveformPoints.asStateFlow()

    private val _classificationResult = MutableStateFlow(
        EcgClassificationResult(
            classId = 0,
            label = "Đang khởi tạo phân đoạn...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
    )
    val classificationResult: StateFlow<EcgClassificationResult> = _classificationResult.asStateFlow()

    private val _isPhoneConnected = MutableStateFlow(false)
    val isPhoneConnected: StateFlow<Boolean> = _isPhoneConnected.asStateFlow()

    @Volatile
    private var cachedTargetNodeId: String? = null

    private var simBeatCounter = 0

    private val SPP_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    private var bluetoothServerSocket: BluetoothServerSocket? = null
    private var connectedClientSocket: BluetoothSocket? = null
    private var btServerJob: Job? = null
    private var btClientReceiveJob: Job? = null

    private var simulationJob: Job? = null
    private var waveformJob: Job? = null
    private var inferenceJob: Job? = null
    private var streamJob: Job? = null
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private var sessionJob: Job? = null
    private val sessionBeats = mutableListOf<FloatArray>()
    private var sessionSampleBeat: FloatArray? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    @Volatile
    private var lastEventTimeMs: Long = 0L

    @Volatile
    private var lastLeadContactTimeMs: Long = 0L

    @Volatile
    private var lastKnownLeadOff: Int = 5 // 5 = hở mạch / thả tay, 0 = tiếp xúc ngón tay

    @Volatile
    private var lastUiWaveformEmitTimeMs: Long = 0L

    // Bộ đệm dự phòng khi chạy fallback / simulation
    private val fallbackBuffer = ArrayDeque<Float>(maxPoints)

    private val offlinePrefs by lazy { context.getSharedPreferences("ecg_watch_offline_cache", Context.MODE_PRIVATE) }
    @Volatile
    private var lastMotionVibrateTimeMs = 0L

    private val samsungConnectionListener = object : ConnectionListener {
        override fun onConnectionSuccess() {
            Log.i(TAG, "Samsung HealthTrackingService kết nối THÀNH CÔNG!")
            isSamsungServiceConnected = true
            startSamsungEcgTracker()
        }

        override fun onConnectionEnded() {
            Log.w(TAG, "Samsung HealthTrackingService đã ngắt kết nối")
            isSamsungServiceConnected = false
            ecgTracker = null
        }

        override fun onConnectionFailed(exception: HealthTrackerException?) {
            val code = exception?.errorCode ?: -1
            val errorMsg = when (code) {
                HealthTrackerException.PACKAGE_NOT_INSTALLED -> "Chưa cài Health Sensor Service trên đồng hồ"
                HealthTrackerException.OLD_PLATFORM_VERSION -> "Cần cập nhật Health Sensor Service trên Watch"
                else -> "Lỗi kết nối Samsung SDK ($code): ${exception?.message}"
            }
            Log.e(TAG, "onConnectionFailed: $errorMsg", exception)
            isSamsungServiceConnected = false
            ecgTracker = null
            _heartRateData.value = _heartRateData.value.copy(
                isSamsungBioActiveActive = false,
                statusMessage = errorMsg
            )
            // Dịch vụ Samsung Health không sẵn sàng -> Fallback sang cảm biến chuẩn
            startStandardSensors()
        }
    }

    private val samsungEcgListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(dataPoints: List<DataPoint>) {
            // Khi người dùng đã đo xong (đang ở màn hình kết quả): NGẮT NGƯNG ĐO TIẾP!
            if (_heartRateData.value.isSessionCompleted) {
                return
            }

            var contactDetected = false
            val currentTime = System.currentTimeMillis()

            for (point in dataPoints) {
                // LEAD_OFF: 0 = tiếp xúc ngón tay vào phím kim loại, 5 = hở mạch (thả tay), -1 = trạng thái không đổi
                val leadOff = point.getValue(ValueKey.EcgSet.LEAD_OFF)
                if (leadOff != null && leadOff >= 0) {
                    lastKnownLeadOff = leadOff
                }
                if (lastKnownLeadOff == 0) {
                    contactDetected = true
                    val ecgMv: Float? = point.getValue(ValueKey.EcgSet.ECG_MV)
                    if (ecgMv != null && !ecgMv.isNaN() && !ecgMv.isInfinite()) {
                        signalProcessor.processSample(ecgMv, currentTime)
                    }
                }
            }

            val wasLeadContact = _heartRateData.value.isEcgLeadContact
            val wasCompleted = _heartRateData.value.isSessionCompleted

            if (contactDetected) {
                lastLeadContactTimeMs = currentTime
                lastEventTimeMs = currentTime

                val hr = _heartRateData.value
                // Chỉ bắt đầu phiên đo mới nếu chưa hoàn tất đo trước đó
                if (!wasLeadContact || (!wasCompleted && !hr.isSessionActive && sessionJob?.isActive != true)) {
                    if (hr.isSessionActive && hr.sessionElapsedSeconds > 0 && !wasCompleted) {
                        // Người dùng chạm lại trong thời gian ân hạn (< 2.5s): Tiếp tục phiên đo hiện tại mà không reset về 0s!
                        _heartRateData.value = hr.copy(
                            isMeasuring = true,
                            isOffBody = false,
                            isSimulated = false,
                            isEcgLeadContact = true,
                            isSamsungBioActiveActive = true,
                            statusMessage = "Đang đo: ${hr.sessionElapsedSeconds}/${hr.sessionTargetSeconds}s"
                        )
                        broadcastMeasurementState()
                    } else {
                        // Bắt đầu phiên đo mới hoàn toàn
                        startFreshMeasurementSession()
                    }
                } else if (!wasCompleted) {
                    // Đang giữ tay liên tục trong phiên đo
                    val estBpm = signalProcessor.getEstimatedBpm()
                    val isMotionNoise = signalProcessor.isMotionArtifactPresent()
                    if (isMotionNoise && currentTime - lastMotionVibrateTimeMs >= 4500L) {
                        lastMotionVibrateTimeMs = currentTime
                        vibrateShort()
                    }
                    val currentStatus = if (isMotionNoise) {
                        "Giữ yên ngón tay • Thả lỏng cánh tay"
                    } else {
                        "Đang đo: ${_heartRateData.value.sessionElapsedSeconds}/${_heartRateData.value.sessionTargetSeconds}s"
                    }
                    _heartRateData.value = _heartRateData.value.copy(
                        bpm = estBpm,
                        isMeasuring = true,
                        isOffBody = false,
                        isSimulated = false,
                        isEcgLeadContact = true,
                        isSamsungBioActiveActive = true,
                        statusMessage = currentStatus
                    )
                }

                // Cập nhật đồ thị giao diện ~33 fps (30ms), tránh nghẽn luồng Compose trên Wear OS
                if (currentTime - lastUiWaveformEmitTimeMs >= 30L) {
                    lastUiWaveformEmitTimeMs = currentTime
                    _waveformPoints.value = signalProcessor.getDisplayPoints()
                }
            } else {
                // contactDetected == false (Ngón tay tạm thời không tiếp xúc điện cực)
                val timeSinceContact = currentTime - lastLeadContactTimeMs
                if (wasCompleted) {
                    // Phiên trước đã hoàn tất 30s, người dùng nhấc tay ra:
                    // Giữ kết quả để người dùng xem, cập nhật isEcgLeadContact = false để lần chạm kế tiếp kích hoạt phiên đo mới
                    if (_heartRateData.value.isEcgLeadContact) {
                        _heartRateData.value = _heartRateData.value.copy(isEcgLeadContact = false)
                        broadcastMeasurementState()
                    }
                } else {
                    // Đang đo dở: Áp dụng thời gian ân hạn 2.5 giây chống rung tay / da khô
                    if (_heartRateData.value.isEcgLeadContact) {
                        _heartRateData.value = _heartRateData.value.copy(
                            isEcgLeadContact = false,
                            statusMessage = "Giữ yên ngón tay trên nút Home"
                        )
                        broadcastMeasurementState()
                    }
                    if (timeSinceContact >= 2500L) {
                        // Người dùng thực sự đã nhấc tay ra khỏi đồng hồ quá 2.5s:
                        if (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0) {
                            resetSessionTimer("Mất tiếp xúc điện cực quá 2.5s - Đặt lại bộ đếm")
                        }
                    }
                }
            }
        }

        override fun onFlushCompleted() {}

        override fun onError(trackerError: HealthTracker.TrackerError) {
            Log.e(TAG, "samsungEcgListener onError: ${trackerError.name}")
            val errorMsg = when (trackerError) {
                HealthTracker.TrackerError.SDK_POLICY_ERROR -> 
                    "Chưa bật Developer Mode trong Health Sensor Service!"
                HealthTracker.TrackerError.PERMISSION_ERROR -> 
                    "Thiếu quyền cảm biến BioActive!"
            }
            _heartRateData.value = _heartRateData.value.copy(
                isSamsungBioActiveActive = false,
                statusMessage = errorMsg
            )
        }
    }

    var isCharging: Boolean = false
        private set

    private val powerReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: android.content.Intent?) {
            when (intent?.action) {
                android.content.Intent.ACTION_POWER_CONNECTED -> {
                    Log.i(TAG, "Đồng hồ cắm sạc pin -> Kích hoạt chế độ tiết kiệm năng lượng tối đa")
                    enterChargingMode()
                }
                android.content.Intent.ACTION_POWER_DISCONNECTED -> {
                    Log.i(TAG, "Đồng hồ đã ngắt sạc pin")
                    exitChargingMode()
                }
            }
        }
    }

    init {
        repeat(maxPoints) { fallbackBuffer.add(0.5f) }
        signalProcessor.onBeatSegmented = { beat200 ->
            val hr = _heartRateData.value
            if (hr.isSessionActive && !hr.isSessionCompleted) {
                synchronized(sessionBeats) {
                    sessionBeats.add(beat200.clone())
                    if (sessionSampleBeat == null) {
                        sessionSampleBeat = beat200.clone()
                    }
                }
                val nextCount = _heartRateData.value.totalBeatsAnalyzed + 1
                _heartRateData.value = _heartRateData.value.copy(totalBeatsAnalyzed = nextCount)
            }
        }
        messageClient.addListener(this)
        try {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_POWER_CONNECTED)
                addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            }
            context.registerReceiver(powerReceiver, filter)
        } catch (_: Exception) {}

        isCharging = isDeviceCharging()
        if (isCharging) {
            enterChargingMode()
        }
    }

    fun isDeviceCharging(): Boolean {
        return try {
            val ifilter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = context.registerReceiver(null, ifilter)
            val status = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                   status == android.os.BatteryManager.BATTERY_STATUS_FULL
        } catch (_: Exception) {
            false
        }
    }

    fun enterChargingMode() {
        isCharging = true
        stopSamsungEcgTracker()
        pauseBackgroundJobs()
        _heartRateData.value = _heartRateData.value.copy(
            bpm = 0,
            isMeasuring = false,
            isOffBody = true,
            isEcgLeadContact = false,
            isSessionActive = false,
            statusMessage = "Đang sạc pin • Tạm dừng cảm biến"
        )
        broadcastMeasurementState()
    }

    fun exitChargingMode() {
        isCharging = false
        if (!_heartRateData.value.isOffBody) {
            startListening()
        } else {
            _heartRateData.value = _heartRateData.value.copy(
                statusMessage = "Đã ngắt sạc • Đeo vào tay để đo ECG"
            )
            broadcastMeasurementState()
        }
    }

    fun pauseBackgroundJobs() {
        streamJob?.cancel()
        streamJob = null
        inferenceJob?.cancel()
        inferenceJob = null
        waveformJob?.cancel()
        waveformJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    fun onResume() {
        isCharging = isDeviceCharging()
        if (!isCharging) {
            refreshConnectedNodes()
            startBluetoothServer()
            startHeartbeatSender()
            if (!_heartRateData.value.isSessionCompleted) {
                startListening()
            }
        }
    }

    fun onPause() {
        pauseBackgroundJobs()
    }

    fun onStop() {
        stopSamsungEcgTracker()
        stopListening()
        pauseBackgroundJobs()
        stopBluetoothServer()
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    fun dismissSessionResult() {
        signalProcessor.reset()
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionSampleBeat = null
        }
        synchronized(fallbackBuffer) {
            fallbackBuffer.clear()
            repeat(maxPoints) { fallbackBuffer.add(0.5f) }
            _waveformPoints.value = fallbackBuffer.toList()
        }
        _heartRateData.value = _heartRateData.value.copy(
            isSessionCompleted = false,
            isPoorFitOrFlatline = false,
            isSessionActive = false,
            isMeasuring = false,
            sessionElapsedSeconds = 0,
            bpm = 0,
            totalBeatsAnalyzed = 0,
            isEcgLeadContact = false,
            statusMessage = "Sẵn sàng đo ECG",
            hrvResult = null
        )
        // Khi người dùng ấn ĐO LẠI: Khởi động lại lắng nghe cảm biến để sẵn sàng cho lần chạm nút Home tiếp theo
        if (!isCharging && !_heartRateData.value.isOffBody) {
            startListening(forceSimulation = false)
        }
        broadcastMeasurementState()
    }

    /**
     * Đóng màn hình hướng dẫn cách đeo đồng hồ và đặt lại trạng thái đo sẵn sàng
     */
    fun dismissFitGuide() {
        signalProcessor.reset()
        signalProcessor.resetFlatline()
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionSampleBeat = null
        }
        _heartRateData.value = _heartRateData.value.copy(
            isPoorFitOrFlatline = false,
            isSessionCompleted = false,
            isSessionActive = false,
            isMeasuring = false,
            sessionElapsedSeconds = 0,
            bpm = 0,
            totalBeatsAnalyzed = 0,
            isEcgLeadContact = false,
            statusMessage = "Sẵn sàng đo ECG",
            hrvResult = null
        )
        if (!isCharging && !_heartRateData.value.isOffBody) {
            startListening(forceSimulation = false)
        }
        broadcastMeasurementState()
    }

    /**
     * Phương thức giả lập kích hoạt cảnh báo đồ thị phẳng (phục vụ test và demo)
     */
    fun mockTriggerFlatlineGuide() {
        resetSessionTimer("Đồ thị phẳng (Giả lập)")
        stopSamsungEcgTracker()
        _heartRateData.value = _heartRateData.value.copy(
            isMeasuring = false,
            isSessionActive = false,
            isSessionCompleted = false,
            isPoorFitOrFlatline = true,
            isEcgLeadContact = false,
            bpm = 0,
            statusMessage = "Đồ thị phẳng: Điều chỉnh cách đeo đồng hồ"
        )
        vibrateDouble()
        broadcastMeasurementState()
    }

    fun mockCompleteSession(isNormal: Boolean = true, bpm: Int = 72) {
        val result = EcgClassificationResult(
            classId = if (isNormal) 0 else 1,
            aamiClass = if (isNormal) "N" else "V",
            label = if (isNormal) "Nhịp tim bình thường" else "Ngoại tâm thu thất",
            confidence = 0.98f,
            latencyMs = 12L,
            isNormal = isNormal,
            probabilities = floatArrayOf(0.98f, 0.01f, 0.01f, 0f, 0f),
            simpleDescription = if (isNormal) "Không phát hiện dấu hiệu loạn nhịp" else "Phát hiện nhịp co bóp sớm thất",
            adviceText = "Tham khảo ý kiến bác sĩ chuyên khoa nếu có triệu chứng mệt mỏi, khó thở hoặc đánh trống ngực."
        )
        _classificationResult.value = result
        _heartRateData.value = _heartRateData.value.copy(
            bpm = bpm,
            totalBeatsAnalyzed = 34,
            isSessionActive = false,
            isSessionCompleted = true,
            statusMessage = "Đã hoàn tất phân tích 1D-CNN",
            hrvResult = signalProcessor.getHrvResult()
        )
        vibrateDouble()
    }

    fun postSessionNotification(finalResult: EcgClassificationResult, avgBpm: Int) {
        try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "ecg_results_channel"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Kết quả đo ECG",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Thông báo kết quả sau khi hoàn thành đo ECG"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 160, 100, 160)
                }
                notificationManager.createNotificationChannel(channel)
            }

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle("ECG: ${finalResult.label}")
                .setContentText("$avgBpm BPM • ${finalResult.simpleDescription}")
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    "Nhịp tim: $avgBpm BPM (30s)\nKết luận: ${finalResult.label}\n${finalResult.simpleDescription}\n${finalResult.adviceText}"
                ))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            notificationManager.notify(1001, notification)
        } catch (_: Exception) {}
    }

    private fun refreshConnectedNodes() {
        if (cachedTargetNodeId != null && _isPhoneConnected.value) {
            flushPendingOfflineSessions()
            return
        }
        try {
            nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                val first = nodes.firstOrNull()
                if (first != null) {
                    cachedTargetNodeId = first.id
                    _isPhoneConnected.value = true
                    flushPendingOfflineSessions()
                }
            }
        } catch (_: Exception) {}
    }

    fun release() {
        try {
            context.unregisterReceiver(powerReceiver)
        } catch (_: Exception) {}
        messageClient.removeListener(this)
        stopListening()
        heartbeatJob?.cancel()
        stopBluetoothServer()
        disconnectSamsungHealthService()
    }

    fun startListening(forceSimulation: Boolean = false) {
        if (forceSimulation) {
            startSimulation()
            return
        }
        if (isDeviceCharging()) {
            enterChargingMode()
            return
        }
        // isOffBody check removed — đo ngay khi chạm nút, không chặn

        // Đảm bảo Bluetooth Server Socket luôn lắng nghe khi cảm biến hoạt động (tránh ngắt kết nối nếu đang chạy)
        if (bluetoothServerSocket == null || btServerJob?.isActive != true) {
            startBluetoothServer()
        }
        refreshConnectedNodes()

        _heartRateData.value = _heartRateData.value.copy(
            isMeasuring = true,
            isSimulated = false,
            isOffBody = false,
            isEcgLeadContact = false,
            bpm = 0,
            statusMessage = "Sẵn sàng đo ECG"
        )

        // Ưu tiên 1: Kết nối Samsung Health Sensor SDK cho Galaxy Watch
        connectSamsungHealthService()

        // Đồng thời đăng ký cảm biến chuẩn làm lớp bảo vệ dự phòng
        startStandardSensors()
        startWatchdog()
        startInferenceLoop()
        startRealtimeStreaming()
        broadcastMeasurementState()
    }

    fun stopListening() {
        stopSamsungEcgTracker()

        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {}

        simulationJob?.cancel()
        simulationJob = null

        waveformJob?.cancel()
        waveformJob = null

        inferenceJob?.cancel()
        inferenceJob = null

        streamJob?.cancel()
        streamJob = null

        watchdogJob?.cancel()
        watchdogJob = null

        // Giữ lại kết quả hoàn thành nếu người dùng vừa hoàn tất phiên đo
        val wasCompleted = _heartRateData.value.isSessionCompleted
        if (!wasCompleted) {
            resetSessionTimer("Đã dừng đo")
            signalProcessor.reset()
            resetToOffWristState("Đã dừng đo")
        }
        broadcastMeasurementState()
    }

    private fun connectSamsungHealthService() {
        if (healthTrackingService != null && isSamsungServiceConnected) {
            startSamsungEcgTracker()
            return
        }

        try {
            healthTrackingService = HealthTrackingService(samsungConnectionListener, context)
            healthTrackingService?.connectService()
        } catch (e: Exception) {
            isSamsungServiceConnected = false
        }
    }

    private fun disconnectSamsungHealthService() {
        try {
            stopSamsungEcgTracker()
            healthTrackingService?.disconnectService()
        } catch (_: Exception) {}
        healthTrackingService = null
        isSamsungServiceConnected = false
    }

    private fun startSamsungEcgTracker() {
        val service = healthTrackingService ?: return
        try {
            val capability = service.trackingCapability
            val supportedTypes = capability.supportHealthTrackerTypes
            Log.i(TAG, "Danh sách cảm biến được hỗ trợ: ${supportedTypes.map { it.name }}")

            val targetType = when {
                supportedTypes.contains(HealthTrackerType.ECG_ON_DEMAND) -> HealthTrackerType.ECG_ON_DEMAND
                supportedTypes.contains(HealthTrackerType.ECG) -> HealthTrackerType.ECG
                else -> null
            }

            if (targetType != null) {
                Log.i(TAG, "Đang khởi tạo HealthTracker với type: ${targetType.name}")
                ecgTracker = service.getHealthTracker(targetType)
                ecgTracker?.setEventListener(samsungEcgListener)

                _heartRateData.value = _heartRateData.value.copy(
                    isSamsungBioActiveActive = true,
                    isOffBody = false,
                    statusMessage = "Sẵn sàng đo ECG"
                )
            } else {
                val msg = "Đồng hồ chưa hỗ trợ ECG SDK (Có sẵn: ${supportedTypes.map { it.name }})"
                Log.w(TAG, msg)
                _heartRateData.value = _heartRateData.value.copy(
                    isSamsungBioActiveActive = false,
                    statusMessage = msg
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi startSamsungEcgTracker: ${e.message}", e)
            _heartRateData.value = _heartRateData.value.copy(
                isSamsungBioActiveActive = false,
                statusMessage = "Lỗi khởi động ECG: ${e.message}"
            )
        }
    }

    private fun stopSamsungEcgTracker() {
        try {
            ecgTracker?.unsetEventListener()
        } catch (_: Exception) {}
        ecgTracker = null
    }

    private fun startStandardSensors() {
        offBodySensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        // TYPE_LOW_LATENCY_OFFBODY_DETECT — bỏ qua, không dừng phiên đo khi cảm biến báo off-body
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            return
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        _heartRateData.value = _heartRateData.value.copy(accuracy = accuracy)
    }

    override fun onMessageReceived(event: MessageEvent) {
        cachedTargetNodeId = event.sourceNodeId
        _isPhoneConnected.value = true
        when (event.path) {
            "/handshake_request" -> {
                _isPhoneConnected.value = true
                vibrateShort()
                sendHandshakeAck(event.sourceNodeId)
                flushPendingOfflineSessions()
            }
            "/ping_test" -> {
                _isPhoneConnected.value = true
                vibrateDouble()
                sendHandshakeAck(event.sourceNodeId)
                flushPendingOfflineSessions()
            }
            "/disconnect" -> {
                _isPhoneConnected.value = false
            }
            "/start_measurement" -> {
                vibrateShort()
                startListening(forceSimulation = false)
            }
            "/stop_measurement" -> {
                vibrateShort()
                stopListening()
            }
            "/restart_session" -> {
                vibrateShort()
                restartSession()
            }
            "/set_simulation_mode" -> {
                val dataStr = String(event.data, Charsets.UTF_8)
                val enable = try {
                    JSONObject(dataStr).optBoolean("enable", false)
                } catch (_: Exception) {
                    dataStr.contains("true", ignoreCase = true)
                }
                vibrateShort()
                if (enable) {
                    startListening(forceSimulation = true)
                } else {
                    startListening(forceSimulation = false)
                }
            }
            "/model_transfer_start" -> {
                val json = JSONObject(String(event.data, Charsets.UTF_8))
                handleModelTransferStart(json, event.sourceNodeId, null)
            }
            "/model_transfer_chunk" -> {
                val json = JSONObject(String(event.data, Charsets.UTF_8))
                handleModelTransferChunk(json, event.sourceNodeId, null)
            }
            "/model_transfer_complete" -> {
                val json = JSONObject(String(event.data, Charsets.UTF_8))
                handleModelTransferComplete(json, event.sourceNodeId, null)
            }
            "/model_reset_default" -> {
                handleModelResetDefault(event.sourceNodeId, null)
            }
        }
    }

    private fun sendHandshakeAck(targetNodeId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val hr = _heartRateData.value
                val payload = JSONObject().apply {
                    put("watchName", "Galaxy Watch 7")
                    put("status", hr.statusMessage)
                    put("isMeasuring", hr.isMeasuring)
                    put("isOffBody", hr.isOffBody)
                    put("bpm", hr.bpm)
                    put("isBioActive", hr.isSamsungBioActiveActive)
                    put("isEcgLeadContact", hr.isEcgLeadContact)
                    put("isSimulated", hr.isSimulated)
                    put("totalBeats", hr.totalBeatsAnalyzed)
                    put("sessionElapsedSeconds", hr.sessionElapsedSeconds)
                    put("sessionTargetSeconds", hr.sessionTargetSeconds)
                    put("isSessionActive", hr.isSessionActive)
                    put("isSessionCompleted", hr.isSessionCompleted)
                    put("activeModelId", classifier.activeModelId)
                    put("activeModelName", classifier.activeModelName)
                    put("timestamp", System.currentTimeMillis())
                }.toString().toByteArray(Charsets.UTF_8)

                messageClient.sendMessage(targetNodeId, "/handshake_ack", payload)
            } catch (_: Exception) {}
        }
    }

    private fun vibrateShort() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(120)
            }
        } catch (_: Exception) {}
    }

    private fun vibrateDouble() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val timings = longArrayOf(0, 160, 100, 160)
                val amplitudes = intArrayOf(0, 220, 0, 220)
                vibrator?.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 160, 100, 160), -1)
            }
        } catch (_: Exception) {}
    }

    private fun startHeartbeatSender() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                if (isCharging) {
                    delay(5000)
                    continue
                }
                refreshConnectedNodes()
                val hr = _heartRateData.value
                val json = JSONObject().apply {
                    put("path", "/watch_status")
                    put("status", hr.statusMessage)
                    put("isOffBody", hr.isOffBody)
                    put("isMeasuring", hr.isMeasuring)
                    put("bpm", hr.bpm)
                    put("isBioActive", hr.isSamsungBioActiveActive)
                    put("isEcgLeadContact", hr.isEcgLeadContact)
                    put("isSimulated", hr.isSimulated)
                    put("totalBeats", hr.totalBeatsAnalyzed)
                    put("sessionElapsedSeconds", hr.sessionElapsedSeconds)
                    put("sessionTargetSeconds", hr.sessionTargetSeconds)
                    put("isSessionActive", hr.isSessionActive)
                    put("isSessionCompleted", hr.isSessionCompleted)
                    put("activeModelId", classifier.activeModelId)
                    put("activeModelName", classifier.activeModelName)
                    put("timestamp", System.currentTimeMillis())
                }
                val jsonString = json.toString()
                val payload = jsonString.toByteArray(Charsets.UTF_8)

                val targetId = cachedTargetNodeId
                if (targetId != null) {
                    try {
                        messageClient.sendMessage(targetId, "/watch_status", payload)
                    } catch (_: Exception) {}
                } else {
                    try {
                        nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                            val first = nodes.firstOrNull()
                            if (first != null) {
                                cachedTargetNodeId = first.id
                                _isPhoneConnected.value = true
                                messageClient.sendMessage(first.id, "/watch_status", payload)
                            }
                        }
                    } catch (_: Exception) {}
                }

                sendToClientSocket(jsonString)

                val heartbeatDelay = if (hr.isMeasuring) 1500L else 3500L
                delay(heartbeatDelay)
            }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(1000)
                val isBioActive = _heartRateData.value.isSamsungBioActiveActive
                if (!_heartRateData.value.isSimulated && _heartRateData.value.isMeasuring && isBioActive) {
                    val timeSinceContact = System.currentTimeMillis() - lastLeadContactTimeMs
                    if (lastLeadContactTimeMs > 0L && timeSinceContact > 2500L && _heartRateData.value.isEcgLeadContact) {
                        if (!_heartRateData.value.isSessionCompleted && (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0)) {
                            resetSessionTimer("Mất tiếp xúc điện cực quá 2.5s - Đặt lại bộ đếm")
                        } else {
                            _heartRateData.value = _heartRateData.value.copy(
                                isEcgLeadContact = false,
                                statusMessage = "Sẵn sàng đo ECG"
                            )
                            broadcastMeasurementState()
                        }
                    }
                }
            }
        }
    }

    private fun resetToOffWristState(message: String) {
        resetSessionTimer(message)
        _heartRateData.value = _heartRateData.value.copy(
            bpm = 0,
            isOffBody = true,
            isEcgLeadContact = false,
            isSimulated = false,
            statusMessage = message
        )

        simulationJob?.cancel()
        simulationJob = null
        signalProcessor.reset()
        classifier.resetConsensus()
        synchronized(fallbackBuffer) {
            fallbackBuffer.clear()
            repeat(maxPoints) { fallbackBuffer.add(0.5f) }
            _waveformPoints.value = fallbackBuffer.toList()
        }

        _classificationResult.value = EcgClassificationResult(
            classId = 0,
            aamiClass = "N",
            label = "Đeo đồng hồ lên cổ tay",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
    }

    private fun startSimulation() {
        simulationJob?.cancel()
        _heartRateData.value = _heartRateData.value.copy(
            isOffBody = false,
            isSimulated = true
        )
        resetSessionTimer("Khởi động mô phỏng")
        simulationJob = scope.launch {
            _heartRateData.value = _heartRateData.value.copy(
                isMeasuring = true,
                isSimulated = true,
                isOffBody = false,
                isEcgLeadContact = true,
                bpm = 72,
                statusMessage = "Mô phỏng ECG"
            )
            broadcastMeasurementState()
            startSessionMeasurement()

            while (isActive) {
                delay(2000)
            }
        }
        startFallbackWaveform()
        startInferenceLoop()
        startRealtimeStreaming()
    }

    private fun startFallbackWaveform() {
        waveformJob?.cancel()
        waveformJob = scope.launch {
            var t = 0f
            while (isActive) {
                val hrData = _heartRateData.value

                if (isCharging || (!hrData.isSimulated && hrData.isOffBody) || !hrData.isMeasuring) {
                    synchronized(fallbackBuffer) {
                        if (fallbackBuffer.size != maxPoints || fallbackBuffer.any { it != 0.5f }) {
                            fallbackBuffer.clear()
                            repeat(maxPoints) { fallbackBuffer.add(0.5f) }
                            _waveformPoints.value = fallbackBuffer.toList()
                        }
                    }
                    delay(1000)
                    continue
                }

                // 1. Khi KHÔNG ở chế độ mô phỏng chủ động:
                // Tuyệt đối không sinh sóng giả lập (sin/QRS).
                // Luôn duy trì đường đẳng điện phẳng 0.5f khi mất tiếp xúc điện cực hoặc tháo đồng hồ.
                if (!hrData.isSimulated) {
                    if (!hrData.isSamsungBioActiveActive || !hrData.isEcgLeadContact) {
                        synchronized(fallbackBuffer) {
                            if (fallbackBuffer.size != maxPoints || fallbackBuffer.any { it != 0.5f }) {
                                fallbackBuffer.clear()
                                repeat(maxPoints) { fallbackBuffer.add(0.5f) }
                                _waveformPoints.value = fallbackBuffer.toList()
                            }
                        }
                    }
                    delay(300)
                    continue
                }

                // 2. Chế độ mô phỏng kiểm thử giao diện (chỉ chạy khi isSimulated = true)
                val freq = 1.25f // ~75 nhịp/phút chuẩn sinh lý y tế
                t += 0.05f

                val phase = (t * freq * 2 * Math.PI) % (2 * Math.PI)
                var y = 0.5f + 0.05f * sin(phase).toFloat()

                if (phase in 1.2..1.5) {
                    y += 0.35f * sin((phase - 1.2) / 0.3 * Math.PI).toFloat()
                } else if (phase in 1.1..1.2) {
                    y -= 0.1f
                } else if (phase in 1.5..1.6) {
                    y -= 0.12f
                }

                val normalizedY = y.coerceIn(0.05f, 0.98f)

                synchronized(fallbackBuffer) {
                    if (fallbackBuffer.size >= maxPoints) fallbackBuffer.removeFirst()
                    fallbackBuffer.addLast(normalizedY)
                    _waveformPoints.value = fallbackBuffer.toList()
                }

                delay(16)
            }
        }
    }

    private fun generateAlignedBeatWindow(forcePvc: Boolean = false): FloatArray {
        val beat = FloatArray(200) { 0.0f }
        val rPeakIdx = 50
        for (i in 0 until 180) {
            val diff = (i - rPeakIdx).toDouble()
            var v = 0.08 * kotlin.math.exp(-diff * diff / 900.0)
            if (forcePvc) {
                // Sóng ngoại tâm thu thất (PVC): QRS rộng, vọt cao và sóng T âm sâu
                v += 0.82 * kotlin.math.exp(-diff * diff / 120.0)
                v -= 0.38 * kotlin.math.exp(-(diff - 35.0) * (diff - 35.0) / 160.0)
            } else {
                // Phức hợp QRS bình thường theo chuẩn MIT-BIH
                v += 0.88 * kotlin.math.exp(-diff * diff / 36.0)
                v -= 0.14 * kotlin.math.exp(-(diff + 12.0) * (diff + 12.0) / 22.0)
                v -= 0.18 * kotlin.math.exp(-(diff - 12.0) * (diff - 12.0) / 32.0)
                v += 0.28 * kotlin.math.exp(-(diff - 55.0) * (diff - 55.0) / 260.0) // Sóng T
            }
            beat[i] = v.coerceIn(0.0, 1.0).toFloat()
        }
        return beat
    }

    private fun startInferenceLoop() {
        inferenceJob?.cancel()
        inferenceJob = scope.launch {
            while (isActive) {
                val hrData = _heartRateData.value
                val isOff = hrData.isOffBody
                val isBioActive = hrData.isSamsungBioActiveActive && hrData.isEcgLeadContact

                if (isCharging || !hrData.isMeasuring || isOff) {
                    if (isOff) {
                        _classificationResult.value = EcgClassificationResult(
                            classId = 0,
                            aamiClass = "N",
                            label = "Đeo đồng hồ lên cổ tay",
                            confidence = 0f,
                            latencyMs = 0L,
                            isNormal = true
                        )
                    }
                    delay(1000)
                    continue
                }

                if (isBioActive) {
                    val currentBeatCount = synchronized(sessionBeats) { sessionBeats.size }
                    if (hrData.isSessionActive && !hrData.isSessionCompleted) {
                        val statusText = if (currentBeatCount > 0) {
                            "Đang thu thập: ${hrData.sessionElapsedSeconds}/30s ($currentBeatCount nhịp)"
                        } else {
                            "Đang ổn định tín hiệu (${hrData.sessionElapsedSeconds}/30s)..."
                        }
                        _classificationResult.value = EcgClassificationResult(
                            classId = 0,
                            aamiClass = "N",
                            label = statusText,
                            confidence = 0f,
                            latencyMs = 0L,
                            isNormal = true
                        )
                    }
                } else if (hrData.isSimulated) {
                    if (hrData.isSessionActive && !hrData.isSessionCompleted) {
                        simBeatCounter++
                        val isPvc = (simBeatCounter % 14 == 0) // Định kỳ tạo nhịp ngoại tâm thu để kiểm thử AI
                        val beatWindow = generateAlignedBeatWindow(forcePvc = isPvc)
                        synchronized(sessionBeats) {
                            sessionBeats.add(beatWindow.clone())
                            if (sessionSampleBeat == null) {
                                sessionSampleBeat = beatWindow.clone()
                            }
                        }
                        val nextCount = _heartRateData.value.totalBeatsAnalyzed + 1
                        _heartRateData.value = _heartRateData.value.copy(totalBeatsAnalyzed = nextCount)
                        _classificationResult.value = EcgClassificationResult(
                            classId = 0,
                            aamiClass = "N",
                            label = "Mô phỏng ECG (${hrData.sessionElapsedSeconds}/30s)...",
                            confidence = 0f,
                            latencyMs = 0L,
                            isNormal = true
                        )
                    }
                } else {
                    // Đồng hồ trên tay nhưng chưa chạm nút kim loại
                    if (!hrData.isSessionCompleted) {
                        _classificationResult.value = EcgClassificationResult(
                            classId = 0,
                            aamiClass = "N",
                            label = "Chờ tiếp xúc điện cực...",
                            confidence = 0f,
                            latencyMs = 0L,
                            isNormal = true
                        )
                    }
                }
                delay(350)
            }
        }
    }

    private fun startRealtimeStreaming() {
        streamJob?.cancel()
        streamJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val hrData = _heartRateData.value
                if (hrData.isMeasuring && !hrData.isOffBody && !isCharging) {
                    val isBioActive = hrData.isSamsungBioActiveActive && hrData.isEcgLeadContact
                    if (isBioActive || hrData.isSimulated) {
                        val displayPoints = if (isBioActive) {
                            signalProcessor.getDisplayPoints()
                        } else {
                            synchronized(fallbackBuffer) { fallbackBuffer.toList() }
                        }
                        val aiRes = _classificationResult.value
                        sendEcgStreamToPhone(hrData.bpm, aiRes, displayPoints)
                        delay(90) // ~11 FPS truyền dữ liệu mượt mà, tối ưu băng thông Bluetooth SPP & RFCOMM
                        continue
                    }
                }
                delay(800)
            }
        }
    }

    fun broadcastMeasurementState() {
        scope.launch(Dispatchers.IO) {
            val hr = _heartRateData.value
            val json = JSONObject().apply {
                put("path", "/measurement_state")
                put("timestamp", System.currentTimeMillis())
                put("isMeasuring", hr.isMeasuring)
                put("bpm", hr.bpm)
                put("accuracy", hr.accuracy)
                put("status", hr.statusMessage)
                put("isOffBody", hr.isOffBody)
                put("isEcgLeadContact", hr.isEcgLeadContact)
                put("isBioActive", hr.isSamsungBioActiveActive)
                put("isSimulated", hr.isSimulated)
                put("totalBeats", hr.totalBeatsAnalyzed)
                put("sessionElapsedSeconds", hr.sessionElapsedSeconds)
                put("sessionTargetSeconds", hr.sessionTargetSeconds)
                put("isSessionActive", hr.isSessionActive)
                put("isSessionCompleted", hr.isSessionCompleted)
                put("activeModelId", classifier.activeModelId)
                put("activeModelName", classifier.activeModelName)
            }
            val jsonString = json.toString()
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            val targetId = cachedTargetNodeId
            if (targetId != null) {
                try {
                    messageClient.sendMessage(targetId, "/measurement_state", payload)
                } catch (_: Exception) {}
            } else {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/measurement_state", payload)
                        }
                    }
                } catch (_: Exception) {}
            }

            sendToClientSocket(jsonString)
        }
    }

    private fun sendEcgStreamToPhone(bpm: Int, result: EcgClassificationResult, points: List<Float>) {
        scope.launch(Dispatchers.IO) {
            val hr = _heartRateData.value
            val json = JSONObject().apply {
                put("path", "/ecg_stream")
                put("timestamp", System.currentTimeMillis())
                put("bpm", hr.bpm)
                put("accuracy", hr.accuracy)
                put("isMeasuring", hr.isMeasuring)
                put("isSimulated", hr.isSimulated)
                put("isBioActive", hr.isSamsungBioActiveActive)
                put("isOffBody", hr.isOffBody)
                put("isEcgLeadContact", hr.isEcgLeadContact)
                put("status", hr.statusMessage)
                put("totalBeats", hr.totalBeatsAnalyzed)
                put("sessionElapsedSeconds", hr.sessionElapsedSeconds)
                put("sessionTargetSeconds", hr.sessionTargetSeconds)
                put("isSessionActive", hr.isSessionActive)
                put("isSessionCompleted", hr.isSessionCompleted)
                put("activeModelId", classifier.activeModelId)
                put("activeModelName", classifier.activeModelName)
                val safeResult = if (hr.isOffBody) {
                    EcgClassificationResult(
                        classId = 0,
                        aamiClass = "N",
                        label = "Đeo đồng hồ lên cổ tay",
                        confidence = 0f,
                        latencyMs = 0L,
                        isNormal = true
                    )
                } else if (!hr.isSimulated && !hr.isEcgLeadContact) {
                    EcgClassificationResult(
                        classId = 0,
                        aamiClass = "N",
                        label = "Chờ tiếp xúc điện cực...",
                        confidence = 0f,
                        latencyMs = 0L,
                        isNormal = true
                    )
                } else {
                    result
                }
                put("aiResult", JSONObject().apply {
                    put("classId", safeResult.classId)
                    put("aamiClass", safeResult.aamiClass)
                    put("label", safeResult.label)
                    put("confidence", safeResult.confidence)
                    put("latencyMs", safeResult.latencyMs)
                    put("isNormal", safeResult.isNormal)
                    val probsArray = JSONArray()
                    for (prob in safeResult.probabilities) {
                        probsArray.put((kotlin.math.round(prob * 1000f) / 1000f).toDouble())
                    }
                    put("probabilities", probsArray)
                })
                val safePoints = if (hr.isOffBody || (!hr.isSimulated && !hr.isEcgLeadContact)) {
                    List(180) { 0.5f }
                } else if (points.size > 180) {
                    val sampled = ArrayList<Float>(180)
                    for (i in 0 until points.size step 2) {
                        sampled.add(points[i])
                    }
                    sampled
                } else {
                    points
                }
                val roundedArray = JSONArray()
                for (p in safePoints) {
                    roundedArray.put(((p * 1000f).toInt() / 1000f).toDouble())
                }
                put("waveform", roundedArray)
            }
            val jsonString = json.toString()
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            val targetId = cachedTargetNodeId
            if (targetId != null) {
                try {
                    messageClient.sendMessage(targetId, "/ecg_stream", payload)
                } catch (_: Exception) {}
            } else {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        val first = nodes.firstOrNull()
                        if (first != null) {
                            cachedTargetNodeId = first.id
                            messageClient.sendMessage(first.id, "/ecg_stream", payload)
                        }
                    }
                } catch (_: Exception) {}
            }

            sendToClientSocket(jsonString)
        }
    }

    fun startFreshMeasurementSession() {
        sessionJob?.cancel()
        sessionJob = null
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionSampleBeat = null
        }
        classifier.resetConsensus()
        signalProcessor.reset()

        _heartRateData.value = _heartRateData.value.copy(
            isMeasuring = true,
            isOffBody = false,
            isSimulated = false,
            isEcgLeadContact = true,
            isSamsungBioActiveActive = true,
            sessionElapsedSeconds = 0,
            isSessionActive = true,
            isSessionCompleted = false,
            totalBeatsAnalyzed = 0,
            bpm = 0,
            statusMessage = "Đang đo: 0/30s"
        )
        _classificationResult.value = EcgClassificationResult(
            classId = 0,
            aamiClass = "N",
            label = "Đang đo tín hiệu tim...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
        broadcastMeasurementState()
        vibrateShort()

        // Khởi động lại Tracker và Realtime Streaming nếu chưa chạy
        startSamsungEcgTracker()
        startRealtimeStreaming()
        startInferenceLoop()

        sessionJob = scope.launch {
            while (isActive) {
                delay(1000)
                val current = _heartRateData.value
                // Nếu người dùng ngưng đo hoặc tháo đồng hồ (nếu không phải chế độ mô phỏng)
                if (!current.isMeasuring || (!current.isSimulated && current.isOffBody)) {
                    resetSessionTimer("Đã ngắt tiếp xúc - Đặt lại bộ đếm về 0s")
                    break
                }
                // Nếu tạm thời mất tiếp xúc điện cực: kiểm tra thời gian ân hạn (grace period 2.5s)
                if (!current.isSimulated && !current.isEcgLeadContact) {
                    val timeSince = System.currentTimeMillis() - lastLeadContactTimeMs
                    if (timeSince >= 2500L) {
                        resetSessionTimer("Mất tiếp xúc điện cực quá 2.5s - Đặt lại bộ đếm về 0s")
                        break
                    }
                    // Tạm dừng tăng giây trong thời gian mất tiếp xúc thoáng qua, không hủy phiên đo
                    continue
                }

                val nextElapsed = current.sessionElapsedSeconds + 1
                if (nextElapsed >= current.sessionTargetSeconds) {
                    _heartRateData.value = current.copy(
                        sessionElapsedSeconds = current.sessionTargetSeconds,
                        isSessionActive = false,
                        isSessionCompleted = true,
                        statusMessage = "Hoàn thành phiên đo!"
                    )
                    broadcastMeasurementState()
                    onSessionFinished()
                    break
                } else {
                    _heartRateData.value = current.copy(
                        sessionElapsedSeconds = nextElapsed,
                        isSessionActive = true,
                        statusMessage = "Đang đo: ${nextElapsed}/${current.sessionTargetSeconds}s"
                    )
                    broadcastMeasurementState()
                }
            }
        }
    }

    private fun startSessionMeasurement() {
        startFreshMeasurementSession()
    }

    fun resetSessionTimer(reason: String = "Đặt lại bộ đếm") {
        sessionJob?.cancel()
        sessionJob = null
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionSampleBeat = null
        }
        signalProcessor.reset()
        val current = _heartRateData.value
        _heartRateData.value = current.copy(
            sessionElapsedSeconds = 0,
            isSessionActive = false,
            isSessionCompleted = false,
            isEcgLeadContact = false,
            bpm = 0,
            totalBeatsAnalyzed = 0,
            statusMessage = if (current.isOffBody) "Đeo đồng hồ lên cổ tay" else "Đặt nhẹ ngón tay lên phím trên",
            hrvResult = null
        )
        _classificationResult.value = EcgClassificationResult(
            classId = 0,
            aamiClass = "N",
            label = if (current.isOffBody) "Đeo đồng hồ lên cổ tay" else "Chờ chạm phím trên...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
        synchronized(fallbackBuffer) {
            fallbackBuffer.clear()
            repeat(maxPoints) { fallbackBuffer.add(0.5f) }
            _waveformPoints.value = fallbackBuffer.toList()
        }
        broadcastMeasurementState()
    }

    fun restartSession() {
        startFreshMeasurementSession()
    }

    private fun onSessionFinished() {
        vibrateDouble()
        val beatsToAnalyze = synchronized(sessionBeats) { sessionBeats.toList() }
        var totalBeats = beatsToAnalyze.size

        val classCounts = IntArray(5)
        val probSums = FloatArray(5)
        var totalLatency = 0L
        var confSum = 0f

        if (totalBeats > 0) {
            classifier.resetConsensus()
            for (beat in beatsToAnalyze) {
                val res = classifier.classify(beat)
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs
            }
        } else if (_heartRateData.value.isSimulated) {
            // Trường hợp mô phỏng sinh đủ 35 nhịp chuẩn
            classifier.resetConsensus()
            repeat(35) { idx ->
                val isPvc = (idx % 14 == 0)
                val beat = generateAlignedBeatWindow(forcePvc = isPvc)
                val res = classifier.classify(beat)
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs
            }
            totalBeats = 35
        } else {
            // Fallback: Lấy cửa sổ tín hiệu từ đồ thị hiển thị để phân tích qua 1D-CNN
            val displayList = signalProcessor.getDisplayPoints()
            if (displayList.size >= maxPoints) {
                val fallbackBeat = displayList.take(maxPoints).toFloatArray()
                val res = classifier.classify(fallbackBeat)
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid] = 1
                for (i in 0 until 5) {
                    probSums[i] = if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum = res.confidence
                totalLatency = res.latencyMs
                totalBeats = 1
                sessionSampleBeat = fallbackBeat
            }
        }

        val evaluatedCount = totalBeats
        val avgProbs = FloatArray(5)
        if (evaluatedCount > 0) {
            for (i in 0 until 5) avgProbs[i] = probSums[i] / evaluatedCount
        } else {
            avgProbs[0] = 1.0f
        }

        val finalClassId: Int
        val finalAami: String
        val finalLabel: String
        val isNormalSession: Boolean

        val pvcCount = classCounts[2]
        val svebCount = classCounts[1]
        val fusionCount = classCounts[3]
        val unknownCount = classCounts[4]

        val avgBpm = signalProcessor.getSessionAverageBpm()

        // Quy chuẩn phân loại y tế tương đồng Samsung Health Monitor trên Galaxy Watch:
        val simpleDesc: String
        val advice: String

        val noiseRatio = signalProcessor.getNoiseRatioInSession()

        if (evaluatedCount < 5 || noiseRatio >= 0.35f) {
            // Không đủ số nhịp hợp lệ trong 30s (< 5 nhịp) hoặc > 35% thời gian bị nhiễu cử động
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = if (noiseRatio >= 0.35f)
                "Tín hiệu bị nhiễu do cử động hoặc rung tay trong quá trình đo."
            else
                "Tín hiệu bị nhiễu do cử động hoặc điện cực tiếp xúc kém."
            advice = "Hãy tựa cẳng tay lên bàn phẳng, giữ ngón tay yên trên nút Home và thử đo lại."
            isNormalSession = true
        } else if (pvcCount >= 3 || (evaluatedCount >= 10 && pvcCount.toFloat() / evaluatedCount >= 0.10f)) {
            // Ngoại tâm thu thất đáng kể
            finalClassId = 2
            finalAami = "V"
            finalLabel = "Ngoại tâm thu thất (PVC)"
            simpleDesc = "Phát hiện $pvcCount nhịp co bóp thất sớm bất thường trong phiên đo."
            advice = "Hãy ngồi nghỉ ngơi thư giãn, tránh căng thẳng, trà/cà phê và đo lại khi nhịp thở đều."
            isNormalSession = false
        } else if (svebCount >= 3 || (evaluatedCount >= 10 && svebCount.toFloat() / evaluatedCount >= 0.10f)) {
            // Ngoại tâm thu trên thất
            finalClassId = 1
            finalAami = "S"
            finalLabel = "Ngoại tâm thu trên thất (SVEB)"
            simpleDesc = "Phát hiện $svebCount nhịp co bóp nhĩ sớm bất thường trong phiên đo."
            advice = "Hãy giữ tinh thần thư giãn, nghỉ ngơi tại chỗ và thử đo lại sau vài phút."
            isNormalSession = false
        } else if (fusionCount >= 3) {
            finalClassId = 3
            finalAami = "F"
            finalLabel = "Nhịp tim kết hợp (Fusion)"
            simpleDesc = "Phát hiện dạng sóng kết hợp giữa nhịp bình thường và ngoại tâm thu."
            advice = "Hãy giữ yên tư thế và thực hiện lại phép đo để kiểm tra thêm."
            isNormalSession = false
        } else if (unknownCount.toFloat() / evaluatedCount >= 0.50f) {
            // Nếu > 50% nhịp bị biến dạng không xác định được hình thái -> Không thể kết luận
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Hơn 50% số nhịp bị méo hoặc không rõ hình thái QRS chuẩn."
            advice = "Vui lòng làm sạch ngón tay, tựa tay lên đùi hoặc bàn và thử đo lại."
            isNormalSession = true
        } else if (pvcCount in 1..2) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang (Sinus Rhythm)"
            simpleDesc = "Không có dấu hiệu rung nhĩ. Phát hiện $pvcCount nhịp ngoại tâm thu đơn lẻ lành tính."
            advice = "Nhịp tim cơ bản ổn định và đều đặn. Tiếp tục duy trì lối sống lành mạnh."
            isNormalSession = true
        } else {
            // Nhịp tim bình thường
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang (Sinus Rhythm)"
            simpleDesc = "Không phát hiện dấu hiệu rung nhĩ. Trái tim đập với nhịp điệu đều đặn bình thường."
            advice = "Biểu hiện nhịp tim bình thường trong suốt 30 giây đo."
            isNormalSession = true
        }

        val avgConf = if (evaluatedCount > 0) (confSum / evaluatedCount).coerceIn(70f, 99.5f) else 85.0f
        val avgLatency = if (evaluatedCount > 0) totalLatency / evaluatedCount else 12L

        val finalResult = EcgClassificationResult(
            classId = finalClassId,
            aamiClass = finalAami,
            label = finalLabel,
            confidence = avgConf,
            latencyMs = avgLatency,
            isNormal = isNormalSession,
            probabilities = avgProbs,
            simpleDescription = simpleDesc,
            adviceText = advice
        )

        _classificationResult.value = finalResult
        val hrv = signalProcessor.getHrvResult()
        _heartRateData.value = _heartRateData.value.copy(
            bpm = avgBpm,
            totalBeatsAnalyzed = evaluatedCount,
            isMeasuring = false,
            isSessionActive = false,
            isSessionCompleted = true,
            isEcgLeadContact = false,
            statusMessage = "Đã hoàn tất phân tích 1D-CNN",
            hrvResult = hrv
        )

        // Ngắt ngưng đo tiếp triệt để khi hoàn tất 30s. Chỉ đo lại khi bấm nút "ĐO LẠI"!
        stopSamsungEcgTracker()
        inferenceJob?.cancel()
        inferenceJob = null
        streamJob?.cancel()
        streamJob = null
        sessionJob?.cancel()
        sessionJob = null
        simulationJob?.cancel()
        simulationJob = null

        vibrateDouble()
        // Không phát thông báo notification lên Watch theo yêu cầu, chỉ hiển thị trực tiếp trên app

        val sampleSnippet = synchronized(sessionBeats) {
            sessionSampleBeat?.toList() ?: _waveformPoints.value.take(200)
        }

        sendSessionCompletedToPhone(
            finalResult = finalResult,
            totalBeats = evaluatedCount,
            classCounts = classCounts,
            sampleSnippet = sampleSnippet
        )
    }

    private fun sendSessionCompletedToPhone(
        finalResult: EcgClassificationResult,
        totalBeats: Int,
        classCounts: IntArray,
        sampleSnippet: List<Float>
    ) {
        scope.launch(Dispatchers.IO) {
            val sdfTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            val sdfDate = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
            val now = java.util.Date()
            val timestamp = now.time

            val json = JSONObject().apply {
                put("path", "/ecg_session_completed")
                put("timestamp", timestamp)
                put("timeFormatted", sdfTime.format(now))
                put("dateFormatted", sdfDate.format(now))
                put("durationSeconds", 30)
                put("totalBeats", totalBeats)
                val finalAvgBpm = signalProcessor.getSessionAverageBpm()
                put("avgBpm", finalAvgBpm)
                put("diagnosisLabel", finalResult.label)
                put("aamiClass", finalResult.aamiClass)
                put("classId", finalResult.classId)
                put("confidence", (kotlin.math.round(finalResult.confidence * 10f) / 10f).toDouble())
                put("latencyMs", finalResult.latencyMs)
                put("isNormal", finalResult.isNormal)

                val probsArray = JSONArray()
                for (prob in finalResult.probabilities) {
                    probsArray.put((kotlin.math.round(prob * 1000f) / 1000f).toDouble())
                }
                put("probabilities", probsArray)

                val distObj = JSONObject().apply {
                    put("N", classCounts.getOrElse(0) { 0 })
                    put("S", classCounts.getOrElse(1) { 0 })
                    put("V", classCounts.getOrElse(2) { 0 })
                    put("F", classCounts.getOrElse(3) { 0 })
                    put("Q", classCounts.getOrElse(4) { 0 })
                }
                put("classDistribution", distObj)

                val snippetArray = JSONArray()
                for (p in sampleSnippet) {
                    snippetArray.put((kotlin.math.round(p * 1000f) / 1000f).toDouble())
                }
                put("sampleSnippet", snippetArray)

                // Hạng mục 3: Tính toán & đính kèm chỉ số biến thiên nhịp tim HRV (RMSSD, SDNN, Mức độ Stress)
                val hrv = signalProcessor.getHrvResult()
                put("rmssdMs", hrv.rmssdMs)
                put("sdnnMs", hrv.sdnnMs)
                put("stressLevel", hrv.stressLevel)
                put("stressScore", hrv.stressScore)
                // Hạng mục 5: Đính kèm chỉ số chất lượng tín hiệu SQI
                put("sqiScore", signalProcessor.getSignalQualityScore())
            }

            val jsonString = json.toString()
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            // Hạng mục 4: Bộ đệm Offline trên Watch - Lưu phiên đo vào cache phòng khi mất kết nối Bluetooth
            savePendingOfflineSession(jsonString)

            var sentViaWearable = false
            val targetId = cachedTargetNodeId
            if (targetId != null) {
                try {
                    messageClient.sendMessage(targetId, "/ecg_session_completed", payload)
                        .addOnSuccessListener {
                            removePendingOfflineSession(jsonString)
                        }
                    sentViaWearable = true
                } catch (_: Exception) {}
            } else {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/ecg_session_completed", payload)
                                .addOnSuccessListener {
                                    removePendingOfflineSession(jsonString)
                                }
                        }
                    }
                } catch (_: Exception) {}
            }

            sendToClientSocket(jsonString)
            flushPendingOfflineSessions()
        }
    }

    @Synchronized
    private fun savePendingOfflineSession(sessionJson: String) {
        try {
            val existing = offlinePrefs.getStringSet("pending_sessions", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
            existing.add(sessionJson)
            val trimmed = if (existing.size > 10) existing.toList().takeLast(10).toSet() else existing
            offlinePrefs.edit().putStringSet("pending_sessions", trimmed).apply()
            Log.d(TAG, "Đã lưu phiên đo vào bộ nhớ đệm offline Watch. Tổng: ${trimmed.size} phiên chờ đồng bộ.")
        } catch (_: Exception) {}
    }

    @Synchronized
    private fun removePendingOfflineSession(sessionJson: String) {
        try {
            val existing = offlinePrefs.getStringSet("pending_sessions", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
            existing.remove(sessionJson)
            offlinePrefs.edit().putStringSet("pending_sessions", existing).apply()
        } catch (_: Exception) {}
    }

    @Synchronized
    private fun flushPendingOfflineSessions() {
        scope.launch(Dispatchers.IO) {
            try {
                val pending = offlinePrefs.getStringSet("pending_sessions", emptySet()) ?: emptySet()
                if (pending.isEmpty()) return@launch
                Log.i(TAG, "Bắt đầu tự động đồng bộ ${pending.size} phiên đo offline sang điện thoại...")

                val remaining = mutableSetOf<String>()
                val targetId = cachedTargetNodeId
                val isBtSocketReady = connectedClientSocket?.isConnected == true

                for (sessionJson in pending) {
                    var sentOk = false
                    val payload = sessionJson.toByteArray(Charsets.UTF_8)
                    if (targetId != null) {
                        try {
                            messageClient.sendMessage(targetId, "/ecg_session_completed", payload)
                            sentOk = true
                        } catch (_: Exception) {}
                    }
                    if (!sentOk && isBtSocketReady) {
                        sendToClientSocket(sessionJson)
                        sentOk = true
                    }
                    if (!sentOk) {
                        remaining.add(sessionJson)
                    }
                }
                offlinePrefs.edit().putStringSet("pending_sessions", remaining).apply()
                if (remaining.isEmpty()) {
                    Log.i(TAG, "Đã đồng bộ toàn bộ các phiên offline sang điện thoại thành công!")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi khi đồng bộ offline sessions: ${e.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothServer() {
        val adapter = bluetoothAdapter ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasConnect = androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val hasAdvertise = androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_ADVERTISE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasConnect || !hasAdvertise) {
                Log.w(TAG, "Chưa đủ quyền Bluetooth để mở RFCOMM Server")
                return
            }
        }
        btServerJob?.cancel()
        btServerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    bluetoothServerSocket?.close()
                } catch (_: Exception) {}

                try {
                    val server = try {
                        adapter.listenUsingInsecureRfcommWithServiceRecord("GalaxyWatchEcg", SPP_UUID)
                    } catch (e1: Exception) {
                        adapter.listenUsingRfcommWithServiceRecord("GalaxyWatchEcg", SPP_UUID)
                    }
                    bluetoothServerSocket = server
                    Log.i(TAG, "Bluetooth RFCOMM SPP Server đã khởi động, chờ điện thoại kết nối...")

                    while (isActive) {
                        val clientSocket = try {
                            server.accept()
                        } catch (e: Exception) {
                            break
                        }
                        if (clientSocket != null) {
                            Log.i(TAG, "Điện thoại đã kết nối qua Bluetooth SPP Socket!")
                            try {
                                connectedClientSocket?.close()
                            } catch (_: Exception) {}
                            connectedClientSocket = clientSocket
                            _isPhoneConnected.value = true
                            vibrateShort()

                            sendHandshakeAckDirect(clientSocket)
                            listenToClientSocket(clientSocket)
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi Bluetooth RFCOMM Server: ${e.localizedMessage}")
                }
                delay(1000)
            }
        }
    }

    private fun stopBluetoothServer() {
        btServerJob?.cancel()
        btServerJob = null
        btClientReceiveJob?.cancel()
        btClientReceiveJob = null
        try {
            connectedClientSocket?.close()
        } catch (_: Exception) {}
        connectedClientSocket = null
        try {
            bluetoothServerSocket?.close()
        } catch (_: Exception) {}
        bluetoothServerSocket = null
    }

    private fun listenToClientSocket(socket: BluetoothSocket) {
        btClientReceiveJob?.cancel()
        btClientReceiveJob = scope.launch(Dispatchers.IO) {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            while (isActive && socket.isConnected) {
                try {
                    val line = reader.readLine() ?: break
                    if (line.isNotBlank()) {
                        handleSocketMessage(line, socket)
                    }
                } catch (_: Exception) {
                    break
                }
            }
            if (connectedClientSocket == socket) {
                connectedClientSocket = null
                _isPhoneConnected.value = false
                Log.i(TAG, "Điện thoại đã ngắt kết nối Bluetooth SPP")
            }
        }
    }

    private fun handleSocketMessage(line: String, socket: BluetoothSocket) {
        try {
            val json = JSONObject(line)
            val path = json.optString("path", "")
            when (path) {
                "/handshake_request" -> {
                    _isPhoneConnected.value = true
                    vibrateShort()
                    sendHandshakeAckDirect(socket)
                }
                "/ping_test" -> {
                    _isPhoneConnected.value = true
                    vibrateDouble()
                    sendHandshakeAckDirect(socket)
                }
                "/disconnect" -> {
                    _isPhoneConnected.value = false
                    try { socket.close() } catch (_: Exception) {}
                }
                "/start_measurement" -> {
                    vibrateShort()
                    startListening(forceSimulation = false)
                }
                "/stop_measurement" -> {
                    vibrateShort()
                    stopListening()
                }
                "/restart_session" -> {
                    vibrateShort()
                    restartSession()
                }
                "/set_simulation_mode" -> {
                    val enable = json.optBoolean("enable", false)
                    vibrateShort()
                    if (enable) {
                        startListening(forceSimulation = true)
                    } else {
                        startListening(forceSimulation = false)
                    }
                }
                "/model_transfer_start" -> {
                    handleModelTransferStart(json, null, socket)
                }
                "/model_transfer_chunk" -> {
                    handleModelTransferChunk(json, null, socket)
                }
                "/model_transfer_complete" -> {
                    handleModelTransferComplete(json, null, socket)
                }
                "/model_reset_default" -> {
                    handleModelResetDefault(null, socket)
                }
            }
        } catch (_: Exception) {}
    }

    private val socketLock = Any()

    private fun sendHandshakeAckDirect(socket: BluetoothSocket) {
        try {
            val hr = _heartRateData.value
            val payload = JSONObject().apply {
                put("path", "/handshake_ack")
                put("watchName", "Galaxy Watch 7")
                put("status", hr.statusMessage)
                put("isMeasuring", hr.isMeasuring)
                put("isOffBody", hr.isOffBody)
                put("bpm", hr.bpm)
                put("isBioActive", hr.isSamsungBioActiveActive)
                put("isEcgLeadContact", hr.isEcgLeadContact)
                put("isSimulated", hr.isSimulated)
                put("totalBeats", hr.totalBeatsAnalyzed)
                put("sessionElapsedSeconds", hr.sessionElapsedSeconds)
                put("sessionTargetSeconds", hr.sessionTargetSeconds)
                put("isSessionActive", hr.isSessionActive)
                put("isSessionCompleted", hr.isSessionCompleted)
                put("activeModelId", classifier.activeModelId)
                put("activeModelName", classifier.activeModelName)
                put("timestamp", System.currentTimeMillis())
            }
            synchronized(socketLock) {
                val bytes = (payload.toString() + "\n").toByteArray(Charsets.UTF_8)
                socket.outputStream.write(bytes)
                socket.outputStream.flush()
            }
        } catch (_: Exception) {}
    }

    // -------------------------------------------------------------
    // QUẢN LÝ VÀ CHUYỂN ĐỔI MÔ HÌNH ĐỘNG (OTA AI MODEL DEPLOYMENT)
    // -------------------------------------------------------------
    private val modelTransferLock = Any()
    private var tempModelFile: java.io.File? = null
    private var tempModelId: String = ""
    private var tempModelName: String = ""
    private var tempTotalBytes: Long = 0L
    private var tempTotalChunks: Int = 0

    private fun handleModelTransferStart(json: JSONObject, fromNodeId: String?, fromSocket: BluetoothSocket?) {
        synchronized(modelTransferLock) {
            try {
                tempModelId = json.optString("modelId", "custom_model")
                tempModelName = json.optString("modelName", "Mô hình mới")
                tempTotalBytes = json.optLong("totalBytes", 0L)
                tempTotalChunks = json.optInt("totalChunks", 1)

                // Dừng phiên đo đang chạy nếu có để tháo model cũ an toàn
                if (_heartRateData.value.isMeasuring) {
                    stopListening()
                }

                val tempFile = java.io.File(context.cacheDir, "temp_model_download.tflite")
                if (tempFile.exists()) tempFile.delete()
                tempFile.createNewFile()
                tempModelFile = tempFile

                _heartRateData.value = _heartRateData.value.copy(
                    statusMessage = "Đang gỡ model cũ & nạp $tempModelName (0%)"
                )

                sendModelTransferStatus(
                    status = "READY",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Watch sẵn sàng nhận dữ liệu model",
                    targetNodeId = fromNodeId,
                    clientSocket = fromSocket
                )
            } catch (e: Exception) {
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi chuẩn bị nhận model: ${e.message}",
                    targetNodeId = fromNodeId,
                    clientSocket = fromSocket
                )
            }
        }
    }

    private fun handleModelTransferChunk(json: JSONObject, fromNodeId: String?, fromSocket: BluetoothSocket?) {
        synchronized(modelTransferLock) {
            try {
                val chunkIndex = json.optInt("chunkIndex", 0)
                val totalChunks = json.optInt("totalChunks", tempTotalChunks)
                val base64Data = json.optString("data", "")
                val bytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)

                val file = tempModelFile ?: java.io.File(context.cacheDir, "temp_model_download.tflite")
                java.io.FileOutputStream(file, true).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                }

                val progress = ((chunkIndex + 1) * 100 / totalChunks.coerceAtLeast(1)).coerceIn(1, 99)
                _heartRateData.value = _heartRateData.value.copy(
                    statusMessage = "Đang nạp $tempModelName ($progress%)"
                )

                sendModelTransferStatus(
                    status = "DOWNLOADING",
                    progress = progress,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Đã nhận khối ${chunkIndex + 1}/$totalChunks",
                    targetNodeId = fromNodeId,
                    clientSocket = fromSocket
                )
            } catch (e: Exception) {
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi lưu khối model: ${e.message}",
                    targetNodeId = fromNodeId,
                    clientSocket = fromSocket
                )
            }
        }
    }

    private fun handleModelTransferComplete(json: JSONObject, fromNodeId: String?, fromSocket: BluetoothSocket?) {
        synchronized(modelTransferLock) {
            try {
                val modelId = json.optString("modelId", tempModelId)
                val modelName = json.optString("modelName", tempModelName)

                val tempFile = tempModelFile ?: java.io.File(context.cacheDir, "temp_model_download.tflite")
                if (!tempFile.exists() || tempFile.length() == 0L) {
                    throw java.io.FileNotFoundException("File model tải về bị rỗng hoặc không tồn tại")
                }

                // 1. GỠ BỎ MÔ HÌNH CŨ
                val modelsDir = java.io.File(context.filesDir, "models")
                if (!modelsDir.exists()) modelsDir.mkdirs()
                val activeModelFile = java.io.File(modelsDir, "active_model.tflite")
                if (activeModelFile.exists()) {
                    activeModelFile.delete()
                }

                // 2. CÀI ĐẶT MÔ HÌNH MỚI
                tempFile.copyTo(activeModelFile, overwrite = true)
                tempFile.delete()

                // 3. KHỞI TẠO RUNTIME TFLITE MỚI
                val switched = classifier.switchModelFromFile(activeModelFile, modelId, modelName)
                if (switched) {
                    val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
                    prefs.edit()
                        .putString("active_model_id", modelId)
                        .putString("active_model_name", modelName)
                        .putLong("active_model_installed_at", System.currentTimeMillis())
                        .apply()

                    vibrateShort()

                    _heartRateData.value = _heartRateData.value.copy(
                        activeModelId = modelId,
                        activeModelName = modelName,
                        statusMessage = "Đã cài đặt: $modelName"
                    )

                    sendModelTransferStatus(
                        status = "SUCCESS",
                        progress = 100,
                        modelId = modelId,
                        modelName = modelName,
                        message = "Đã gỡ model cũ và cài đặt thành công $modelName vào Galaxy Watch!",
                        targetNodeId = fromNodeId,
                        clientSocket = fromSocket
                    )

                    broadcastMeasurementState()
                } else {
                    throw IllegalStateException("Không thể khởi tạo TensorFlow Lite runtime cho model mới")
                }
            } catch (e: Exception) {
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi hoàn tất cài đặt: ${e.message}",
                    targetNodeId = fromNodeId,
                    clientSocket = fromSocket
                )
            }
        }
    }

    private fun handleModelResetDefault(fromNodeId: String?, fromSocket: BluetoothSocket?) {
        try {
            classifier.resetToDefaultAssetModel()
            vibrateShort()
            _heartRateData.value = _heartRateData.value.copy(
                activeModelId = "ecg_1d_cnn",
                activeModelName = "ECG 1D-CNN (Chẩn đoán loạn nhịp)",
                statusMessage = "Đã khôi phục model mặc định"
            )
            sendModelTransferStatus(
                status = "SUCCESS",
                progress = 100,
                modelId = "ecg_1d_cnn",
                modelName = "ECG 1D-CNN (Chẩn đoán loạn nhịp)",
                message = "Đã khôi phục model mặc định",
                targetNodeId = fromNodeId,
                clientSocket = fromSocket
            )
            broadcastMeasurementState()
        } catch (e: Exception) {
            sendModelTransferStatus(
                status = "ERROR",
                progress = 0,
                modelId = "ecg_1d_cnn",
                modelName = "Mô hình mặc định",
                message = "Lỗi khôi phục: ${e.message}",
                targetNodeId = fromNodeId,
                clientSocket = fromSocket
            )
        }
    }

    private fun sendModelTransferStatus(
        status: String,
        progress: Int,
        modelId: String,
        modelName: String,
        message: String,
        targetNodeId: String?,
        clientSocket: BluetoothSocket?
    ) {
        scope.launch(Dispatchers.IO) {
            val json = JSONObject().apply {
                put("path", "/model_transfer_status")
                put("status", status)
                put("progress", progress)
                put("modelId", modelId)
                put("modelName", modelName)
                put("message", message)
                put("timestamp", System.currentTimeMillis())
            }
            val jsonStr = json.toString()
            val payload = jsonStr.toByteArray(Charsets.UTF_8)

            // Gửi qua Wearable MessageClient
            val target = targetNodeId ?: cachedTargetNodeId
            if (target != null) {
                try {
                    messageClient.sendMessage(target, "/model_transfer_status", payload)
                } catch (_: Exception) {}
            } else {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/model_transfer_status", payload)
                        }
                    }
                } catch (_: Exception) {}
            }

            // Gửi qua Bluetooth SPP socket
            val sock = clientSocket ?: connectedClientSocket
            if (sock != null && sock.isConnected) {
                try {
                    synchronized(socketLock) {
                        sock.outputStream.write((jsonStr + "\n").toByteArray(Charsets.UTF_8))
                        sock.outputStream.flush()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private var consecutiveSocketErrors = 0

    private fun sendToClientSocket(jsonString: String) {
        val socket = connectedClientSocket ?: return
        if (!socket.isConnected) return
        try {
            synchronized(socketLock) {
                val bytes = (jsonString + "\n").toByteArray(Charsets.UTF_8)
                socket.outputStream.write(bytes)
                socket.outputStream.flush()
                consecutiveSocketErrors = 0
            }
        } catch (e: Exception) {
            consecutiveSocketErrors++
            if (consecutiveSocketErrors >= 5) {
                try { socket.close() } catch (_: Exception) {}
                connectedClientSocket = null
                _isPhoneConnected.value = false
                consecutiveSocketErrors = 0
            }
        }
    }
}
