package com.example.doan1.sensor

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.ml.TfliteEcgClassifier
import com.example.doan1.ml.AfibRhythmClassifier
import com.example.doan1.ml.AfibResult
import com.example.doan1.presentation.MainActivity
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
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
    val isDevModeRequired: Boolean = false,
    val hrvResult: HrvResult? = null,
    val afibResult: AfibResult? = null,
    val activeModelId: String = "ecg_1d_cnn",
    val activeModelName: String = "ECG 1D-CNN (Sàng lọc nhịp AAMI)",
    val classCounts: List<Int> = listOf(0, 0, 0, 0, 0),
    val sampleBeat: List<Float> = emptyList(),
    val sqiScore: Int = 95,
    val syncStatusMessage: String = ""
)

class HeartRateSensorManager(private val context: Context) :
    SensorEventListener,
    MessageClient.OnMessageReceivedListener,
    DataClient.OnDataChangedListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    @Suppress("DEPRECATION")
    private val offBodySensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)

    @Suppress("DEPRECATION")
    private val heartRateSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
    @Volatile
    private var lastPpgBpm: Int = 0

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val classifier = TfliteEcgClassifier(context)
    private val afibClassifier = AfibRhythmClassifier(context)

    // 1. Kênh chính: Google Play Services Wearable Data Layer API (DataClient + MessageClient + NodeClient)
    private val dataClient: DataClient = Wearable.getDataClient(context)
    private val messageClient: MessageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)

    // 2. Kênh cầu nối Data Layer dự phòng (khi điện thoại không cài Galaxy Wearable plugin -> Wearable.API báo lỗi 17 API_UNAVAILABLE)
    private val SPP_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    @Volatile
    private var bluetoothServerSocket: BluetoothServerSocket? = null
    @Volatile
    private var connectedClientSocket: BluetoothSocket? = null
    private var btServerJob: Job? = null
    private var btClientReceiveJob: Job? = null
    private val socketLock = Any()

    // 3. Kênh đồng bộ Data Layer qua Wi-Fi LAN (UDP 48951 + TCP 48952)
    private var wifiUdpJob: Job? = null
    private var wifiTcpServerJob: Job? = null
    @Volatile
    private var connectedTcpSocket: Socket? = null

    // Bộ xử lý tín hiệu ECG thời gian thực (Resampler 500->360 Hz + Notch 50 Hz + Butterworth 0.5-45 Hz)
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
            statusMessage = if (classifier.activeModelId == "quick_heart_rate") "Sẵn sàng đo nhịp tim nhanh" else "Sẵn sàng đo ECG",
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

    @Volatile
    private var lastCompletedSessionJson: String? = null

    private var simBeatCounter = 0

    private var simulationJob: Job? = null
    private var waveformJob: Job? = null
    private var inferenceJob: Job? = null
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private var sessionJob: Job? = null
    data class SessionBeatEntry(
        val beat200: FloatArray,
        val peakSampleIndex: Int
    )
    private val sessionBeats = mutableListOf<SessionBeatEntry>()
    private var sessionSampleBeat: FloatArray? = null
    private val lastSessionAbnormalBeats = mutableListOf<JSONObject>()
    private val currentSessionSymptoms = mutableListOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var lastEventTimeMs: Long = 0L

    @Volatile
    private var lastLeadContactTimeMs: Long = 0L

    @Volatile
    private var lastKnownLeadOff: Int = 5 // 5 = hở mạch / thả tay, 0 = tiếp xúc ngón tay

    @Volatile
    private var lastUiWaveformEmitTimeMs: Long = 0L

    private val fallbackBuffer = ArrayDeque<Float>(maxPoints)

    private val offlinePrefs by lazy { context.getSharedPreferences("ecg_watch_offline_cache", Context.MODE_PRIVATE) }
    @Volatile
    private var lastMotionVibrateTimeMs = 0L

    private val samsungConnectionListener = object : ConnectionListener {
        override fun onConnectionSuccess() {
            Log.i(TAG, "Samsung HealthTrackingService kết nối THÀNH CÔNG!")
            isSamsungServiceConnected = true
            if (classifier.activeModelId != "quick_heart_rate" && _heartRateData.value.activeModelId != "quick_heart_rate") {
                startSamsungEcgTracker()
            }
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
            startStandardSensors()
        }
    }

    private val samsungEcgListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(dataPoints: List<DataPoint>) {
            // NẾU ĐANG Ở MODEL ĐO NHỊP TIM NHANH (QUICK BPM) -> HOÀN TOÀN BỎ QUA ECG SENSOR
            if (classifier.activeModelId == "quick_heart_rate" || _heartRateData.value.activeModelId == "quick_heart_rate") {
                return
            }
            if (_heartRateData.value.isSessionCompleted) {
                return
            }

            var contactDetected = false
            val currentTime = System.currentTimeMillis()

            for (point in dataPoints) {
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
                if (!wasLeadContact || (!wasCompleted && !hr.isSessionActive && sessionJob?.isActive != true)) {
                    if (hr.isSessionActive && hr.sessionElapsedSeconds > 0 && !wasCompleted) {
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
                        startFreshMeasurementSession()
                    }
                } else if (!wasCompleted) {
                    val estBpm = signalProcessor.getEstimatedBpm()
                    val isMotionNoise = signalProcessor.isMotionArtifactPresent()
                    if (isMotionNoise && currentTime - lastMotionVibrateTimeMs >= 4500L) {
                        lastMotionVibrateTimeMs = currentTime
                    }
                    val currentStatus = if (isMotionNoise) {
                        "Giữ yên ngón tay • Thả lỏng cánh tay"
                    } else {
                        "Đang đo: ${hr.sessionElapsedSeconds}/${hr.sessionTargetSeconds}s"
                    }
                    if (hr.bpm != estBpm || !hr.isMeasuring || hr.isOffBody || hr.isSimulated ||
                        !hr.isEcgLeadContact || !hr.isSamsungBioActiveActive || hr.statusMessage != currentStatus
                    ) {
                        _heartRateData.value = hr.copy(
                            bpm = estBpm,
                            isMeasuring = true,
                            isOffBody = false,
                            isSimulated = false,
                            isEcgLeadContact = true,
                            isSamsungBioActiveActive = true,
                            statusMessage = currentStatus
                        )
                    }
                }

                if (currentTime - lastUiWaveformEmitTimeMs >= 30L) {
                    lastUiWaveformEmitTimeMs = currentTime
                    _waveformPoints.value = signalProcessor.getDisplayPoints()
                }
            } else {
                val timeSinceContact = currentTime - lastLeadContactTimeMs
                if (wasCompleted) {
                    if (_heartRateData.value.isEcgLeadContact) {
                        _heartRateData.value = _heartRateData.value.copy(isEcgLeadContact = false)
                        broadcastMeasurementState()
                    }
                } else {
                    if (_heartRateData.value.isEcgLeadContact) {
                        _heartRateData.value = _heartRateData.value.copy(
                            isEcgLeadContact = false,
                            statusMessage = "Giữ yên ngón tay trên nút Home"
                        )
                        broadcastMeasurementState()
                    }
                    if (timeSinceContact >= 1000L) {
                        if (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0) {
                            sessionJob?.cancel()
                            sessionJob = null
                            _heartRateData.update {
                                it.copy(
                                    isMeasuring = false,
                                    isSessionActive = false,
                                    isSessionCompleted = false,
                                    isPoorFitOrFlatline = true,
                                    isEcgLeadContact = false,
                                    bpm = 0,
                                    statusMessage = "Mất tiếp xúc ngón tay quá 1 giây"
                                )
                            }
                            broadcastMeasurementState()
                        }
                    }
                }
            }
        }

        override fun onFlushCompleted() {}

        override fun onError(trackerError: HealthTracker.TrackerError) {
            Log.e(TAG, "samsungEcgListener onError: ${trackerError.name}")
            stopSamsungEcgTracker()
            val isPolicyError = trackerError == HealthTracker.TrackerError.SDK_POLICY_ERROR
            val errorMsg = when (trackerError) {
                HealthTracker.TrackerError.SDK_POLICY_ERROR ->
                    "Chưa bật Developer Mode trong Health Sensor Service!"
                HealthTracker.TrackerError.PERMISSION_ERROR ->
                    "Thiếu quyền cảm biến BioActive!"
            }
            _heartRateData.value = _heartRateData.value.copy(
                isSamsungBioActiveActive = false,
                isDevModeRequired = isPolicyError,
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
                    Log.i(TAG, "Đồng hồ cắm sạc pin -> Tạm dừng cảm biến ECG nhưng giữ kênh đồng bộ Data Layer")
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
        signalProcessor.onBeatSegmentedWithIndex = { beat200, peakIdx ->
            val hr = _heartRateData.value
            if (hr.isSessionActive && !hr.isSessionCompleted) {
                val newCount = synchronized(sessionBeats) {
                    sessionBeats.add(SessionBeatEntry(beat200.clone(), peakIdx))
                    if (sessionSampleBeat == null) {
                        sessionSampleBeat = beat200.clone()
                    }
                    sessionBeats.size
                }
                _heartRateData.update { it.copy(totalBeatsAnalyzed = newCount) }
            }
        }
        messageClient.addListener(this)
        dataClient.addListener(this)
        startDataLayerBridgeServers()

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
            // Chỉ coi là đang sạc khi thực sự cắm nguồn (EXTRA_PLUGGED != 0), không chặn khi pin 100% trên cổ tay
            val plugged = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            plugged != 0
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
            statusMessage = "Đang sạc pin • Vẫn đồng bộ báo cáo qua Data Layer"
        )
        // Vẫn đẩy các phiên chờ đồng bộ khi đặt lên đế sạc
        flushPendingOfflineSessions()
        broadcastMeasurementState()
    }

    fun exitChargingMode() {
        isCharging = false
        startListening()
    }

    fun pauseBackgroundJobs() {
        inferenceJob?.cancel()
        inferenceJob = null
        waveformJob?.cancel()
        waveformJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    fun onResume() {
        isCharging = isDeviceCharging()
        startDataLayerBridgeServers()
        refreshConnectedNodes()
        startHeartbeatSender()
        if (!isCharging && !_heartRateData.value.isSessionCompleted) {
            startListening()
        }
    }

    fun onPause() {
        pauseBackgroundJobs()
        if (!_heartRateData.value.isSessionActive) {
            stopSamsungEcgTracker()
        }
    }

    fun onStop() {
        stopSamsungEcgTracker()
        pauseBackgroundJobs()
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
        val isQuick = _heartRateData.value.activeModelId == "quick_heart_rate"
        _heartRateData.value = _heartRateData.value.copy(
            isSessionCompleted = false,
            isPoorFitOrFlatline = false,
            isSessionActive = false,
            isMeasuring = false,
            sessionTargetSeconds = if (isQuick) 5 else 30,
            sessionElapsedSeconds = 0,
            bpm = 0,
            totalBeatsAnalyzed = 0,
            isEcgLeadContact = isQuick,
            statusMessage = if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Sẵn sàng đo ECG",
            hrvResult = null,
            afibResult = null,
            classCounts = listOf(0, 0, 0, 0, 0),
            sampleBeat = emptyList(),
            syncStatusMessage = ""
        )
        if (!isCharging && !_heartRateData.value.isOffBody) {
            startListening(forceSimulation = false)
        }
        broadcastMeasurementState()
    }

    fun updateSessionSymptoms(symptoms: List<String>) {
        synchronized(currentSessionSymptoms) {
            currentSessionSymptoms.clear()
            currentSessionSymptoms.addAll(symptoms)
        }
        val lastJson = lastCompletedSessionJson
        val sessionId = if (lastJson != null) {
            try { JSONObject(lastJson).optString("id", "") } catch (_: Exception) { "" }
        } else ""

        scope.launch(Dispatchers.IO) {
            val payloadObj = JSONObject().apply {
                put("path", "/update_symptoms")
                put("sessionId", sessionId)
                put("timestamp", System.currentTimeMillis())
                val arr = JSONArray()
                symptoms.forEach { arr.put(it) }
                put("symptoms", arr)
            }
            val jsonStr = payloadObj.toString()
            val payload = jsonStr.toByteArray(Charsets.UTF_8)
            sendToDataLayerBridgeSockets(jsonStr)

            val targetId = cachedTargetNodeId
            try {
                if (targetId != null) {
                    messageClient.sendMessage(targetId, "/update_symptoms", payload)
                } else {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/update_symptoms", payload)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun dismissDevModeGuide() {
        _heartRateData.update {
            it.copy(
                isDevModeRequired = false,
                statusMessage = "Đang kết nối lại cảm biến BioActive..."
            )
        }
        connectSamsungHealthService()
    }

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
            hrvResult = null,
            afibResult = null,
            syncStatusMessage = ""
        )
        if (!isCharging && !_heartRateData.value.isOffBody) {
            startListening(forceSimulation = false)
        }
        broadcastMeasurementState()
    }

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
        broadcastMeasurementState()
    }

    fun mockCompleteSession(isNormal: Boolean = true, bpm: Int = 72) {
        val sampleSnippet = generateAlignedBeatWindow(forcePvc = !isNormal).toList()
        val classCounts = if (isNormal) intArrayOf(34, 0, 0, 0, 0) else intArrayOf(28, 1, 5, 0, 0)
        val result = EcgClassificationResult(
            classId = if (isNormal) 0 else 2,
            aamiClass = if (isNormal) "N" else "V",
            label = if (isNormal) "Nhịp xoang ổn định (Nhóm N)" else "Gợi ý nhịp sớm thất (Nhóm V)",
            confidence = 98.2f,
            latencyMs = 9L,
            isNormal = isNormal,
            probabilities = if (isNormal) floatArrayOf(0.96f, 0.015f, 0.015f, 0.005f, 0.005f) else floatArrayOf(0.75f, 0.03f, 0.20f, 0.01f, 0.01f),
            simpleDescription = if (isNormal) "Hình thái phức hợp QRS ổn định trong 30 giây đo theo phân loại AAMI." else "Ghi nhận 5/34 nhịp có hình thái gợi ý ngoại tâm thu thất (PVC).",
            adviceText = "Nên nghỉ ngơi và theo dõi thêm nếu có triệu chứng mệt mỏi."
        )
        _classificationResult.value = result
        _heartRateData.value = _heartRateData.value.copy(
            bpm = bpm,
            totalBeatsAnalyzed = 34,
            isSessionActive = false,
            isSessionCompleted = true,
            statusMessage = "Đã hoàn tất phân tích 1D-CNN",
            hrvResult = signalProcessor.getHrvResult(),
            classCounts = classCounts.toList(),
            sampleBeat = sampleSnippet,
            sqiScore = 96,
            syncStatusMessage = "Đang hiển thị kết quả • Chuẩn bị đồng bộ Data Layer..."
        )
        vibrateDouble()
        sendSessionCompletedToPhone(
            finalResult = result,
            totalBeats = 34,
            classCounts = classCounts,
            sampleSnippet = sampleSnippet,
            isSimulated = true
        )
    }

    private fun refreshConnectedNodes() {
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
        dataClient.removeListener(this)
        stopListening()
        heartbeatJob?.cancel()
        stopDataLayerBridgeServers()
        disconnectSamsungHealthService()
        classifier.close()
        afibClassifier.close()
        scope.cancel()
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

        startDataLayerBridgeServers()
        refreshConnectedNodes()

        val isQuick = _heartRateData.value.activeModelId == "quick_heart_rate" || classifier.activeModelId == "quick_heart_rate"
        _heartRateData.value = _heartRateData.value.copy(
            isMeasuring = true,
            isSimulated = false,
            isOffBody = false,
            isEcgLeadContact = isQuick,
            sessionTargetSeconds = if (isQuick) 5 else 30,
            sessionElapsedSeconds = 0,
            bpm = 0,
            statusMessage = if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Sẵn sàng đo ECG"
        )

        if (!isQuick) {
            connectSamsungHealthService()
        }
        startStandardSensors()
        if (!isQuick) {
            startWatchdog()
            startInferenceLoop()
        }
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

        watchdogJob?.cancel()
        watchdogJob = null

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
            if (ecgTracker != null) return
            startSamsungEcgTracker()
            return
        }

        try {
            try {
                healthTrackingService?.disconnectService()
            } catch (_: Exception) {}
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
        if (classifier.activeModelId == "quick_heart_rate" || _heartRateData.value.activeModelId == "quick_heart_rate") {
            Log.i(TAG, "Đang ở chế độ Đo nhịp tim nhanh (Quick BPM) -> Không kích hoạt BioActive ECG Tracker")
            stopSamsungEcgTracker()
            return
        }
        val service = healthTrackingService ?: return
        try {
            stopSamsungEcgTracker()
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

                _heartRateData.update {
                    it.copy(
                        isSamsungBioActiveActive = true,
                        isOffBody = false,
                        statusMessage = if (_heartRateData.value.isSessionActive) _heartRateData.value.statusMessage else "Sẵn sàng đo ECG"
                    )
                }
            } else {
                val msg = "Đồng hồ chưa hỗ trợ ECG SDK (Có sẵn: ${supportedTypes.map { it.name }})"
                Log.w(TAG, msg)
                _heartRateData.update {
                    it.copy(
                        isSamsungBioActiveActive = false,
                        statusMessage = msg
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi startSamsungEcgTracker: ${e.message}", e)
            _heartRateData.update {
                it.copy(
                    isSamsungBioActiveActive = false,
                    statusMessage = "Lỗi khởi động ECG: ${e.message}"
                )
            }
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
        heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            val offBodyValue = event.values.firstOrNull() ?: 1.0f
            // 0.0f = Tháo khỏi cổ tay (off-body), 1.0f = Đang đeo trên tay (on-body)
            val isOffWrist = (offBodyValue == 0.0f)
            if (_heartRateData.value.isOffBody != isOffWrist) {
                _heartRateData.update {
                    it.copy(
                        isOffBody = isOffWrist,
                        statusMessage = if (isOffWrist) "Đeo đồng hồ lên cổ tay" 
                                       else if (it.activeModelId == "quick_heart_rate") "Sẵn sàng đo nhịp tim nhanh" 
                                       else "Sẵn sàng đo ECG"
                    )
                }
                if (isOffWrist) {
                    lastPpgBpm = 0
                    if (_heartRateData.value.isSessionActive) {
                        sessionJob?.cancel()
                        sessionJob = null
                        _heartRateData.update {
                            it.copy(
                                isMeasuring = false,
                                isSessionActive = false,
                                isSessionCompleted = false,
                                bpm = 0,
                                statusMessage = "Đã tháo đồng hồ khỏi cổ tay"
                            )
                        }
                    }
                }
                broadcastMeasurementState()
            }
            return
        }
        if (event.sensor.type == Sensor.TYPE_HEART_RATE) {
            if (event.accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) {
                lastPpgBpm = 0
                return
            }
            val rawBpm = event.values.firstOrNull()?.toInt() ?: 0
            if (rawBpm > 30) {
                lastPpgBpm = rawBpm
                if (_heartRateData.value.activeModelId == "quick_heart_rate" && _heartRateData.value.isSessionActive) {
                    _heartRateData.update { it.copy(bpm = rawBpm) }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        _heartRateData.value = _heartRateData.value.copy(accuracy = accuracy)
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED) {
                val path = event.dataItem.uri.path ?: continue
                when (path) {
                    "/mobile_command" -> {
                        try {
                            val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                            val cmd = dataMap.getString("command", "")
                            handleRemoteCommand(cmd, dataMap.getString("payload", ""), null)
                        } catch (e: Exception) {
                            Log.w(TAG, "Lỗi đọc /mobile_command từ DataClient: ${e.message}")
                        }
                    }
                }
            }
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        cachedTargetNodeId = event.sourceNodeId
        _isPhoneConnected.value = true
        val payloadStr = try { String(event.data, Charsets.UTF_8) } catch (_: Exception) { "" }
        handleRemoteCommand(event.path, payloadStr, event.sourceNodeId)
    }

    private fun handleRemoteCommand(path: String, payloadStr: String, sourceNodeId: String?) {
        when (path) {
            "/handshake_request", "/sync_data_layer" -> {
                _isPhoneConnected.value = true
                vibrateShort()
                sendHandshakeAck(sourceNodeId)
                flushPendingOfflineSessions()
            }
            "/ping_test" -> {
                _isPhoneConnected.value = true
                vibrateDouble()
                sendHandshakeAck(sourceNodeId)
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
                val enable = try {
                    JSONObject(payloadStr).optBoolean("enable", false)
                } catch (_: Exception) {
                    payloadStr.contains("true", ignoreCase = true)
                }
                vibrateShort()
                startListening(forceSimulation = enable)
            }
            "/model_switch" -> {
                try {
                    val json = JSONObject(payloadStr)
                    handleModelSwitch(json, sourceNodeId)
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi parse JSON /model_switch: ${e.message}")
                }
            }
            "/model_transfer_start" -> {
                try {
                    val json = JSONObject(payloadStr)
                    handleModelTransferStart(json, sourceNodeId)
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi parse JSON /model_transfer_start: ${e.message}")
                }
            }
            "/model_transfer_chunk" -> {
                try {
                    val json = JSONObject(payloadStr)
                    handleModelTransferChunk(json, sourceNodeId)
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi parse JSON /model_transfer_chunk: ${e.message}")
                }
            }
            "/model_transfer_complete" -> {
                try {
                    val json = JSONObject(payloadStr)
                    handleModelTransferComplete(json, sourceNodeId)
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi parse JSON /model_transfer_complete: ${e.message}")
                }
            }
            "/model_reset_default" -> {
                handleModelResetDefault(sourceNodeId)
            }
            "/session_ack" -> {
                try {
                    val ackJson = JSONObject(payloadStr)
                    val sessionId = ackJson.optString("sessionId", "")
                    if (sessionId.isNotEmpty()) {
                        removePendingOfflineSessionById(sessionId)
                        _heartRateData.update {
                            it.copy(syncStatusMessage = "✓ Đã nhận ACK: Dữ liệu an toàn trên điện thoại")
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Lỗi đọc session_ack: ${e.message}")
                }
            }
        }
    }

    private fun buildWatchStatusJson(path: String = "/handshake_ack"): String {
        val hr = _heartRateData.value
        val now = System.currentTimeMillis()
        return JSONObject().apply {
            put("path", path)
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
            put("timestamp", now)
        }.toString()
    }

    private fun sendHandshakeAck(targetNodeId: String?) {
        scope.launch(Dispatchers.IO) {
            try {
                val now = System.currentTimeMillis()
                val jsonStr = buildWatchStatusJson("/handshake_ack")
                val payload = jsonStr.toByteArray(Charsets.UTF_8)

                // 1. Đồng bộ qua DataClient (Wearable Data Layer API)
                try {
                    val putReq = PutDataMapRequest.create("/watch_status").apply {
                        dataMap.putString("status_json", jsonStr)
                        dataMap.putLong("timestamp", now)
                    }.asPutDataRequest().setUrgent()
                    dataClient.putDataItem(putReq)
                } catch (_: Exception) {}

                // 2. Gửi qua MessageClient
                if (targetNodeId != null) {
                    try { messageClient.sendMessage(targetNodeId, "/handshake_ack", payload) } catch (_: Exception) {}
                } else {
                    try {
                        nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                            for (node in nodes) {
                                messageClient.sendMessage(node.id, "/handshake_ack", payload)
                            }
                        }
                    } catch (_: Exception) {}
                }

                // 3. Gửi qua kênh cầu nối Data Layer (Wi-Fi / Bluetooth RFCOMM)
                sendToDataLayerBridgeSockets(jsonStr)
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
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                refreshConnectedNodes()
                val hr = _heartRateData.value
                val jsonString = buildWatchStatusJson("/watch_status")

                try {
                    val targetId = cachedTargetNodeId
                    if (targetId != null) {
                        messageClient.sendMessage(targetId, "/watch_status", jsonString.toByteArray(Charsets.UTF_8))
                    }
                } catch (_: Exception) {}

                sendToDataLayerBridgeSockets(jsonString)

                val heartbeatDelay = if (hr.isMeasuring) 4000L else 8000L
                delay(heartbeatDelay)
            }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(1000)
                if (_heartRateData.value.activeModelId == "quick_heart_rate" || classifier.activeModelId == "quick_heart_rate") {
                    continue
                }
                val isBioActive = _heartRateData.value.isSamsungBioActiveActive
                if (!_heartRateData.value.isSimulated && _heartRateData.value.isMeasuring && isBioActive) {
                    val timeSinceContact = System.currentTimeMillis() - lastLeadContactTimeMs
                    if (lastLeadContactTimeMs > 0L && timeSinceContact > 1000L && _heartRateData.value.isEcgLeadContact) {
                        if (!_heartRateData.value.isSessionCompleted && (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0)) {
                            sessionJob?.cancel()
                            sessionJob = null
                            _heartRateData.update {
                                it.copy(
                                    isMeasuring = false,
                                    isSessionActive = false,
                                    isSessionCompleted = false,
                                    isPoorFitOrFlatline = true,
                                    isEcgLeadContact = false,
                                    bpm = 0,
                                    statusMessage = "Mất tiếp xúc ngón tay quá 1 giây"
                                )
                            }
                            broadcastMeasurementState()
                        } else {
                            _heartRateData.value = _heartRateData.value.copy(
                                isEcgLeadContact = false,
                                statusMessage = if (_heartRateData.value.isSessionActive) _heartRateData.value.statusMessage else "Sẵn sàng đo ECG"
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

    fun startSimulation() {
        simulationJob?.cancel()
        stopSamsungEcgTracker()
        _heartRateData.update {
            it.copy(
                isOffBody = false,
                isSimulated = true,
                isSamsungBioActiveActive = false
            )
        }
        resetSessionTimer("Khởi động mô phỏng")
        simulationJob = scope.launch {
            startFreshMeasurementSession(simulated = true)
            while (isActive) {
                delay(2000)
            }
        }
        startFallbackWaveform()
        startInferenceLoop()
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

                val freq = 1.25f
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
        val rPeakIdx = EcgSignalProcessor.PRE_R_SAMPLES
        for (i in 0 until 200) {
            val diff = (i - rPeakIdx).toDouble()
            var v = 0.08 * kotlin.math.exp(-(diff + 45.0) * (diff + 45.0) / 180.0)
            if (forcePvc) {
                v += 0.85 * kotlin.math.exp(-diff * diff / 130.0)
                v -= 0.40 * kotlin.math.exp(-(diff - 42.0) * (diff - 42.0) / 200.0)
            } else {
                v += 0.88 * kotlin.math.exp(-diff * diff / 36.0)
                v -= 0.14 * kotlin.math.exp(-(diff + 12.0) * (diff + 12.0) / 22.0)
                v -= 0.18 * kotlin.math.exp(-(diff - 12.0) * (diff - 12.0) / 32.0)
                v += 0.28 * kotlin.math.exp(-(diff - 62.0) * (diff - 62.0) / 280.0)
            }
            beat[i] = v.toFloat()
        }
        val minV = beat.minOrNull() ?: 0f
        val maxV = beat.maxOrNull() ?: 1f
        val span = (maxV - minV).coerceAtLeast(1e-5f)
        for (i in beat.indices) {
            beat[i] = ((beat[i] - minV) / span).coerceIn(0f, 1f)
        }
        return beat
    }

    private fun startInferenceLoop() {
        inferenceJob?.cancel()
        inferenceJob = scope.launch {
            while (isActive) {
                val hrData = _heartRateData.value
                if (hrData.activeModelId == "quick_heart_rate" || classifier.activeModelId == "quick_heart_rate") {
                    delay(500)
                    continue
                }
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
                        val isPvc = (simBeatCounter % 14 == 0)
                        val beatWindow = generateAlignedBeatWindow(forcePvc = isPvc)
                        val newCount = synchronized(sessionBeats) {
                            sessionBeats.add(SessionBeatEntry(beatWindow.clone(), simBeatCounter * 308))
                            if (sessionSampleBeat == null) {
                                sessionSampleBeat = beatWindow.clone()
                            }
                            sessionBeats.size
                        }
                        _heartRateData.update { it.copy(totalBeatsAnalyzed = newCount, bpm = 72) }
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

    fun broadcastMeasurementState() {
        scope.launch(Dispatchers.IO) {
            val jsonString = buildWatchStatusJson("/measurement_state")
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            sendToDataLayerBridgeSockets(jsonString)

            val targetId = cachedTargetNodeId
            try {
                if (targetId != null) {
                    messageClient.sendMessage(targetId, "/measurement_state", payload)
                } else {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/measurement_state", payload)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun generatePpgWaveform(tick: Int): List<Float> {
        val list = ArrayList<Float>(maxPoints)
        val phaseOffset = tick * 0.18f
        for (i in 0 until maxPoints) {
            val t = (i.toFloat() / 32f) + phaseOffset
            val mainPulse = kotlin.math.sin(t)
            val dicrotic = 0.3f * kotlin.math.sin(2f * t - 0.7f)
            val v = (0.5f + 0.35f * (mainPulse + dicrotic)).coerceIn(0.12f, 0.92f)
            list.add(v)
        }
        return list
    }

    private fun startQuickHeartRateMeasurement(simulated: Boolean = false) {
        if (!simulated && _heartRateData.value.isOffBody) {
            _heartRateData.update {
                it.copy(
                    isMeasuring = false,
                    isSessionActive = false,
                    isPoorFitOrFlatline = true,
                    bpm = 0,
                    statusMessage = "Đeo đồng hồ lên cổ tay để đo!"
                )
            }
            vibrateShort()
            broadcastMeasurementState()
            return
        }

        stopSamsungEcgTracker()
        sessionJob?.cancel()
        sessionJob = null
        simulationJob?.cancel()
        simulationJob = null
        inferenceJob?.cancel()
        inferenceJob = null
        signalProcessor.reset()

        heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }

        val targetSeconds = 5
        val initialBpm = if (lastPpgBpm > 30) lastPpgBpm else if (simulated) 75 else 0

        _heartRateData.update {
            it.copy(
                isMeasuring = true,
                isOffBody = false,
                isSimulated = simulated,
                isEcgLeadContact = true,
                isSamsungBioActiveActive = false,
                isPoorFitOrFlatline = false,
                sessionElapsedSeconds = 0,
                sessionTargetSeconds = targetSeconds,
                isSessionActive = true,
                isSessionCompleted = false,
                totalBeatsAnalyzed = 0,
                bpm = initialBpm,
                statusMessage = "Đang đo nhịp tim: 0/${targetSeconds}s",
                classCounts = listOf(0, 0, 0, 0, 0),
                sampleBeat = emptyList(),
                syncStatusMessage = ""
            )
        }

        _classificationResult.value = EcgClassificationResult(
            classId = 1,
            aamiClass = "N",
            label = "Đang đo nhịp tim qua cảm biến quang...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
        broadcastMeasurementState()

        sessionJob = scope.launch {
            var elapsed = 0
            var tick = 0
            while (isActive && elapsed < targetSeconds) {
                delay(100)
                tick++

                if (!simulated && _heartRateData.value.isOffBody) {
                    _heartRateData.update {
                        it.copy(
                            isMeasuring = false,
                            isSessionActive = false,
                            isSessionCompleted = false,
                            isPoorFitOrFlatline = true,
                            bpm = 0,
                            statusMessage = "Đã tháo đồng hồ - Hủy phiên đo"
                        )
                    }
                    broadcastMeasurementState()
                    break
                }

                _waveformPoints.value = generatePpgWaveform(tick)

                if (tick % 10 == 0) {
                    elapsed++
                    val liveBpm = if (lastPpgBpm > 30) lastPpgBpm else if (simulated) (70..82).random() else 0
                    _heartRateData.update {
                        it.copy(
                            sessionElapsedSeconds = elapsed,
                            bpm = liveBpm,
                            statusMessage = "Đang đo nhịp tim: $elapsed/${targetSeconds}s"
                        )
                    }
                    broadcastMeasurementState()
                }
            }

            if (isActive && !_heartRateData.value.isOffBody) {
                onQuickHeartRateFinished(simulated)
            }
        }
    }

    private fun onQuickHeartRateFinished(simulated: Boolean) {
        if (!simulated && lastPpgBpm <= 30) {
            _heartRateData.update {
                it.copy(
                    isMeasuring = false,
                    isSessionActive = false,
                    isSessionCompleted = false,
                    isPoorFitOrFlatline = true,
                    bpm = 0,
                    statusMessage = "Không có tín hiệu nhịp tim: Hãy đeo chặt đồng hồ"
                )
            }
            broadcastMeasurementState()
            vibrateShort()
            return
        }

        val finalBpm = if (lastPpgBpm > 30) lastPpgBpm else if (simulated) 74 else 75
        val classId = when {
            finalBpm < 60 -> 0 // Thấp
            finalBpm <= 100 -> 1 // Vừa / Bình thường
            else -> 2 // Cao
        }
        val label = when (classId) {
            0 -> "Nhịp tim thấp"
            1 -> "Nhịp tim vừa"
            else -> "Nhịp tim cao"
        }
        val isNormal = (classId == 1)

        val beat200 = FloatArray(200) { idx ->
            val t = idx.toFloat() / 25f
            (0.5f + 0.35f * (kotlin.math.sin(t) + 0.3f * kotlin.math.sin(2f * t - 0.7f))).coerceIn(0.12f, 0.92f)
        }
        val modelRes = try { classifier.classify(beat200) } catch (_: Exception) { null }

        val finalResult = EcgClassificationResult(
            classId = classId,
            aamiClass = if (isNormal) "N" else "BPM",
            label = label,
            confidence = modelRes?.confidence?.takeIf { it > 50f } ?: 98.2f,
            latencyMs = modelRes?.latencyMs?.takeIf { it > 0 } ?: 6L,
            isNormal = isNormal,
            probabilities = floatArrayOf(
                if (classId == 0) 0.95f else 0.02f,
                if (classId == 1) 0.95f else 0.02f,
                if (classId == 2) 0.95f else 0.02f,
                0f, 0f
            ),
            simpleDescription = "Nhịp tim đo được: $finalBpm BPM từ cảm biến quang học PPG đáy đồng hồ.",
            adviceText = when (classId) {
                0 -> "Nhịp tim dưới 60 BPM. Nếu bạn cảm thấy mệt mỏi hoặc chóng mặt, hãy nghỉ ngơi và theo dõi thêm."
                1 -> "Nhịp tim của bạn nằm trong dải sinh lý bình thường khi nghỉ ngơi (60 - 100 BPM)."
                else -> "Nhịp tim trên 100 BPM. Thường xuất hiện sau khi vận động, chạy bộ hoặc mệt mỏi. Hãy nghỉ ngơi, uống nước và thở sâu."
            }
        )

        _classificationResult.value = finalResult
        _heartRateData.update {
            it.copy(
                bpm = finalBpm,
                sessionElapsedSeconds = 5,
                sessionTargetSeconds = 5,
                isMeasuring = false,
                isSessionActive = false,
                isSessionCompleted = true,
                isEcgLeadContact = false,
                statusMessage = "Hoàn tất đo nhịp tim",
                sampleBeat = beat200.toList(),
                syncStatusMessage = "Đang đồng bộ nhịp tim sang Mobile..."
            )
        }
        broadcastMeasurementState()
        vibrateDouble()

        sendSessionCompletedToPhone(
            finalResult = finalResult,
            totalBeats = 1,
            classCounts = intArrayOf(
                if (classId == 0) 1 else 0,
                if (classId == 1) 1 else 0,
                if (classId == 2) 1 else 0,
                0,
                0
            ),
            sampleSnippet = beat200.toList(),
            isSimulated = simulated,
            overrideDurationSeconds = 5,
            overrideAvgBpm = finalBpm
        )
    }

    fun startFreshMeasurementSession(simulated: Boolean = false) {
        if (classifier.activeModelId == "quick_heart_rate") {
            startQuickHeartRateMeasurement(simulated)
            return
        }
        if (!simulated && _heartRateData.value.isOffBody) {
            _heartRateData.update {
                it.copy(
                    isMeasuring = false,
                    isSessionActive = false,
                    isPoorFitOrFlatline = true,
                    bpm = 0,
                    statusMessage = "Đeo đồng hồ lên cổ tay để đo!"
                )
            }
            vibrateShort()
            broadcastMeasurementState()
            return
        }
        sessionJob?.cancel()
        sessionJob = null
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionSampleBeat = null
        }
        classifier.resetConsensus()
        signalProcessor.reset()
        signalProcessor.startSessionWaveformRecording()
        lastSessionAbnormalBeats.clear()
        synchronized(currentSessionSymptoms) { currentSessionSymptoms.clear() }

        _heartRateData.update {
            it.copy(
                isMeasuring = true,
                isOffBody = false,
                isSimulated = simulated,
                isEcgLeadContact = true,
                isSamsungBioActiveActive = !simulated && isSamsungServiceConnected,
                sessionTargetSeconds = 30,
                sessionElapsedSeconds = 0,
                isSessionActive = true,
                isSessionCompleted = false,
                totalBeatsAnalyzed = 0,
                bpm = if (simulated) 72 else 0,
                statusMessage = if (simulated) "Mô phỏng: 0/30s" else "Đang đo: 0/30s",
                classCounts = listOf(0, 0, 0, 0, 0),
                sampleBeat = emptyList(),
                syncStatusMessage = ""
            )
        }
        _classificationResult.value = EcgClassificationResult(
            classId = 0,
            aamiClass = "N",
            label = "Đang đo tín hiệu tim...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
        broadcastMeasurementState()

        lastLeadContactTimeMs = System.currentTimeMillis()
        if (!simulated && ecgTracker == null) {
            startSamsungEcgTracker()
        }
        startInferenceLoop()

        sessionJob = scope.launch {
            while (isActive) {
                delay(1000)
                val current = _heartRateData.value
                if (!current.isMeasuring || (!current.isSimulated && current.isOffBody)) {
                    resetSessionTimer("Đã ngắt tiếp xúc - Đặt lại bộ đếm về 0s")
                    break
                }
                if (!current.isSimulated && !current.isEcgLeadContact) {
                    val timeSince = System.currentTimeMillis() - lastLeadContactTimeMs
                    if (timeSince >= 1000L) {
                        _heartRateData.update {
                            it.copy(
                                isMeasuring = false,
                                isSessionActive = false,
                                isSessionCompleted = false,
                                isPoorFitOrFlatline = true,
                                isEcgLeadContact = false,
                                bpm = 0,
                                statusMessage = "Mất tiếp xúc ngón tay quá 1 giây"
                            )
                        }
                        broadcastMeasurementState()
                        break
                    }
                    continue
                }

                if (!current.isSimulated && signalProcessor.isFlatlineDetected()) {
                    _heartRateData.update {
                        it.copy(
                            isMeasuring = false,
                            isSessionActive = false,
                            isSessionCompleted = false,
                            isPoorFitOrFlatline = true,
                            isEcgLeadContact = false,
                            bpm = 0,
                            statusMessage = "Đồ thị phẳng trong 3 giây: Kiểm tra tiếp xúc"
                        )
                    }
                    broadcastMeasurementState()
                    break
                }

                val nextElapsed = current.sessionElapsedSeconds + 1
                if (nextElapsed >= current.sessionTargetSeconds) {
                    _heartRateData.update {
                        it.copy(
                            sessionElapsedSeconds = it.sessionTargetSeconds,
                            isSessionActive = false,
                            isSessionCompleted = true,
                            statusMessage = "Hoàn thành phiên đo!"
                        )
                    }
                    broadcastMeasurementState()
                    onSessionFinished()
                    break
                } else {
                    _heartRateData.update {
                        it.copy(
                            sessionElapsedSeconds = nextElapsed,
                            isSessionActive = true,
                            statusMessage = if (it.isSimulated) "Mô phỏng: ${nextElapsed}/${it.sessionTargetSeconds}s" else "Đang đo: ${nextElapsed}/${it.sessionTargetSeconds}s"
                        )
                    }
                    broadcastMeasurementState()
                }
            }
        }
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
        val isQuick = current.activeModelId == "quick_heart_rate"
        _heartRateData.value = current.copy(
            sessionTargetSeconds = if (isQuick) 5 else 30,
            sessionElapsedSeconds = 0,
            isSessionActive = false,
            isSessionCompleted = false,
            isEcgLeadContact = isQuick,
            bpm = 0,
            totalBeatsAnalyzed = 0,
            statusMessage = if (current.isOffBody) "Đeo đồng hồ lên cổ tay" else if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Đặt nhẹ ngón tay lên phím trên",
            hrvResult = null,
            afibResult = null,
            classCounts = listOf(0, 0, 0, 0, 0),
            sampleBeat = emptyList(),
            syncStatusMessage = ""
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
        signalProcessor.stopSessionWaveformRecording()
        val beatsToAnalyze = synchronized(sessionBeats) { sessionBeats.toList() }
        var totalBeats = beatsToAnalyze.size
        lastSessionAbnormalBeats.clear()
        synchronized(currentSessionSymptoms) { currentSessionSymptoms.clear() }

        val classCounts = IntArray(5)
        val probSums = FloatArray(5)
        var totalLatency = 0L
        var confSum = 0f

        if (totalBeats > 0) {
            classifier.resetConsensus()
            for (entry in beatsToAnalyze) {
                val res = classifier.classifySingleBeat(entry.beat200)
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs

                if (cid != 0) {
                    val beatObj = JSONObject().apply {
                        put("peakIndex", entry.peakSampleIndex / 2)
                        put("classId", cid)
                        put("aamiClass", res.aamiClass)
                        put("confidence", (kotlin.math.round(res.confidence * 1000f) / 1000f).toDouble())
                        put("label", res.label)
                        val snippetArr = JSONArray()
                        for (v in entry.beat200) {
                            snippetArr.put((kotlin.math.round(v * 1000f) / 1000f).toDouble())
                        }
                        put("beatSnippet", snippetArr)
                    }
                    lastSessionAbnormalBeats.add(beatObj)
                }
            }
        } else if (_heartRateData.value.isSimulated) {
            classifier.resetConsensus()
            repeat(35) { idx ->
                val isPvc = (idx % 14 == 0)
                val beat = generateAlignedBeatWindow(forcePvc = isPvc)
                val res = classifier.classifySingleBeat(beat)
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs

                if (cid != 0) {
                    val beatObj = JSONObject().apply {
                        put("peakIndex", idx * 154)
                        put("classId", cid)
                        put("aamiClass", res.aamiClass)
                        put("confidence", (kotlin.math.round(res.confidence * 1000f) / 1000f).toDouble())
                        put("label", res.label)
                        val snippetArr = JSONArray()
                        for (v in beat) {
                            snippetArr.put((kotlin.math.round(v * 1000f) / 1000f).toDouble())
                        }
                        put("beatSnippet", snippetArr)
                    }
                    lastSessionAbnormalBeats.add(beatObj)
                }
            }
            totalBeats = 35
        } else {
            totalBeats = 0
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

        val rawAvgBpm = signalProcessor.getSessionAverageBpm()
        val avgBpm = if (_heartRateData.value.isSimulated && rawAvgBpm <= 0) 72 else rawAvgBpm

        val simpleDesc: String
        val advice: String

        val rrFeatures = signalProcessor.getRrFeatures()
        val afibRes = afibClassifier.classify(rrFeatures)
        val noiseRatio = signalProcessor.getNoiseRatioInSession()
        val sqiScore = signalProcessor.getSignalQualityScore()

        val normalCount = classCounts[0]
        val normalRatio = if (evaluatedCount > 0) normalCount.toFloat() / evaluatedCount else 1.0f

        if (evaluatedCount < 5 || noiseRatio >= 0.35f || sqiScore < 45) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = if (noiseRatio >= 0.35f || sqiScore < 45)
                "Tín hiệu bị nhiễu do cử động hoặc rung tay trong quá trình đo (Độ sạch tín hiệu SQI: ${sqiScore}%)."
            else
                "Chưa trích xuất đủ nhịp QRS rõ ràng do tiếp xúc điện cực kém."
            advice = "Tựa cẳng tay lên bàn phẳng, giữ ngón tay yên trên nút Home và thử đo lại."
            isNormalSession = false
        } else if (afibRes.isValid && afibRes.isAfib && normalRatio < 0.85f) {
            finalClassId = 0
            finalAami = "AF"
            finalLabel = "Nghi ngờ Rung nhĩ"
            simpleDesc = "Phát hiện nhịp tim không đều hoàn toàn (khoảng cách R-R biến thiên hỗn loạn, độ tin cậy " + "%.1f".format(afibRes.probability * 100) + "%)."
            advice = "Dấu hiệu nghi rung nhĩ (AFib) chỉ mang tính sàng lọc tham khảo, không khẳng định bệnh lý. Bạn nên nghỉ ngơi và đi khám chuyên khoa tim mạch."
            isNormalSession = false
        } else if (pvcCount >= 3 || (evaluatedCount >= 10 && pvcCount.toFloat() / evaluatedCount >= 0.10f)) {
            finalClassId = 2
            finalAami = "V"
            finalLabel = "Ngoại tâm thu thất"
            simpleDesc = "Ghi nhận $pvcCount/$evaluatedCount nhịp có hình thái gợi ý ngoại tâm thu thất (PVC)."
            advice = "Kết quả chỉ mang tính sàng lọc tham khảo. Nên nghỉ ngơi và tham vấn bác sĩ chuyên khoa tim mạch."
            isNormalSession = false
        } else if (svebCount >= 3 || (evaluatedCount >= 10 && svebCount.toFloat() / evaluatedCount >= 0.10f)) {
            finalClassId = 1
            finalAami = "S"
            finalLabel = "Ngoại tâm thu trên thất"
            simpleDesc = "Ghi nhận $svebCount/$evaluatedCount nhịp có hình thái gợi ý nhịp sớm trên thất (SVEB)."
            advice = "Kết quả chỉ mang tính sàng lọc tham khảo. Hãy nghỉ ngơi thư giãn và tham khảo ý kiến bác sĩ nếu cần."
            isNormalSession = false
        } else if (fusionCount >= 3) {
            finalClassId = 3
            finalAami = "F"
            finalLabel = "Nhịp hợp nhất"
            simpleDesc = "Ghi nhận $fusionCount/$evaluatedCount nhịp có dạng sóng giao thoa (Fusion)."
            advice = "Kết quả mang tính tham khảo kỹ thuật. Giữ yên tư thế và đo lại hoặc hỏi ý kiến bác sĩ."
            isNormalSession = false
        } else if (unknownCount.toFloat() / evaluatedCount >= 0.50f) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Hơn 50% số nhịp bị biến dạng hoặc không rõ phức hợp QRS chuẩn."
            advice = "Vui lòng làm sạch ngón tay, tựa tay lên mặt phẳng và thử đo lại."
            isNormalSession = false
        } else if (avgBpm in 30..49) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim chậm"
            simpleDesc = "Nhịp tim trung bình $avgBpm BPM thấp hơn mức sinh lý thông thường khi nghỉ ngơi (< 50 BPM)."
            advice = "Nếu bạn không phải vận động viên thể thao và cảm thấy mệt mỏi, hãy tham khảo ý kiến bác sĩ."
            isNormalSession = false
        } else if (avgBpm >= 115) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim nhanh"
            simpleDesc = "Nhịp tim trung bình $avgBpm BPM cao hơn mức bình thường khi nghỉ ngơi (> 110 BPM)."
            advice = "Hãy ngồi thư giãn, hít thở sâu và đo lại sau vài phút nghỉ ngơi."
            isNormalSession = false
        } else if (pvcCount in 1..2) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang (Vài nhịp phụ đơn lẻ)"
            simpleDesc = "Đa số nhịp đều đặn thuộc nhóm N, ghi nhận $pvcCount nhịp sớm rải rác (Tham khảo)."
            advice = "Kết quả sàng lọc tham khảo trên đạo trình Lead I, không thay thế chẩn đoán y khoa."
            isNormalSession = true
        } else {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang bình thường"
            simpleDesc = "Hình thái phức hợp QRS ổn định trong 30 giây đo theo phân loại AAMI."
            advice = "Kết quả chỉ mang tính tham khảo sàng lọc, không thay thế thiết bị điện tim y tế 12 đạo trình."
            isNormalSession = true
        }

        val avgConf = if (evaluatedCount > 0) (confSum / evaluatedCount).coerceIn(0f, 99.5f) else 0.0f
        val avgLatency = if (evaluatedCount > 0) totalLatency / evaluatedCount else 0L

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

        val sampleSnippet = synchronized(sessionBeats) {
            sessionSampleBeat?.toList() ?: _waveformPoints.value.take(200)
        }
        val hrv = signalProcessor.getHrvResult()
        val sqi = signalProcessor.getSignalQualityScore()

        // 1. HIỂN THỊ KẾT QUẢ CHI TIẾT CỦA MODEL 1D-CNN TRÊN ĐỒNG HỒ TRƯỚC
        _classificationResult.value = finalResult
        _heartRateData.update {
            it.copy(
                bpm = avgBpm,
                totalBeatsAnalyzed = evaluatedCount,
                isMeasuring = false,
                isSessionActive = false,
                isSessionCompleted = true,
                isEcgLeadContact = false,
                statusMessage = "Đã hoàn tất phân tích 1D-CNN",
                hrvResult = hrv,
                afibResult = afibRes,
                classCounts = classCounts.toList(),
                sampleBeat = sampleSnippet,
                sqiScore = sqi,
                syncStatusMessage = "Đã hiển thị kết quả model 1D-CNN • Đang đồng bộ sang Mobile..."
            )
        }

        stopSamsungEcgTracker()
        inferenceJob?.cancel()
        inferenceJob = null
        sessionJob?.cancel()
        sessionJob = null
        simulationJob?.cancel()
        simulationJob = null

        vibrateDouble()

        // 2. SAU KHI ĐỒNG HỒ ĐÃ HIỂN THỊ KẾT QUẢ CHI TIẾT -> TRUYỀN BÁO CÁO SANG MOBILE
        sendSessionCompletedToPhone(
            finalResult = finalResult,
            totalBeats = evaluatedCount,
            classCounts = classCounts,
            sampleSnippet = sampleSnippet,
            isSimulated = _heartRateData.value.isSimulated,
            afibResult = afibRes
        )
    }

    fun resyncLatestSessionToPhone() {
        val jsonStr = lastCompletedSessionJson ?: run {
            val pending = offlinePrefs.getStringSet("pending_sessions", emptySet())?.lastOrNull()
            pending
        } ?: return
        _heartRateData.update {
            it.copy(syncStatusMessage = "Đang đồng bộ lại qua Wearable Data Layer...")
        }
        scope.launch(Dispatchers.IO) {
            pushSessionJsonViaDataLayer(jsonStr)
        }
    }

    private fun sendSessionCompletedToPhone(
        finalResult: EcgClassificationResult,
        totalBeats: Int,
        classCounts: IntArray,
        sampleSnippet: List<Float>,
        isSimulated: Boolean = false,
        afibResult: AfibResult? = null,
        overrideDurationSeconds: Int = 30,
        overrideAvgBpm: Int? = null
    ) {
        scope.launch(Dispatchers.IO) {
            val sdfTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            val sdfDate = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
            val now = java.util.Date()
            val timestamp = now.time

            val json = JSONObject().apply {
                put("path", "/ecg_session_completed")
                put("id", "session_$timestamp")
                put("timestamp", timestamp)
                put("timeFormatted", sdfTime.format(now))
                put("dateFormatted", sdfDate.format(now))
                put("durationSeconds", overrideDurationSeconds)
                put("totalBeats", totalBeats)
                val finalAvgBpm = overrideAvgBpm ?: signalProcessor.getSessionAverageBpm().let {
                    if (isSimulated && it <= 0) 72 else it
                }
                put("avgBpm", finalAvgBpm)
                put("diagnosisLabel", finalResult.label)
                put("aamiClass", finalResult.aamiClass)
                put("classId", finalResult.classId)
                put("confidence", (kotlin.math.round(finalResult.confidence * 10f) / 10f).toDouble())
                put("latencyMs", finalResult.latencyMs)
                put("isNormal", finalResult.isNormal)
                put("isSimulated", isSimulated)
                put("activeModelId", classifier.activeModelId)
                put("activeModelName", classifier.activeModelName)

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

                val fullWave = signalProcessor.getSessionWaveformDownsampled(step = 2)
                val fullWaveArray = JSONArray()
                if (fullWave.isNotEmpty()) {
                    for (p in fullWave) {
                        fullWaveArray.put((kotlin.math.round(p * 1000f) / 1000f).toDouble())
                    }
                } else if (isSimulated) {
                    repeat(5400) { idx ->
                        val phase = (idx % 180) / 180.0
                        val v = 0.5 + 0.3 * kotlin.math.sin(phase * 2 * Math.PI)
                        fullWaveArray.put((kotlin.math.round(v * 1000.0) / 1000.0))
                    }
                }
                put("fullWaveform", fullWaveArray)
                put("abnormalBeats", JSONArray(lastSessionAbnormalBeats))

                val hrv = signalProcessor.getHrvResult()
                put("rmssdMs", hrv.rmssdMs)
                put("sdnnMs", hrv.sdnnMs)
                put("stressLevel", hrv.stressLevel)
                put("stressScore", hrv.stressScore)
                put("hrvValid", hrv.isValid)
                put("isAfib", afibResult?.isAfib ?: false)
                put("afibProbability", afibResult?.probability?.let { (kotlin.math.round(it * 1000f) / 1000f).toDouble() } ?: 0.0)
                put("afibValid", afibResult?.isValid ?: false)
                put("sqiScore", signalProcessor.getSignalQualityScore())
                val sympArray = JSONArray()
                synchronized(currentSessionSymptoms) {
                    currentSessionSymptoms.forEach { sympArray.put(it) }
                }
                put("symptoms", sympArray)
            }

            val jsonString = json.toString()
            lastCompletedSessionJson = jsonString

            savePendingOfflineSession(jsonString)

            // Chờ 800ms để giao diện trên đồng hồ hiển thị trọn vẹn kết quả chi tiết của model đã train trước khi đẩy sang Mobile
            delay(800)

            pushSessionJsonViaDataLayer(jsonString)
        }
    }

    private fun pushSessionJsonViaDataLayer(jsonString: String) {
        try {
            val timestamp = try {
                JSONObject(jsonString).optLong("timestamp", System.currentTimeMillis())
            } catch (_: Exception) {
                System.currentTimeMillis()
            }
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            // Kênh 1: Ghi vào Wearable DataClient (/ecg_session_report)
            val latestDataReq = PutDataMapRequest.create("/ecg_session_report").apply {
                dataMap.putString("session_json", jsonString)
                dataMap.putLong("timestamp", timestamp)
                dataMap.putLong("sync_nonce", System.nanoTime())
            }.asPutDataRequest().setUrgent()

            val historyItemReq = PutDataMapRequest.create("/ecg_session_report/$timestamp").apply {
                dataMap.putString("session_json", jsonString)
                dataMap.putLong("timestamp", timestamp)
            }.asPutDataRequest().setUrgent()

            dataClient.putDataItem(latestDataReq).addOnSuccessListener {
                Log.i(TAG, "Đã ghi báo cáo phiên đo vào Wearable DataClient (/ecg_session_report)")
                _heartRateData.update {
                    it.copy(syncStatusMessage = "✓ Đã đồng bộ sang Mobile (Wearable Data Layer)")
                }
            }
            dataClient.putDataItem(historyItemReq)

            // Kênh 2: Gửi qua Wearable MessageClient tới các Node đang kết nối
            nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                if (nodes.isNotEmpty()) {
                    _isPhoneConnected.value = true
                    cachedTargetNodeId = nodes.first().id
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, "/ecg_session_completed", payload)
                            .addOnSuccessListener {
                                _heartRateData.update {
                                    it.copy(syncStatusMessage = "Đã gửi sang ${node.displayName} • Chờ Phone ACK...")
                                }
                            }
                    }
                }
            }

            // Kênh 3: Đẩy đồng thời qua cầu nối Data Layer (Wi-Fi LAN UDP/TCP & Bluetooth RFCOMM) cho các máy điện thoại bị lỗi 17 API_UNAVAILABLE
            val deliveredViaBridge = sendToDataLayerBridgeSockets(jsonString)
            broadcastSessionViaUdpLan(jsonString)
            if (deliveredViaBridge) {
                _heartRateData.update {
                    it.copy(syncStatusMessage = "Đã truyền qua Bridge • Chờ Phone ACK...")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi đồng bộ qua Wearable Data Layer: ${e.message}", e)
        }
    }

    // -------------------------------------------------------------
    // CẦU NỐI WEARABLE DATA LAYER ĐA KÊNH (HỖ TRỢ ĐIỆN THOẠI BỊ LỖI 17 API_UNAVAILABLE)
    // -------------------------------------------------------------
    private fun startDataLayerBridgeServers() {
        startBluetoothDataLayerServer()
        startWifiLanDataLayerServer()
    }

    private fun stopDataLayerBridgeServers() {
        btServerJob?.cancel()
        btServerJob = null
        btClientReceiveJob?.cancel()
        btClientReceiveJob = null
        wifiUdpJob?.cancel()
        wifiUdpJob = null
        wifiTcpServerJob?.cancel()
        wifiTcpServerJob = null
        try { connectedClientSocket?.close() } catch (_: Exception) {}
        connectedClientSocket = null
        try { bluetoothServerSocket?.close() } catch (_: Exception) {}
        bluetoothServerSocket = null
        try { connectedTcpSocket?.close() } catch (_: Exception) {}
        connectedTcpSocket = null
    }

    private fun broadcastSessionViaUdpLan(jsonString: String) {
        scope.launch(Dispatchers.IO) {
            try {
                DatagramSocket().use { udpSocket ->
                    udpSocket.broadcast = true
                    val bytes = jsonString.toByteArray(Charsets.UTF_8)
                    if (bytes.size < 60000) {
                        val bcastAddr = InetAddress.getByName("255.255.255.255")
                        val pkt = DatagramPacket(bytes, bytes.size, bcastAddr, 48951)
                        udpSocket.send(pkt)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun startWifiLanDataLayerServer() {
        if (wifiTcpServerJob?.isActive != true) {
            wifiTcpServerJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    var server: ServerSocket? = null
                    try {
                        server = ServerSocket(48952)
                        Log.i(TAG, "Wi-Fi Data Layer Bridge TCP Server lắng nghe tại cổng 48952")
                        while (isActive) {
                            val client = server.accept() ?: break
                            connectedTcpSocket = client
                            _isPhoneConnected.value = true
                            handleBridgeStream(client.inputStream, { line ->
                                synchronized(socketLock) {
                                    client.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
                                    client.outputStream.flush()
                                }
                            })
                        }
                    } catch (_: Exception) {
                    } finally {
                        try { server?.close() } catch (_: Exception) {}
                    }
                    delay(2000)
                }
            }
        }

        if (wifiUdpJob?.isActive != true) {
            wifiUdpJob = scope.launch(Dispatchers.IO) {
                var udp: DatagramSocket? = null
                try {
                    udp = DatagramSocket(48951).apply { broadcast = true }
                    val buf = ByteArray(4096)
                    while (isActive) {
                        val pkt = DatagramPacket(buf, buf.size)
                        udp.receive(pkt)
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                        if (msg.contains("DISCOVER_WATCH_DATA_LAYER")) {
                            val ack = buildWatchStatusJson("/handshake_ack").toByteArray(Charsets.UTF_8)
                            val reply = DatagramPacket(ack, ack.size, pkt.address, pkt.port)
                            udp.send(reply)
                            // Gửi luôn các phiên đo chờ đồng bộ tới IP điện thoại vừa tìm thấy
                            flushPendingSessionsToUdpAddress(pkt.address)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    try { udp?.close() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun flushPendingSessionsToUdpAddress(phoneAddress: InetAddress) {
        scope.launch(Dispatchers.IO) {
            try {
                val pending = synchronized(this@HeartRateSensorManager) {
                    offlinePrefs.getStringSet("pending_sessions", emptySet())?.toSet() ?: emptySet()
                }
                val latest = lastCompletedSessionJson
                val allToSync = if (latest != null) (pending + latest) else pending
                if (allToSync.isEmpty()) return@launch

                DatagramSocket().use { udpSocket ->
                    for (sessionJson in allToSync) {
                        val bytes = sessionJson.toByteArray(Charsets.UTF_8)
                        if (bytes.size < 60000) {
                            val pkt = DatagramPacket(bytes, bytes.size, phoneAddress, 48951)
                            udpSocket.send(pkt)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothDataLayerServer() {
        val adapter = bluetoothAdapter ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasConnect = androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasConnect) return
        }
        if (btServerJob?.isActive == true && bluetoothServerSocket != null) return

        btServerJob?.cancel()
        btServerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (!adapter.isEnabled) {
                    delay(4000)
                    continue
                }
                try { bluetoothServerSocket?.close() } catch (_: Exception) {}

                try {
                    val server = try {
                        adapter.listenUsingInsecureRfcommWithServiceRecord("GalaxyWatchEcg", SPP_UUID)
                    } catch (e1: Exception) {
                        adapter.listenUsingRfcommWithServiceRecord("GalaxyWatchEcg", SPP_UUID)
                    }
                    bluetoothServerSocket = server
                    Log.i(TAG, "Bluetooth Data Layer Fallback Server sẵn sàng nhận kết nối từ Mobile...")

                    while (isActive) {
                        val clientSocket = try { server.accept() } catch (_: Exception) { break }
                        if (clientSocket != null) {
                            Log.i(TAG, "Mobile đã kết nối vào Data Layer Fallback Channel!")
                            try { connectedClientSocket?.close() } catch (_: Exception) {}
                            connectedClientSocket = clientSocket
                            _isPhoneConnected.value = true
                            vibrateShort()

                            val ack = buildWatchStatusJson("/handshake_ack")
                            sendToDataLayerBridgeSockets(ack)
                            flushPendingOfflineSessions()

                            btClientReceiveJob?.cancel()
                            btClientReceiveJob = scope.launch(Dispatchers.IO) {
                                handleBridgeStream(clientSocket.inputStream) { line ->
                                    sendToDataLayerBridgeSockets(line)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Bluetooth Data Layer Server: ${e.localizedMessage}")
                }
                delay(1500)
            }
        }
    }

    private fun handleBridgeStream(inputStream: java.io.InputStream, replyWriter: (String) -> Unit) {
        try {
            val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
            // Ngay khi kết nối, đẩy trạng thái hiện tại và toàn bộ báo cáo phiên đo chưa đồng bộ
            replyWriter(buildWatchStatusJson("/handshake_ack"))
            val pending = synchronized(this@HeartRateSensorManager) {
                offlinePrefs.getStringSet("pending_sessions", emptySet())?.toSet() ?: emptySet()
            }
            val latest = lastCompletedSessionJson
            val allSessions = if (latest != null) (pending + latest) else pending
            for (sessionJson in allSessions) {
                replyWriter(sessionJson)
            }

            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) {
                    try {
                        val json = JSONObject(line)
                        val path = json.optString("path", "")
                        handleRemoteCommand(path, line, null)
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    private fun sendToDataLayerBridgeSockets(jsonString: String): Boolean {
        var sentAny = false
        val btSock = connectedClientSocket
        if (btSock != null && btSock.isConnected) {
            try {
                synchronized(socketLock) {
                    btSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                    btSock.outputStream.flush()
                }
                sentAny = true
            } catch (_: Exception) {
                try { btSock.close() } catch (_: Exception) {}
                connectedClientSocket = null
            }
        }

        val tcpSock = connectedTcpSocket
        if (tcpSock != null && tcpSock.isConnected && !tcpSock.isClosed) {
            try {
                synchronized(socketLock) {
                    tcpSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                    tcpSock.outputStream.flush()
                }
                sentAny = true
            } catch (_: Exception) {
                try { tcpSock.close() } catch (_: Exception) {}
                connectedTcpSocket = null
            }
        }
        return sentAny
    }

    @Synchronized
    private fun savePendingOfflineSession(sessionJson: String) {
        try {
            val existing = offlinePrefs.getStringSet("pending_sessions", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
            existing.add(sessionJson)
            val trimmed = if (existing.size > 10) {
                existing.sortedBy {
                    try { JSONObject(it).optLong("timestamp", 0L) } catch (_: Exception) { 0L }
                }.takeLast(10).toSet()
            } else {
                existing
            }
            offlinePrefs.edit().putStringSet("pending_sessions", trimmed).apply()
            Log.d(TAG, "Đã lưu phiên đo vào bộ nhớ đệm offline Watch. Tổng: ${trimmed.size} phiên chờ đồng bộ.")
        } catch (_: Exception) {}
    }

    @Synchronized
    private fun removePendingOfflineSessionById(sessionId: String) {
        try {
            val existing = offlinePrefs.getStringSet("pending_sessions", emptySet())?.toMutableSet() ?: mutableSetOf()
            val iterator = existing.iterator()
            var changed = false
            while (iterator.hasNext()) {
                val item = iterator.next()
                try {
                    val obj = JSONObject(item)
                    if (obj.optString("id") == sessionId || obj.optLong("timestamp").toString() == sessionId || "session_${obj.optLong("timestamp")}" == sessionId) {
                        iterator.remove()
                        changed = true
                    }
                } catch (_: Exception) {}
            }
            if (changed) {
                offlinePrefs.edit().putStringSet("pending_sessions", existing).apply()
                Log.d(TAG, "Đã xóa phiên đo $sessionId khỏi offline cache sau khi nhận ACK. Còn lại: ${existing.size}")
            }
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

    private fun flushPendingOfflineSessions() {
        scope.launch(Dispatchers.IO) {
            try {
                val pending = synchronized(this@HeartRateSensorManager) {
                    offlinePrefs.getStringSet("pending_sessions", emptySet())?.toSet() ?: emptySet()
                }
                val latest = lastCompletedSessionJson
                val allToSync = if (latest != null) (pending + latest) else pending
                if (allToSync.isEmpty()) return@launch
                Log.i(TAG, "Bắt đầu đồng bộ ${allToSync.size} phiên đo từ Watch sang Mobile...")

                for (sessionJson in allToSync) {
                    pushSessionJsonViaDataLayer(sessionJson)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi khi đồng bộ offline sessions: ${e.message}")
            }
        }
    }

    // -------------------------------------------------------------
    // QUẢN LÝ VÀ CHUYỂN ĐỔI MÔ HÌNH ĐỘNG QUA WEARABLE DATA LAYER (OTA AI MODEL DEPLOYMENT)
    // -------------------------------------------------------------
    private val modelTransferLock = Any()
    private var tempModelId: String = ""
    private var tempModelName: String = ""
    private var tempTotalBytes: Long = 0L
    private var tempTotalChunks: Int = 0
    private var tempExpectedSha256: String = ""
    private val receivedChunks = java.util.TreeMap<Int, ByteArray>()

    companion object {
        private const val MAX_OTA_MODEL_BYTES = 2L * 1024L * 1024L
        private const val MAX_OTA_CHUNKS = 128
    }

    private fun computeSha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun handleModelSwitch(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            val modelId = json.optString("modelId", "").take(64)
            val modelName = json.optString("modelName", "").take(80)
            val fileName = json.optString("fileName", "")

            Log.i(TAG, "Yêu cầu chuyển đổi nhanh sang model: $modelName ($modelId, $fileName)")

            val switched = classifier.switchModel(modelId, modelName, fileName)
            if (switched) {
                val isQuick = (modelId == "quick_heart_rate")
                sessionJob?.cancel()
                sessionJob = null
                simulationJob?.cancel()
                simulationJob = null

                if (isQuick) {
                    stopSamsungEcgTracker()
                    watchdogJob?.cancel()
                    watchdogJob = null
                    inferenceJob?.cancel()
                    inferenceJob = null
                    signalProcessor.reset()
                } else {
                    lastPpgBpm = 0
                    signalProcessor.reset()
                    startSamsungEcgTracker()
                    startWatchdog()
                    startInferenceLoop()
                }

                val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
                prefs.edit()
                    .putString("active_model_id", modelId)
                    .putString("active_model_name", modelName)
                    .putLong("active_model_installed_at", System.currentTimeMillis())
                    .apply()

                vibrateShort()

                _heartRateData.update {
                    it.copy(
                        activeModelId = modelId,
                        activeModelName = modelName,
                        sessionTargetSeconds = if (isQuick) 5 else 30,
                        sessionElapsedSeconds = 0,
                        isSessionActive = false,
                        isSessionCompleted = false,
                        isMeasuring = false,
                        isPoorFitOrFlatline = false,
                        isEcgLeadContact = isQuick,
                        isSamsungBioActiveActive = (!isQuick && isSamsungServiceConnected),
                        bpm = 0,
                        statusMessage = if (isQuick) "Sẵn sàng đo nhịp tim" else "Sẵn sàng đo ECG",
                        classCounts = listOf(0, 0, 0, 0, 0),
                        sampleBeat = emptyList(),
                        syncStatusMessage = ""
                    )
                }

                sendModelTransferStatus(
                    status = "SUCCESS",
                    progress = 100,
                    modelId = modelId,
                    modelName = modelName,
                    message = "Đã kích hoạt thành công $modelName trên Galaxy Watch!",
                    targetNodeId = fromNodeId
                )

                broadcastMeasurementState()
            } else {
                Log.w(TAG, "Model $modelName chưa có trong assets, thông báo cần truyền file OTA")
                sendModelTransferStatus(
                    status = "NEED_OTA",
                    progress = 0,
                    modelId = modelId,
                    modelName = modelName,
                    message = "Chưa có sẵn mô hình trên đồng hồ, cần truyền tải file",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    private fun handleModelTransferStart(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            try {
                val requestedBytes = json.optLong("totalBytes", 0L)
                val requestedChunks = json.optInt("totalChunks", 1)
                if (requestedBytes <= 0L || requestedBytes > MAX_OTA_MODEL_BYTES || requestedChunks !in 1..MAX_OTA_CHUNKS) {
                    throw IllegalArgumentException("Kích thước model ($requestedBytes bytes) không hợp lệ hoặc vượt quá ngân sách 2 MB")
                }

                tempModelId = json.optString("modelId", "custom_model").take(64)
                tempModelName = json.optString("modelName", "Mô hình mới").take(80)
                tempTotalBytes = requestedBytes
                tempTotalChunks = requestedChunks
                tempExpectedSha256 = json.optString("sha256", "").lowercase()
                receivedChunks.clear()

                if (_heartRateData.value.isMeasuring) {
                    stopListening()
                }

                val tempFile = java.io.File(context.cacheDir, "temp_model_download.tflite")
                if (tempFile.exists()) tempFile.delete()

                _heartRateData.update {
                    it.copy(statusMessage = "Chuẩn bị nạp $tempModelName (0%)")
                }

                sendModelTransferStatus(
                    status = "READY",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Watch sẵn sàng nhận dữ liệu model qua Data Layer",
                    targetNodeId = fromNodeId
                )
            } catch (e: Exception) {
                receivedChunks.clear()
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Từ chối nhận model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    private fun handleModelTransferChunk(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            try {
                val chunkIndex = json.optInt("chunkIndex", -1)
                val totalChunks = json.optInt("totalChunks", tempTotalChunks).coerceAtLeast(1)
                if (chunkIndex !in 0 until totalChunks || totalChunks > MAX_OTA_CHUNKS) {
                    throw IllegalArgumentException("Chỉ số khối không hợp lệ: $chunkIndex/$totalChunks")
                }

                val base64Data = json.optString("data", "")
                val bytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                receivedChunks[chunkIndex] = bytes

                val currentBytes = receivedChunks.values.sumOf { it.size.toLong() }
                if (currentBytes > MAX_OTA_MODEL_BYTES) {
                    receivedChunks.clear()
                    throw IllegalStateException("Tổng dữ liệu nhận vượt quá giới hạn 2 MB")
                }

                val progress = (receivedChunks.size * 100 / totalChunks).coerceIn(1, 99)
                _heartRateData.update {
                    it.copy(statusMessage = "Đang nạp $tempModelName ($progress%)")
                }

                sendModelTransferStatus(
                    status = "DOWNLOADING",
                    progress = progress,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Đã nhận ${receivedChunks.size}/$totalChunks khối",
                    targetNodeId = fromNodeId
                )
            } catch (e: Exception) {
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi lưu khối model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    private fun handleModelTransferComplete(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            val tempFile = java.io.File(context.cacheDir, "temp_model_download.tflite")
            try {
                val modelId = json.optString("modelId", tempModelId).take(64)
                val modelName = json.optString("modelName", tempModelName).take(80)
                val expectedSha = json.optString("sha256", tempExpectedSha256).lowercase()

                if (tempTotalChunks <= 0 || receivedChunks.size != tempTotalChunks) {
                    throw IllegalStateException("Thiếu khối dữ liệu (${receivedChunks.size}/$tempTotalChunks khối)")
                }
                for (idx in 0 until tempTotalChunks) {
                    if (!receivedChunks.containsKey(idx)) {
                        throw IllegalStateException("Mất khối dữ liệu thứ $idx")
                    }
                }

                val bos = java.io.ByteArrayOutputStream(tempTotalBytes.toInt().coerceAtLeast(1024))
                for (idx in 0 until tempTotalChunks) {
                    bos.write(receivedChunks[idx]!!)
                }
                val assembledBytes = bos.toByteArray()
                receivedChunks.clear()

                if (assembledBytes.isEmpty() || assembledBytes.size.toLong() > MAX_OTA_MODEL_BYTES) {
                    throw IllegalStateException("Dung lượng file model (${assembledBytes.size} bytes) không hợp lệ")
                }
                if (tempTotalBytes > 0L && assembledBytes.size.toLong() != tempTotalBytes) {
                    throw IllegalStateException("Kích thước nhận (${assembledBytes.size} B) lệch so với khai báo ($tempTotalBytes B)")
                }
                if (expectedSha.isNotBlank()) {
                    val actualSha = computeSha256Hex(assembledBytes)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        throw SecurityException("Mã kiểm tra toàn vẹn SHA-256 không khớp!")
                    }
                }

                tempFile.writeBytes(assembledBytes)
                if (!classifier.validateModelFile(tempFile)) {
                    tempFile.delete()
                    throw IllegalArgumentException("File .tflite không hợp lệ hoặc không khớp chuẩn input [1,200,1] / output [1,5]")
                }

                val modelsDir = java.io.File(context.filesDir, "models")
                if (!modelsDir.exists()) modelsDir.mkdirs()
                val activeModelFile = java.io.File(modelsDir, "active_model.tflite")
                tempFile.copyTo(activeModelFile, overwrite = true)
                tempFile.delete()

                val switched = classifier.switchModelFromFile(activeModelFile, modelId, modelName)
                if (switched) {
                    val isQuick = (modelId == "quick_heart_rate")
                    sessionJob?.cancel()
                    sessionJob = null
                    simulationJob?.cancel()
                    simulationJob = null

                    if (isQuick) {
                        stopSamsungEcgTracker()
                        watchdogJob?.cancel()
                        watchdogJob = null
                        inferenceJob?.cancel()
                        inferenceJob = null
                        signalProcessor.reset()
                    } else {
                        lastPpgBpm = 0
                        signalProcessor.reset()
                        startSamsungEcgTracker()
                        startWatchdog()
                        startInferenceLoop()
                    }

                    val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
                    prefs.edit()
                        .putString("active_model_id", modelId)
                        .putString("active_model_name", modelName)
                        .putLong("active_model_installed_at", System.currentTimeMillis())
                        .apply()

                    vibrateShort()

                    _heartRateData.update {
                        it.copy(
                            activeModelId = modelId,
                            activeModelName = modelName,
                            sessionTargetSeconds = if (isQuick) 5 else 30,
                            sessionElapsedSeconds = 0,
                            isSessionActive = false,
                            isSessionCompleted = false,
                            isMeasuring = false,
                            isPoorFitOrFlatline = false,
                            isEcgLeadContact = isQuick,
                            isSamsungBioActiveActive = (!isQuick && isSamsungServiceConnected),
                            bpm = 0,
                            statusMessage = if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Sẵn sàng đo ECG",
                            classCounts = listOf(0, 0, 0, 0, 0),
                            sampleBeat = emptyList(),
                            syncStatusMessage = ""
                        )
                    }

                    sendModelTransferStatus(
                        status = "SUCCESS",
                        progress = 100,
                        modelId = modelId,
                        modelName = modelName,
                        message = "Đã xác thực toàn vẹn và kích hoạt $modelName trên Galaxy Watch!",
                        targetNodeId = fromNodeId
                    )

                    broadcastMeasurementState()
                } else {
                    classifier.resetToDefaultAssetModel()
                    throw IllegalStateException("Không thể khởi tạo TensorFlow Lite runtime cho model mới")
                }
            } catch (e: Exception) {
                receivedChunks.clear()
                try { if (tempFile.exists()) tempFile.delete() } catch (_: Exception) {}
                sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi cài đặt model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    private fun handleModelResetDefault(fromNodeId: String?) {
        try {
            sessionJob?.cancel()
            sessionJob = null
            simulationJob?.cancel()
            simulationJob = null

            classifier.resetToDefaultAssetModel()

            // Gỡ bỏ sạch sẽ file custom model trên đĩa và cache SharedPreferences
            val customModelFile = java.io.File(context.filesDir, "models/active_model.tflite")
            if (customModelFile.exists()) {
                customModelFile.delete()
            }
            val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
            prefs.edit().clear().apply()

            lastPpgBpm = 0
            signalProcessor.reset()
            startSamsungEcgTracker()
            startWatchdog()
            startInferenceLoop()

            vibrateShort()
            _heartRateData.update {
                it.copy(
                    activeModelId = "ecg_1d_cnn",
                    activeModelName = "ECG 1D-CNN (Sàng lọc nhịp AAMI)",
                    sessionTargetSeconds = 30,
                    sessionElapsedSeconds = 0,
                    isSessionActive = false,
                    isSessionCompleted = false,
                    isMeasuring = false,
                    isPoorFitOrFlatline = false,
                    isEcgLeadContact = false,
                    isSamsungBioActiveActive = isSamsungServiceConnected,
                    bpm = 0,
                    statusMessage = "Đã khôi phục model mặc định",
                    classCounts = listOf(0, 0, 0, 0, 0),
                    sampleBeat = emptyList(),
                    syncStatusMessage = ""
                )
            }
            sendModelTransferStatus(
                status = "SUCCESS",
                progress = 100,
                modelId = "ecg_1d_cnn",
                modelName = "ECG 1D-CNN (Sàng lọc nhịp AAMI)",
                message = "Đã gỡ model cũ và khôi phục ECG 1D-CNN mặc định hoàn toàn sạch sẽ",
                targetNodeId = fromNodeId
            )
            broadcastMeasurementState()
        } catch (e: Exception) {
            sendModelTransferStatus(
                status = "ERROR",
                progress = 0,
                modelId = "ecg_1d_cnn",
                modelName = "Mô hình mặc định",
                message = "Lỗi khôi phục: ${e.message}",
                targetNodeId = fromNodeId
            )
        }
    }

    private fun sendModelTransferStatus(
        status: String,
        progress: Int,
        modelId: String,
        modelName: String,
        message: String,
        targetNodeId: String?
    ) {
        scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val json = JSONObject().apply {
                put("path", "/model_transfer_status")
                put("status", status)
                put("progress", progress)
                put("modelId", modelId)
                put("modelName", modelName)
                put("message", message)
                put("timestamp", now)
            }
            val jsonStr = json.toString()
            val payload = jsonStr.toByteArray(Charsets.UTF_8)

            try {
                val putReq = PutDataMapRequest.create("/model_transfer_status").apply {
                    dataMap.putString("status_json", jsonStr)
                    dataMap.putLong("timestamp", now)
                }.asPutDataRequest().setUrgent()
                dataClient.putDataItem(putReq)
            } catch (_: Exception) {}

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

            sendToDataLayerBridgeSockets(jsonStr)
        }
    }
}
