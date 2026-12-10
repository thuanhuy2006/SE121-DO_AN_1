package com.example.doan1.sensor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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
import com.example.doan1.ml.BeatContextClassifier
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.ml.OtaModelManager
import com.example.doan1.ml.TfliteEcgClassifier
import com.example.doan1.ml.AfibRhythmClassifier
import com.example.doan1.ml.AfibResult
import com.example.doan1.presentation.MainActivity
import com.example.doan1.sync.SessionReport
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
import org.json.JSONObject
import java.io.File

data class HeartRateData(
    val bpm: Int = 0,
    val accuracy: Int = 0,
    val isMeasuring: Boolean = false,
    val isSensorAvailable: Boolean = true,
    val isOffBody: Boolean = false,
    val isEcgLeadContact: Boolean = false,
    val isSamsungBioActiveActive: Boolean = false,
    val statusMessage: String = "Sẵn sàng đo ECG",
    val totalBeatsAnalyzed: Int = 0,
    val sessionElapsedSeconds: Int = 0,
    val sessionTargetSeconds: Int = 30,
    val isSessionActive: Boolean = false,
    /** Vừa chạm, đang chờ tín hiệu yên: phiên đã mở nhưng chưa đếm 30 giây và chưa ghi nhịp nào */
    val isSettling: Boolean = false,
    val isSessionCompleted: Boolean = false,
    val isPoorFitOrFlatline: Boolean = false,
    val isDevModeRequired: Boolean = false,
    val hrvResult: HrvResult? = null,
    val afibResult: AfibResult? = null,
    val activeModelId: String = "ecg_1d_cnn",
    val activeModelName: String = "ECG 1D-CNN (Sàng lọc nhịp AAMI)",
    val classCounts: List<Int> = listOf(0, 0, 0, 0, 0),
    val sampleBeat: List<Float> = emptyList(),
    val sqiScore: Int = 0,
    val syncStatusMessage: String = "",
    /** Lời nhắc khi 2 giây sóng gần nhất bị nhiễu (MeasurementSessionRules.signalHint); rỗng khi sóng ổn */
    val signalHint: String = "",
    /** Mức nhiễu gần nhất so với ngưỡng (SignalCheck.level): dưới 1 là sóng đủ rõ */
    val signalNoiseLevel: Float = 0f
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
    private val beatContextClassifier = BeatContextClassifier.fromAssets(context)

    // Bộ xử lý tín hiệu ECG thời gian thực (Resampler 500->360 Hz + Notch 50 Hz + Butterworth 0.5-45 Hz)
    private val signalProcessor = EcgSignalProcessor()
    /** Bản debug giữ sóng thô từng phiên để hiệu chỉnh ngưỡng nhiễu; bản phát hành không giữ */
    private val rawRecorder: RawSessionRecorder? =
        if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) RawSessionRecorder() else null
    /** Số giây đã chờ sóng yên của phiên hiện tại, gửi kèm báo cáo */
    @Volatile
    private var sessionSettlingSeconds = 0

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
    // Đường đẳng điện hiển thị khi chưa có tín hiệu đo
    private val flatWaveform: List<Float> = List(maxPoints) { 0.5f }
    private val _waveformPoints = MutableStateFlow(flatWaveform)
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

    private var inferenceJob: Job? = null
    private var beatInferenceJob: Job? = null
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private var sessionJob: Job? = null
    private val sessionBeats = mutableListOf<SessionBeat>()
    private val sessionAnalyzedBeats = mutableListOf<AnalyzedBeat>()
    private val beatInferenceChannel = Channel<SessionBeat>(Channel.BUFFERED)
    private val beatAnalyzer = SessionBeatAnalyzer(classifier::classifySingleBeat, beatContextClassifier::classify)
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

    /** Vừa báo sóng phẳng khi ngón tay còn trên phím: chờ nhấc tay ra rồi mới tự đo lại, để kịp đọc hướng dẫn */
    @Volatile
    private var mustLiftFingerFirst = false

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
                        signalProcessor.processSample(ecgMv)
                        if (_heartRateData.value.isSessionActive) rawRecorder?.add(ecgMv)
                    }
                } else if (_heartRateData.value.isSessionActive) {
                    signalProcessor.processLeadOffSample()
                    rawRecorder?.addLeadOff()
                }
            }

            val wasLeadContact = _heartRateData.value.isEcgLeadContact
            val wasCompleted = _heartRateData.value.isSessionCompleted

            if (contactDetected) {
                lastLeadContactTimeMs = currentTime
                lastEventTimeMs = currentTime

                val hr = _heartRateData.value
                if (MeasurementSessionRules.shouldAutoStart(hr, sessionJob?.isActive == true, mustLiftFingerFirst)) {
                    startFreshMeasurementSession()
                } else if (hr.isSessionActive && !wasLeadContact && !wasCompleted) {
                    _heartRateData.update {
                        it.copy(
                            isMeasuring = true,
                            isOffBody = false,
                            isEcgLeadContact = true,
                            isSamsungBioActiveActive = true,
                            statusMessage = MeasurementSessionRules.progressMessage(it)
                        )
                    }
                    broadcastMeasurementState()
                } else if (hr.isSessionActive && !wasCompleted) {
                    // Nhịp tim ước tính lúc tín hiệu chưa yên chưa đáng tin nên chưa hiện
                    val estBpm = if (hr.isSettling) 0 else signalProcessor.getEstimatedBpm()
                    val isMotionNoise = signalProcessor.isMotionArtifactPresent()
                    val currentStatus = if (isMotionNoise) {
                        "Giữ yên ngón tay • Thả lỏng cánh tay"
                    } else {
                        MeasurementSessionRules.progressMessage(hr)
                    }
                    if (hr.bpm != estBpm || !hr.isMeasuring || hr.isOffBody ||
                        !hr.isEcgLeadContact || !hr.isSamsungBioActiveActive || hr.statusMessage != currentStatus
                    ) {
                        // update thay vì gán từ bản chụp cũ: bộ đếm giây chạy ở luồng khác, gán đè sẽ kéo phiên về lúc chờ ổn định
                        _heartRateData.update {
                            if (!it.isSessionActive) it else it.copy(
                                bpm = estBpm,
                                isMeasuring = true,
                                isOffBody = false,
                                isEcgLeadContact = true,
                                isSamsungBioActiveActive = true,
                                statusMessage = currentStatus
                            )
                        }
                    }
                }

                if (currentTime - lastUiWaveformEmitTimeMs >= 30L) {
                    lastUiWaveformEmitTimeMs = currentTime
                    _waveformPoints.value = signalProcessor.getDisplayPoints()
                }
            } else {
                mustLiftFingerFirst = false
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
        signalProcessor.onBeatSegmentedWithIndex = { beat200, peakIdx ->
            val hr = _heartRateData.value
            if (hr.isSessionActive && !hr.isSettling && !hr.isSessionCompleted) {
                val beat = SessionBeat(beat200.clone(), peakIdx)
                val newCount = synchronized(sessionBeats) {
                    sessionBeats.add(beat)
                    sessionBeats.size
                }
                beatInferenceChannel.trySend(beat)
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
        when (MeasurementSessionRules.resumeAction(_heartRateData.value, isCharging)) {
            ResumeAction.START_LISTENING -> startListening()
            ResumeAction.CONTINUE_SESSION -> {
                // App chỉ bị che thoáng qua: bật lại các tác vụ nền, không đặt lại phiên đang đo
                if (_heartRateData.value.activeModelId != "quick_heart_rate") {
                    startWatchdog()
                    startInferenceLoop()
                }
            }
            ResumeAction.NONE -> Unit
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
        // Hủy bộ đếm trước khi ngắt cảm biến, nếu không phiên thiếu dữ liệu vẫn chạy tới "30 giây" rồi ra kết quả
        sessionJob?.cancel()
        sessionJob = null
        disconnectSamsungHealthService()
        unregisterQuickHeartRateSensor()
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {}
        pauseBackgroundJobs()
        // Không gửi heartbeat / flush định kỳ và dừng socket bridge khi app ở nền (tránh Freecess đóng băng socket)
        heartbeatJob?.cancel()
        heartbeatJob = null
        if (!_heartRateData.value.isSessionCompleted) {
            signalProcessor.reset()
            clearSessionBeatState()
            _waveformPoints.value = flatWaveform
        }
        _heartRateData.update { MeasurementSessionRules.movedToBackground(it) }
        transportBridge.stopBridgeServers()
    }

    fun dismissSessionResult() {
        signalProcessor.reset()
        clearSessionBeatState()
        _waveformPoints.value = flatWaveform
        val isQuick = _heartRateData.value.activeModelId == "quick_heart_rate"
        _heartRateData.value = _heartRateData.value.copy(
            isSessionCompleted = false,
            isPoorFitOrFlatline = false,
            isSessionActive = false,
            isMeasuring = false,
            sessionTargetSeconds = if (isQuick) 5 else MeasurementSessionRules.MIN_RECORDING_SECONDS,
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
            startListening()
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
        mustLiftFingerFirst = false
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
            startListening()
        }
        broadcastMeasurementState()
    }

    fun release() {
        try {
            context.unregisterReceiver(powerReceiver)
        } catch (_: Exception) {}
        stopListening()
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {}
        heartbeatJob?.cancel()
        transportBridge.release()
        disconnectSamsungHealthService()
        classifier.close()
        afibClassifier.close()
        scope.cancel()
        otaExecutor.shutdown()
    }

    fun startListening() {
        if (isDeviceCharging()) {
            enterChargingMode()
            return
        }

        transportBridge.startBridgeServers()
        transportBridge.refreshConnectedNodes()

        val isQuick = _heartRateData.value.activeModelId == "quick_heart_rate" || classifier.activeModelId == "quick_heart_rate"
        _heartRateData.value = _heartRateData.value.copy(
            isMeasuring = true,
            isOffBody = false,
            isEcgLeadContact = isQuick,
            sessionTargetSeconds = if (isQuick) 5 else MeasurementSessionRules.MIN_RECORDING_SECONDS,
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
        // Giữ cảm biến off-body: trạng thái đeo tay vẫn phải đúng cho lần đo kế tiếp
        stopSamsungEcgTracker()
        unregisterQuickHeartRateSensor()

        inferenceJob?.cancel()
        inferenceJob = null

        beatInferenceJob?.cancel()
        beatInferenceJob = null

        watchdogJob?.cancel()
        watchdogJob = null

        val wasCompleted = _heartRateData.value.isSessionCompleted
        if (!wasCompleted) {
            resetSessionTimer()
            _heartRateData.update { MeasurementSessionRules.stopped(it, "Đã dừng đo") }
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
                startListening()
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
            put("status", hr.signalHint.ifEmpty { hr.statusMessage })
            put("isMeasuring", hr.isMeasuring)
            put("isOffBody", hr.isOffBody)
            put("bpm", hr.bpm)
            put("isBioActive", hr.isSamsungBioActiveActive)
            put("isEcgLeadContact", hr.isEcgLeadContact)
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
                if (_heartRateData.value.isMeasuring && isBioActive) {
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

    private fun startInferenceLoop() {
        beatInferenceJob?.cancel()
        beatInferenceJob = scope.launch(Dispatchers.Default) {
            for (beat in beatInferenceChannel) {
                if (!isActive) break
                val hr = _heartRateData.value
                if (hr.activeModelId == "quick_heart_rate" || !hr.isSessionActive) continue
                // Chỉ tính trước để cuối phiên ra kết quả nhanh. Không báo bất thường ngay tại đây: một nhịp riêng lẻ
                // chưa có nhịp nền để so sánh nên hay báo nhầm, rồi kết quả cuối phiên lại nói khác.
                val res = classifier.classifySingleBeat(beat.samples)
                synchronized(sessionBeats) {
                    sessionAnalyzedBeats.add(AnalyzedBeat(beat, res))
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
                        val statusText = if (hrData.isSettling) {
                            MeasurementSessionRules.SETTLING_MESSAGE
                        } else {
                            "Đang thu thập: ${hrData.sessionElapsedSeconds}/${hrData.sessionTargetSeconds}s ($currentBeatCount nhịp)"
                        }
                        _classificationResult.value = EcgClassificationResult(
                            classId = 0,
                            aamiClass = "N",
                            label = statusText,
                            confidence = 0f,
                            latencyMs = lastAnalyzed?.result?.latencyMs ?: 0L,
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

    private fun startQuickHeartRateMeasurement() {
        if (_heartRateData.value.isOffBody) {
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
        inferenceJob?.cancel()
        inferenceJob = null
        beatInferenceJob?.cancel()
        beatInferenceJob = null
        signalProcessor.reset()
        synchronized(quickHrSamples) {
            quickHrSamples.clear()
        }
        lastPpgBpm = 0
        _waveformPoints.value = flatWaveform

        val hrRegistered = heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        } ?: false
        Log.i(TAG, "Quick HR sensor registered=$hrRegistered (sensor=${heartRateSensor?.name})")

        val targetSeconds = 5

        _heartRateData.update {
            it.copy(
                isMeasuring = true,
                isOffBody = false,
                isEcgLeadContact = true,
                isSamsungBioActiveActive = false,
                isPoorFitOrFlatline = false,
                sessionElapsedSeconds = 0,
                sessionTargetSeconds = targetSeconds,
                isSessionActive = true,
                isSettling = false,
                isSessionCompleted = false,
                totalBeatsAnalyzed = 0,
                bpm = 0,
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
            var warmupTicks = 0
            var measureTicks = 0
            val maxWarmupTicks = 120
            while (isActive && elapsed < targetSeconds) {
                delay(100)

                if (_heartRateData.value.isOffBody) {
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

                if (lastPpgBpm <= 30 && elapsed == 0 && warmupTicks < maxWarmupTicks) {
                    warmupTicks++
                    if (warmupTicks % 10 == 0) {
                        _heartRateData.update {
                            it.copy(statusMessage = "Đang bắt tín hiệu nhịp tim...")
                        }
                        broadcastMeasurementState()
                    }
                    continue
                }

                measureTicks++
                if (measureTicks % 10 == 0) {
                    elapsed++
                    val liveBpm = if (lastPpgBpm > 30) lastPpgBpm else 0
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
                onQuickHeartRateFinished()
            }
        }
    }

    private fun onQuickHeartRateFinished() {
        unregisterQuickHeartRateSensor()
        val samplesCopy = synchronized(quickHrSamples) { quickHrSamples.toList() }
        val medianBpm = if (samplesCopy.isNotEmpty()) {
            val sorted = samplesCopy.sorted()
            sorted[sorted.size / 2]
        } else {
            lastPpgBpm
        }
        Log.i(TAG, "Quick HR finished: samples=${samplesCopy.size}, medianBpm=$medianBpm, lastPpgBpm=$lastPpgBpm")

        if (medianBpm <= 30) {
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

        val finalBpm = medianBpm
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
                sampleBeat = emptyList(),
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
            // Cảm biến TYPE_HEART_RATE chỉ trả về BPM, không có dạng sóng để gửi
            beats = emptyList(),
            // SQI chỉ có nghĩa với tín hiệu ECG; đo nhanh PPG không tính được nên gửi 0
            sqiScore = 0,
            isQuickHeartRate = true,
            overrideDurationSeconds = 5,
            overrideAvgBpm = finalBpm
        )
    }

    fun startFreshMeasurementSession() {
        if (classifier.activeModelId == "quick_heart_rate") {
            startQuickHeartRateMeasurement()
            return
        }
        if (_heartRateData.value.isOffBody) {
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
        rawRecorder?.start()
        sessionSettlingSeconds = 0

        mustLiftFingerFirst = false
        _heartRateData.update { MeasurementSessionRules.started(it, isSamsungServiceConnected) }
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
        if (ecgTracker == null) {
            connectSamsungHealthService()
        }
        startWatchdog()
        startInferenceLoop()

        sessionJob = scope.launch {
            var settlingSeconds = 0
            while (isActive) {
                delay(1000)
                val current = _heartRateData.value
                if (!current.isMeasuring || current.isOffBody) {
                    resetSessionTimer()
                    break
                }
                if (!current.isEcgLeadContact) {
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
                    // Vừa nhấc ngón tay: điện cực phải lắng lại từ đầu
                    settlingSeconds = 0
                    continue
                }

                if (signalProcessor.isFlatlineDetected()) {
                    mustLiftFingerFirst = true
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

                if (current.isSettling) {
                    settlingSeconds++
                    // Chờ cả trôi nền lẫn run tay qua đi, và nhắc cách sửa ngay lúc này thay vì chỉ báo ở cuối phiên
                    val check = signalProcessor.settlingSignalCheck()
                    if (MeasurementSessionRules.canStartRecording(settlingSeconds, check?.problem)) {
                        signalProcessor.startSessionWaveformRecording()
                        rawRecorder?.markRecordingStart()
                        sessionSettlingSeconds = settlingSeconds
                        _heartRateData.update { MeasurementSessionRules.recordingStarted(MeasurementSessionRules.settlingChecked(it, check)) }
                    } else {
                        _heartRateData.update { MeasurementSessionRules.settlingChecked(it, check) }
                    }
                    broadcastMeasurementState()
                    continue
                }

                val nextElapsed = current.sessionElapsedSeconds + 1
                val peaks = synchronized(sessionBeats) { sessionBeats.map { it.peakSampleIndex } }
                val noise = signalProcessor.sessionNoiseMap(peaks)
                if (MeasurementSessionRules.shouldFinishRecording(nextElapsed, noise.cleanSeconds)) {
                    _heartRateData.update {
                        it.copy(
                            sessionElapsedSeconds = nextElapsed,
                            isSessionActive = false,
                            signalHint = "",
                            statusMessage = "Đang phân tích kết quả..."
                        )
                    }
                    onSessionFinished(recordedSeconds = nextElapsed)
                    break
                } else {
                    val hint = MeasurementSessionRules.signalHint(noise.recentProblem(seconds = 2))
                    _heartRateData.update {
                        val counted = it.copy(
                            sessionElapsedSeconds = nextElapsed, isSessionActive = true, signalHint = hint,
                            signalNoiseLevel = noise.recentLevel()
                        )
                        val next = if (nextElapsed >= counted.sessionTargetSeconds) MeasurementSessionRules.extended(counted) else counted
                        next.copy(statusMessage = MeasurementSessionRules.progressMessage(next))
                    }
                    broadcastMeasurementState()
                }
            }
        }
    }

    private fun resetSessionTimer() {
        sessionJob?.cancel()
        sessionJob = null
        clearSessionBeatState()
        signalProcessor.reset()
        val current = _heartRateData.value
        val isQuick = current.activeModelId == "quick_heart_rate"
        _heartRateData.value = current.copy(
            sessionTargetSeconds = if (isQuick) 5 else MeasurementSessionRules.MIN_RECORDING_SECONDS,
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
        _waveformPoints.value = flatWaveform
        broadcastMeasurementState()
    }

    fun restartSession() {
        startFreshMeasurementSession()
    }

    private fun onSessionFinished(recordedSeconds: Int) {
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
        // Bỏ đoạn trôi nền TRƯỚC khi phân loại: nhịp méo trong đó vừa bị nhận nhầm là nhịp thất, vừa làm lệch nhịp nền để so
        val noise = signalProcessor.excludeNoisyStretches(allBeats.map { it.peakSampleIndex })
        val cleanBeats = allBeats.filterNot { noise.isNoisyAt(it.peakSampleIndex) }
        Log.i(TAG, "Sóng sạch ${noise.cleanSeconds}/${noise.totalSeconds} giây (run cơ ${noise.tremorSeconds} giây), giữ ${cleanBeats.size}/${allBeats.size} nhịp")
        val analysis = beatAnalyzer.analyze(cleanBeats, alreadyAnalyzed)
        if (analysis.isInverted) Log.i(TAG, "Phiên đo ngược cực (có thể đeo tay phải): đã lật cả phiên trước khi phân loại")
        val analyzedList = analysis.beats

        val classCounts = IntArray(5)
        val probSums = FloatArray(5)
        var totalLatency = 0L
        var confSum = 0f
        var invalidBeats = 0

        for (analyzed in analyzedList) {
            val res = analyzed.result
            if (!res.isValid) {
                invalidBeats++
                continue
            }
            classCounts[res.classId.coerceIn(0, 4)]++
            for (i in 0 until 5) {
                probSums[i] += if (i < res.probabilities.size) res.probabilities[i] else 0f
            }
            confSum += res.confidence
            totalLatency += res.latencyMs
        }

        val evaluatedCount = analyzedList.size
        val avgBpm = signalProcessor.getSessionAverageBpm()

        val afibRes = afibClassifier.classify(
            AfibFeatureExtractor.extractFeaturesWithoutEctopy(
                intervals = signalProcessor.getSessionRr(),
                classByPeak = analyzedList.filter { it.result.isValid }.associate { it.beat.peakSampleIndex to it.result.classId }
            )
        )
        val noiseRatio = signalProcessor.getNoiseRatioInSession()
        val sqiScore = noise.limitQualityScore(signalProcessor.getSignalQualityScore())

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
                invalidBeatCount = invalidBeats,
                cleanSeconds = noise.cleanSeconds,
                recordedSeconds = noise.totalSeconds,
                tremorSeconds = noise.tremorSeconds
            )
        )

        val sampleSnippet = cleanBeats.firstOrNull()?.samples?.toList() ?: emptyList()
        val hrv = signalProcessor.getHrvResult()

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
                sqiScore = sqiScore,
                syncStatusMessage = "Đã hiển thị kết quả model 1D-CNN • Đang đồng bộ sang Mobile..."
            )
        }

        stopSamsungEcgTracker()
        inferenceJob?.cancel()
        inferenceJob = null
        sessionJob?.cancel()
        sessionJob = null

        vibrateDouble()

        // 2. SAU KHI ĐỒNG HỒ ĐÃ HIỂN THỊ KẾT QUẢ CHI TIẾT -> TRUYỀN BÁO CÁO SANG MOBILE
        sendSessionCompletedToPhone(
            finalResult = finalResult,
            totalBeats = evaluatedCount,
            classCounts = classCounts,
            beats = analyzedList,
            sqiScore = sqiScore,
            afibResult = afibRes,
            overrideDurationSeconds = recordedSeconds,
            noise = noise,
            rawSession = rawRecorder?.snapshot()
        )
    }

    private fun sendSessionCompletedToPhone(
        finalResult: EcgClassificationResult,
        totalBeats: Int,
        classCounts: IntArray,
        beats: List<AnalyzedBeat>,
        sqiScore: Int,
        afibResult: AfibResult? = null,
        overrideDurationSeconds: Int = 30,
        overrideAvgBpm: Int? = null,
        isQuickHeartRate: Boolean = false,
        noise: NoiseMap? = null,
        rawSession: RawSessionSnapshot? = null
    ) {
        // P2-5: chụp mọi số liệu NGAY TẠI ĐÂY. Coroutine IO bên dưới chạy sau, lúc đó người dùng
        // có thể đã bấm đo lại và bộ xử lý tín hiệu đã được đặt lại.
        val timestamp = System.currentTimeMillis()
        val report = SessionReport(
            timestamp = timestamp,
            durationSeconds = overrideDurationSeconds,
            avgBpm = overrideAvgBpm ?: signalProcessor.getSessionAverageBpm(),
            totalBeats = totalBeats,
            result = finalResult,
            modelId = classifier.activeModelId,
            modelName = classifier.activeModelName,
            classCounts = classCounts.copyOf(),
            beats = beats,
            waveformMv = if (isQuickHeartRate) emptyList()
                else signalProcessor.getSessionWaveformDownsampled(step = SessionReport.WAVEFORM_STEP).toList(),
            hrv = signalProcessor.getHrvResult(),
            afib = afibResult,
            sqiScore = sqiScore,
            noise = noise,
            settlingSeconds = sessionSettlingSeconds
        )

        scope.launch(Dispatchers.IO) {
            if (rawSession != null) {
                val saved = RawSessionRecorder.save(File(context.filesDir, RawSessionRecorder.DIRECTORY_NAME), timestamp, rawSession)
                Log.i(TAG, "Sóng thô ${rawSession.samples.size} mẫu của session_$timestamp: ${if (saved) "đã lưu" else "không lưu được"}")
            }
            val jsonString = report.toJson().toString()
            lastCompletedSessionJson = jsonString

            if (!transportBridge.savePendingOfflineSession(jsonString)) {
                _heartRateData.update {
                    it.copy(syncStatusMessage = "⚠️ Chưa lưu được phiên này: hãy mở app điện thoại để đồng bộ ngay")
                }
            }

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
            connectSamsungHealthService()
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
                sessionTargetSeconds = if (isQuick) 5 else MeasurementSessionRules.MIN_RECORDING_SECONDS,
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
