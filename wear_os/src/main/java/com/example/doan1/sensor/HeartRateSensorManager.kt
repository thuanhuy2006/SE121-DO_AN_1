package com.example.doan1.sensor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import com.example.doan1.ml.OtaModelManager
import com.example.doan1.ml.TfliteEcgClassifier
import com.example.doan1.ml.AfibRhythmClassifier
import com.example.doan1.ml.AfibResult
import com.example.doan1.presentation.MainActivity
import com.example.doan1.sync.WatchTransportBridge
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
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

class HeartRateSensorManager(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    @Suppress("DEPRECATION")
    private val offBodySensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)

    @Suppress("DEPRECATION")
    private val heartRateSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
    @Volatile
    private var lastPpgBpm: Int = 0
    private val quickHrSamples = mutableListOf<Int>()

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val classifier = TfliteEcgClassifier(context)
    private val afibClassifier = AfibRhythmClassifier(context)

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
    private var lastCompletedSessionJson: String? = null

    private var simBeatCounter = 0

    private var simulationJob: Job? = null
    private var waveformJob: Job? = null
    private var inferenceJob: Job? = null
    private var beatInferenceJob: Job? = null
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private var sessionJob: Job? = null
    data class SessionBeatEntry(
        val beat200: FloatArray,
        val peakSampleIndex: Int
    )
    data class AnalyzedBeatEntry(
        val entry: SessionBeatEntry,
        val result: EcgClassificationResult
    )
    private val sessionBeats = mutableListOf<SessionBeatEntry>()
    private val sessionAnalyzedBeats = mutableListOf<AnalyzedBeatEntry>()
    private val beatInferenceChannel = Channel<SessionBeatEntry>(Channel.BUFFERED)
    private var sessionSampleBeat: FloatArray? = null
    private val lastSessionAbnormalBeats = mutableListOf<JSONObject>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // P2-1: mọi lệnh OTA model chạy tuần tự trên 1 thread nền riêng (không chặn main thread,
    // vẫn giữ đúng thứ tự start -> chunk -> complete)
    private val otaExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val otaDispatcher = otaExecutor.asCoroutineDispatcher()

    private fun runOtaCommand(path: String, block: () -> Unit) {
        scope.launch(otaDispatcher) {
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi xử lý $path: ${e.message}")
            }
        }
    }

    private val transportBridge: WatchTransportBridge by lazy {
        WatchTransportBridge(
            context = context,
            scope = scope,
            buildStatusJson = ::buildWatchStatusJson,
            onRemoteCommand = ::handleRemoteCommand,
            onPhoneConnectionChanged = { connected -> _isPhoneConnected.value = connected },
            onSyncStatusMessage = { msg -> _heartRateData.update { it.copy(syncStatusMessage = msg) } },
            onBluetoothConnectedHaptic = ::vibrateShort
        )
    }

    private val otaModelManager: OtaModelManager by lazy {
        OtaModelManager(
            context = context,
            classifier = classifier,
            transport = transportBridge,
            stopActiveMeasurementIfRunning = {
                // OTA chạy trên thread nền: dừng cảm biến trên main thread như trước
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (_heartRateData.value.isMeasuring) {
                        stopListening()
                    }
                }
            },
            onTransferStatusUi = { msg -> _heartRateData.update { it.copy(statusMessage = msg) } },
            onModelActivated = ::activateLoadedModelLocked
        )
    }

    @Volatile
    private var lastEventTimeMs: Long = 0L

    @Volatile
    private var lastLeadContactTimeMs: Long = 0L

    @Volatile
    private var lastKnownLeadOff: Int = 5 // 5 = hở mạch / thả tay, 0 = tiếp xúc ngón tay

    @Volatile
    private var lastUiWaveformEmitTimeMs: Long = 0L

    private val fallbackBuffer = ArrayDeque<Float>(maxPoints)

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
                val entry = SessionBeatEntry(beat200.clone(), peakIdx)
                val newCount = synchronized(sessionBeats) {
                    sessionBeats.add(entry)
                    if (sessionSampleBeat == null) {
                        sessionSampleBeat = entry.beat200.clone()
                    }
                    sessionBeats.size
                }
                beatInferenceChannel.trySend(entry)
                _heartRateData.update { it.copy(totalBeatsAnalyzed = newCount) }
            }
        }
        transportBridge.start()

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
        unregisterQuickHeartRateSensor()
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
        transportBridge.flushPendingOfflineSessions()
        broadcastMeasurementState()
    }

    fun exitChargingMode() {
        isCharging = false
        if (isAppInForeground) {
            startListening()
        }
    }

    private fun clearSessionBeatState() {
        synchronized(sessionBeats) {
            sessionBeats.clear()
            sessionAnalyzedBeats.clear()
            sessionSampleBeat = null
        }
        while (beatInferenceChannel.tryReceive().isSuccess) {
            // drain
        }
    }

    fun pauseBackgroundJobs() {
        inferenceJob?.cancel()
        inferenceJob = null
        beatInferenceJob?.cancel()
        beatInferenceJob = null
        waveformJob?.cancel()
        waveformJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    // P1-4: lệnh đo từ điện thoại chỉ được bật cảm biến khi app đang hiển thị
    @Volatile
    private var isAppInForeground = false

    fun onResume() {
        isAppInForeground = true
        isCharging = isDeviceCharging()
        transportBridge.startBridgeServers()
        transportBridge.refreshConnectedNodes()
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
        isAppInForeground = false
        stopSamsungEcgTracker()
        pauseBackgroundJobs()
        // Không gửi heartbeat / flush định kỳ khi app ở nền (tiết kiệm pin)
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    fun dismissSessionResult() {
        signalProcessor.reset()
        clearSessionBeatState()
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
        clearSessionBeatState()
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

    fun release() {
        try {
            context.unregisterReceiver(powerReceiver)
        } catch (_: Exception) {}
        stopListening()
        heartbeatJob?.cancel()
        transportBridge.release()
        disconnectSamsungHealthService()
        classifier.close()
        afibClassifier.close()
        scope.cancel()
        otaExecutor.shutdown()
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

        transportBridge.startBridgeServers()
        transportBridge.refreshConnectedNodes()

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
        unregisterQuickHeartRateSensor()

        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {}

        simulationJob?.cancel()
        simulationJob = null

        waveformJob?.cancel()
        waveformJob = null

        inferenceJob?.cancel()
        inferenceJob = null

        beatInferenceJob?.cancel()
        beatInferenceJob = null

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
    }

    private fun unregisterQuickHeartRateSensor() {
        try {
            heartRateSensor?.let { sensorManager?.unregisterListener(this, it) }
        } catch (_: Exception) {}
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
            if (rawBpm in 35..220) {
                lastPpgBpm = rawBpm
                if (_heartRateData.value.activeModelId == "quick_heart_rate" && _heartRateData.value.isSessionActive) {
                    synchronized(quickHrSamples) {
                        quickHrSamples.add(rawBpm)
                    }
                    _heartRateData.update { it.copy(bpm = rawBpm) }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        _heartRateData.value = _heartRateData.value.copy(accuracy = accuracy)
    }

    private fun handleRemoteCommand(path: String, payloadStr: String, sourceNodeId: String?) {
        when (path) {
            "/handshake_request", "/sync_data_layer" -> {
                _isPhoneConnected.value = true
                vibrateShort()
                transportBridge.sendStatusMessage("/handshake_ack", sourceNodeId, includeDataClient = true)
                transportBridge.flushPendingOfflineSessions()
            }
            "/ping_test" -> {
                _isPhoneConnected.value = true
                vibrateDouble()
                transportBridge.sendStatusMessage("/handshake_ack", sourceNodeId, includeDataClient = true)
                transportBridge.flushPendingOfflineSessions()
            }
            "/disconnect" -> {
                _isPhoneConnected.value = false
            }
            "/start_measurement" -> {
                if (!isAppInForeground) {
                    Log.i(TAG, "Bỏ qua /start_measurement vì ứng dụng đồng hồ đang ở nền")
                    broadcastMeasurementState()
                    return
                }
                vibrateShort()
                startListening(forceSimulation = false)
            }
            "/stop_measurement" -> {
                vibrateShort()
                stopListening()
            }
            "/restart_session" -> {
                if (!isAppInForeground) {
                    Log.i(TAG, "Bỏ qua /restart_session vì ứng dụng đồng hồ đang ở nền")
                    broadcastMeasurementState()
                    return
                }
                vibrateShort()
                restartSession()
            }
            "/set_simulation_mode" -> {
                if (!isAppInForeground) {
                    Log.i(TAG, "Bỏ qua /set_simulation_mode vì ứng dụng đồng hồ đang ở nền")
                    return
                }
                val enable = try {
                    JSONObject(payloadStr).optBoolean("enable", false)
                } catch (_: Exception) {
                    payloadStr.contains("true", ignoreCase = true)
                }
                vibrateShort()
                startListening(forceSimulation = enable)
            }
            "/model_switch" -> runOtaCommand(path) {
                otaModelManager.handleModelSwitch(JSONObject(payloadStr), sourceNodeId)
            }
            "/model_transfer_start" -> runOtaCommand(path) {
                otaModelManager.handleModelTransferStart(JSONObject(payloadStr), sourceNodeId)
            }
            "/model_transfer_chunk" -> runOtaCommand(path) {
                otaModelManager.handleModelTransferChunk(JSONObject(payloadStr), sourceNodeId)
            }
            "/model_transfer_complete" -> runOtaCommand(path) {
                otaModelManager.handleModelTransferComplete(JSONObject(payloadStr), sourceNodeId)
            }
            "/model_reset_default" -> runOtaCommand(path) {
                otaModelManager.handleModelResetDefault(sourceNodeId)
            }
            "/session_ack" -> {
                try {
                    val ackJson = JSONObject(payloadStr)
                    val sessionId = ackJson.optString("sessionId", "")
                    if (sessionId.isNotEmpty()) {
                        transportBridge.removePendingOfflineSessionById(sessionId)
                        val lastJson = lastCompletedSessionJson
                        if (lastJson != null) {
                            try {
                                val lastObj = JSONObject(lastJson)
                                val lastId = lastObj.optString("id", "")
                                val lastTs = lastObj.optLong("timestamp", 0L)
                                if (lastId == sessionId || lastTs.toString() == sessionId || "session_$lastTs" == sessionId) {
                                    lastCompletedSessionJson = null
                                }
                            } catch (_: Exception) {}
                        }
                        transportBridge.deleteSessionDataItem(sessionId)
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
                transportBridge.refreshConnectedNodes()
                val hr = _heartRateData.value
                transportBridge.sendStatusMessage("/watch_status")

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
        clearSessionBeatState()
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
        beatInferenceJob?.cancel()
        beatInferenceJob = scope.launch(Dispatchers.Default) {
            for (entry in beatInferenceChannel) {
                if (!isActive) break
                val hr = _heartRateData.value
                if (hr.activeModelId == "quick_heart_rate" || !hr.isSessionActive) continue
                val res = classifier.classifySingleBeat(entry.beat200)
                synchronized(sessionBeats) {
                    sessionAnalyzedBeats.add(AnalyzedBeatEntry(entry, res))
                }
                if (!res.isNormal) {
                    _classificationResult.value = res
                }
            }
        }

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
                        val lastAnalyzed = synchronized(sessionBeats) { sessionAnalyzedBeats.lastOrNull() }
                        val statusText = if (currentBeatCount > 0) {
                            "Đang thu thập: ${hrData.sessionElapsedSeconds}/30s ($currentBeatCount nhịp)"
                        } else {
                            "Đang ổn định tín hiệu (${hrData.sessionElapsedSeconds}/30s)..."
                        }
                        if (lastAnalyzed == null || lastAnalyzed.result.isNormal) {
                            _classificationResult.value = EcgClassificationResult(
                                classId = 0,
                                aamiClass = "N",
                                label = statusText,
                                confidence = 0f,
                                latencyMs = lastAnalyzed?.result?.latencyMs ?: 0L,
                                isNormal = true
                            )
                        }
                    }
                } else if (hrData.isSimulated) {
                    if (hrData.isSessionActive && !hrData.isSessionCompleted) {
                        simBeatCounter++
                        val isPvc = (simBeatCounter % 14 == 0)
                        val entry = SessionBeatEntry(generateAlignedBeatWindow(forcePvc = isPvc), simBeatCounter * 308)
                        val newCount = synchronized(sessionBeats) {
                            sessionBeats.add(entry)
                            if (sessionSampleBeat == null) {
                                sessionSampleBeat = entry.beat200.clone()
                            }
                            sessionBeats.size
                        }
                        beatInferenceChannel.trySend(entry)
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
        transportBridge.sendStatusMessage("/measurement_state")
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
        beatInferenceJob?.cancel()
        beatInferenceJob = null
        signalProcessor.reset()
        synchronized(quickHrSamples) {
            quickHrSamples.clear()
        }
        lastPpgBpm = 0

        heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }

        val targetSeconds = 5
        val initialBpm = if (simulated) 75 else 0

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
                    unregisterQuickHeartRateSensor()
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
        unregisterQuickHeartRateSensor()
        val samplesCopy = synchronized(quickHrSamples) { quickHrSamples.toList() }
        val medianBpm = if (samplesCopy.isNotEmpty()) {
            val sorted = samplesCopy.sorted()
            sorted[sorted.size / 2]
        } else {
            lastPpgBpm
        }

        if (!simulated && medianBpm <= 30) {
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

        val finalBpm = if (medianBpm > 30) medianBpm else if (simulated) 74 else 75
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

        val finalResult = EcgClassificationResult(
            classId = classId,
            aamiClass = "HR",
            label = label,
            confidence = 0f,
            latencyMs = 0L,
            isNormal = isNormal,
            probabilities = floatArrayOf(0f, 0f, 0f, 0f, 0f),
            simpleDescription = "Nhịp tim trung vị 5s: $finalBpm BPM từ cảm biến quang học PPG đáy đồng hồ.",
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
            // P2-4: đo nhanh PPG không phân loại AAMI, nên không ghi vào phân bố N/S/V/F/Q
            classCounts = IntArray(5),
            // Sóng PPG ở đây là đường minh họa, không phải tín hiệu đo thật
            sampleSnippet = beat200.toList(),
            isSimulated = simulated,
            isQuickHeartRate = true,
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
        clearSessionBeatState()
        signalProcessor.reset()
        signalProcessor.startSessionWaveformRecording()
        synchronized(lastSessionAbnormalBeats) { lastSessionAbnormalBeats.clear() }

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
                            statusMessage = "Đang phân tích kết quả..."
                        )
                    }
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
        clearSessionBeatState()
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
        // P1-1: dừng cảm biến TRƯỚC khi tổng hợp để RR/HRV/SQI/waveform không đổi trong lúc tính
        stopSamsungEcgTracker()
        signalProcessor.stopSessionWaveformRecording()
        beatInferenceJob?.cancel()
        beatInferenceJob = null
        while (beatInferenceChannel.tryReceive().isSuccess) {
            // Dọn hàng đợi, các nhịp còn thiếu sẽ được lấy theo sessionBeats
        }

        val (allBeats, alreadyAnalyzed) = synchronized(sessionBeats) {
            sessionBeats.toList() to sessionAnalyzedBeats.toList()
        }
        val analyzedList = ArrayList<AnalyzedBeatEntry>(allBeats.size)
        analyzedList.addAll(alreadyAnalyzed)
        if (analyzedList.size < allBeats.size) {
            for (i in analyzedList.size until allBeats.size) {
                val entry = allBeats[i]
                analyzedList.add(AnalyzedBeatEntry(entry, classifier.classifySingleBeat(entry.beat200)))
            }
        }

        var totalBeats = analyzedList.size
        synchronized(lastSessionAbnormalBeats) { lastSessionAbnormalBeats.clear() }

        val classCounts = IntArray(5)
        val probSums = FloatArray(5)
        var totalLatency = 0L
        var confSum = 0f
        var invalidBeats = 0

        if (totalBeats > 0) {
            for (analyzed in analyzedList) {
                val entry = analyzed.entry
                val res = analyzed.result
                if (!res.isValid) {
                    invalidBeats++
                    continue
                }
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs

                if (cid != 0) {
                    val beatObj = JSONObject().apply {
                        put("peakIndex", entry.peakSampleIndex / 3)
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
                    synchronized(lastSessionAbnormalBeats) { lastSessionAbnormalBeats.add(beatObj) }
                }
            }
        } else if (_heartRateData.value.isSimulated) {
            repeat(35) { idx ->
                val isPvc = (idx % 14 == 0)
                val beat = generateAlignedBeatWindow(forcePvc = isPvc)
                val res = classifier.classifySingleBeat(beat)
                if (!res.isValid) {
                    invalidBeats++
                    return@repeat
                }
                val cid = res.classId.coerceIn(0, 4)
                classCounts[cid]++
                for (i in 0 until 5) {
                    probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
                }
                confSum += res.confidence
                totalLatency += res.latencyMs

                if (cid != 0) {
                    val beatObj = JSONObject().apply {
                        put("peakIndex", idx * 103)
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
                    synchronized(lastSessionAbnormalBeats) { lastSessionAbnormalBeats.add(beatObj) }
                }
            }
            totalBeats = 35
        } else {
            totalBeats = 0
        }

        val evaluatedCount = totalBeats
        val rawAvgBpm = signalProcessor.getSessionAverageBpm()
        val avgBpm = if (_heartRateData.value.isSimulated && rawAvgBpm <= 0) 72 else rawAvgBpm

        val rrFeatures = signalProcessor.getRrFeatures()
        val afibRes = afibClassifier.classify(rrFeatures)
        val noiseRatio = signalProcessor.getNoiseRatioInSession()
        val sqiScore = signalProcessor.getSignalQualityScore()

        val finalResult = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = evaluatedCount,
                classCounts = classCounts,
                probSums = probSums,
                confidenceSum = confSum,
                totalLatencyMs = totalLatency,
                avgBpm = avgBpm,
                noiseRatio = noiseRatio,
                sqiScore = sqiScore,
                afibResult = afibRes,
                invalidBeatCount = invalidBeats
            )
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

    private fun sendSessionCompletedToPhone(
        finalResult: EcgClassificationResult,
        totalBeats: Int,
        classCounts: IntArray,
        sampleSnippet: List<Float>,
        isSimulated: Boolean = false,
        afibResult: AfibResult? = null,
        overrideDurationSeconds: Int = 30,
        overrideAvgBpm: Int? = null,
        isQuickHeartRate: Boolean = false
    ) {
        // P2-5: chụp bản sao bất biến NGAY TẠI ĐÂY. Coroutine IO bên dưới chạy sau, lúc đó người dùng
        // có thể đã bấm đo lại và startFreshMeasurementSession() đã xóa/ghi đè các biến dùng chung.
        val abnormalBeatsSnapshot: List<JSONObject> =
            if (isQuickHeartRate) emptyList() else synchronized(lastSessionAbnormalBeats) { lastSessionAbnormalBeats.toList() }
        val fullWaveSnapshot: List<Float> =
            if (isQuickHeartRate) emptyList() else signalProcessor.getSessionWaveformDownsampled(step = 3).toList()
        val hrvSnapshot = signalProcessor.getHrvResult()
        val sqiSnapshot = signalProcessor.getSignalQualityScore()
        val sessionAvgBpmSnapshot = signalProcessor.getSessionAverageBpm()
        val classCountsSnapshot = classCounts.copyOf()
        val sampleSnippetSnapshot = sampleSnippet.toList()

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
                val finalAvgBpm = overrideAvgBpm ?: sessionAvgBpmSnapshot.let {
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
                    put("N", classCountsSnapshot.getOrElse(0) { 0 })
                    put("S", classCountsSnapshot.getOrElse(1) { 0 })
                    put("V", classCountsSnapshot.getOrElse(2) { 0 })
                    put("F", classCountsSnapshot.getOrElse(3) { 0 })
                    put("Q", classCountsSnapshot.getOrElse(4) { 0 })
                }
                put("classDistribution", distObj)

                val snippetArray = JSONArray()
                for (p in sampleSnippetSnapshot) {
                    snippetArray.put((kotlin.math.round(p * 1000f) / 1000f).toDouble())
                }
                put("sampleSnippet", snippetArray)
                put("sampleSnippetIsIllustration", isQuickHeartRate)

                val fullWave = fullWaveSnapshot
                val fullWaveArray = JSONArray()
                if (fullWave.isNotEmpty()) {
                    for (p in fullWave) {
                        fullWaveArray.put((kotlin.math.round(p * 100f) / 100f).toDouble())
                    }
                } else if (isSimulated && !isQuickHeartRate) {
                    repeat(3600) { idx ->
                        val phase = (idx % 120) / 120.0
                        val v = 0.5 + 0.3 * kotlin.math.sin(phase * 2 * Math.PI)
                        fullWaveArray.put((kotlin.math.round(v * 100.0) / 100.0))
                    }
                }
                put("waveformSampleRateHz", 120)
                put("fullWaveform", fullWaveArray)
                put("abnormalBeats", JSONArray(abnormalBeatsSnapshot))

                val hrv = hrvSnapshot
                put("rmssdMs", hrv.rmssdMs)
                put("sdnnMs", hrv.sdnnMs)
                put("stressLevel", hrv.stressLevel)
                put("stressScore", hrv.stressScore)
                put("hrvValid", hrv.isValid)
                put("isAfib", afibResult?.isAfib ?: false)
                put("afibProbability", afibResult?.probability?.let { (kotlin.math.round(it * 1000f) / 1000f).toDouble() } ?: 0.0)
                put("afibValid", afibResult?.isValid ?: false)
                put("sqiScore", sqiSnapshot)
                put("symptoms", JSONArray())
            }

            val jsonString = json.toString()
            lastCompletedSessionJson = jsonString

            transportBridge.savePendingOfflineSession(jsonString)

            // Chờ 800ms để giao diện trên đồng hồ hiển thị trọn vẹn kết quả chi tiết của model đã train trước khi đẩy sang Mobile
            delay(800)

            transportBridge.pushSessionJsonViaDataLayer(jsonString)
        }
    }

    /**
     * Đồng bộ hóa toàn bộ sensor, coroutine và trạng thái UI sau khi chuyển hoặc cài đặt model mới.
     */
    private fun activateLoadedModelLocked(
        modelId: String,
        modelName: String,
        fileName: String,
        clearPrefs: Boolean
    ) {
        val isQuick = (modelId == "quick_heart_rate")
        sessionJob?.cancel()
        sessionJob = null
        simulationJob?.cancel()
        simulationJob = null
        lastKnownLeadOff = 5
        lastLeadContactTimeMs = 0L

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
        if (clearPrefs) {
            prefs.edit().clear().apply()
        } else {
            prefs.edit()
                .putString("active_model_id", modelId)
                .putString("active_model_name", modelName)
                .putString("active_model_file", fileName)
                .putLong("active_model_installed_at", System.currentTimeMillis())
                .apply()
        }

        vibrateShort()

        val canListen = !isCharging && !_heartRateData.value.isOffBody
        _heartRateData.update {
            it.copy(
                activeModelId = modelId,
                activeModelName = modelName,
                sessionTargetSeconds = if (isQuick) 5 else 30,
                sessionElapsedSeconds = 0,
                isSessionActive = false,
                isSessionCompleted = false,
                isMeasuring = canListen,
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

        broadcastMeasurementState()
    }
}
