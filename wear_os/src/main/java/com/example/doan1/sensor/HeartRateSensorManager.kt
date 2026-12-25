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
    /** Đã bấm "Đo ECG": cảm biến ECG đang bật, chờ ngón tay chạm phím trên để bắt đầu phiên */
    val isArmed: Boolean = false,
    /** Đang trên đế sạc: cảm biến tắt, nút "Đo ECG" không có tác dụng */
    val isCharging: Boolean = false,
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
    /** Phiên vừa đo không ghi được vào bộ nhớ đồng hồ: phải báo, vì tắt app lúc này là mất phiên */
    val isSaveFailed: Boolean = false,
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
    /** Lúc phiên cảm biến ECG hiện tại được bật; 0 khi đang tắt */
    private var ecgTrackerStartedAtMs = 0L
    // Thống kê từng giây cho logcat (adb logcat -s EcgSensor) để chẩn đoán sóng phẳng
    private var diagSamples = 0
    private var diagLeadOffSamples = 0
    private var diagMinMv = Float.MAX_VALUE
    private var diagMaxMv = -Float.MAX_VALUE
    private var diagLastLogMs = 0L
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
            mayChangeModel = { MeasurementSessionRules.mayChangeModel(_heartRateData.value) },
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

    /** Số mẫu ECG liên tiếp đang báo tiếp xúc, để không nhầm một gói nhiễu lúc cảm biến vừa bật với ngón tay chạm phím */
    @Volatile
    private var contactSampleRun: Int = 0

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
            _heartRateData.update {
                it.copy(
                    isSamsungBioActiveActive = false,
                    statusMessage = errorMsg
                )
            }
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
                    contactSampleRun++
                    val ecgMv: Float? = point.getValue(ValueKey.EcgSet.ECG_MV)
                    if (ecgMv != null && !ecgMv.isNaN() && !ecgMv.isInfinite()) {
                        diagSamples++
                        if (ecgMv < diagMinMv) diagMinMv = ecgMv
                        if (ecgMv > diagMaxMv) diagMaxMv = ecgMv
                        signalProcessor.processSample(ecgMv)
                        if (_heartRateData.value.isSessionActive) rawRecorder?.add(ecgMv)
                    }
                } else {
                    contactSampleRun = 0
                    diagLeadOffSamples++
                    if (_heartRateData.value.isSessionActive) {
                        signalProcessor.processLeadOffSample()
                        rawRecorder?.addLeadOff()
                    }
                }
            }
            if (currentTime - diagLastLogMs >= 1000L) {
                val s = _heartRateData.value
                Log.d(
                    TAG,
                    "ECG 1s: tiếp xúc=$diagSamples hở=$diagLeadOffSamples mV=[" +
                        (if (diagSamples > 0) "%.3f..%.3f".format(diagMinMv, diagMaxMv) else "-") +
                        "] trackerTuổi=${if (ecgTrackerStartedAtMs > 0) currentTime - ecgTrackerStartedAtMs else -1}ms " +
                        "phiên=${s.isSessionActive} đo=${s.isMeasuring} offBody=${s.isOffBody} phẳng=${signalProcessor.isFlatlineDetected()}"
                )
                diagLastLogMs = currentTime
                diagSamples = 0
                diagLeadOffSamples = 0
                diagMinMv = Float.MAX_VALUE
                diagMaxMv = -Float.MAX_VALUE
            }

            val wasLeadContact = _heartRateData.value.isEcgLeadContact
            val wasCompleted = _heartRateData.value.isSessionCompleted

            if (contactDetected) {
                lastLeadContactTimeMs = currentTime
                lastEventTimeMs = currentTime

                if (_heartRateData.value.isOffBody) {
                    // Điện cực sau lưng đồng hồ phải chạm da thì SDK mới báo LEAD_OFF = 0, nên đồng hồ chắc chắn đang đeo trên tay.
                    // Không xóa thì cờ off-body báo nhầm làm đồ thị vẽ phẳng và không bắt đầu được phiên mới.
                    _heartRateData.update { it.copy(isOffBody = false) }
                }
                val hr = _heartRateData.value
                if (MeasurementSessionRules.shouldAutoStart(hr, sessionJob?.isActive == true, mustLiftFingerFirst, contactSampleRun)) {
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
                    val currentStatus = MeasurementSessionRules.progressMessage(hr)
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
                        _heartRateData.update { it.copy(isEcgLeadContact = false) }
                        broadcastMeasurementState()
                    }
                } else {
                    if (_heartRateData.value.isEcgLeadContact) {
                        _heartRateData.update {
                            it.copy(
                                isEcgLeadContact = false,
                                statusMessage = MeasurementSessionRules.LEAD_OFF_HOLD_MESSAGE
                            )
                        }
                        broadcastMeasurementState()
                    }
                    // Hở dưới LEAD_OFF_GRACE_MS: đồ thị dừng, đoạn hở tính là nhiễu và được đo bù; quá thì dừng phiên và báo
                    if (timeSinceContact >= MeasurementSessionRules.LEAD_OFF_GRACE_MS &&
                        (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0) &&
                        // Đang đo thêm: vòng lặp phiên sẽ kết thúc và phân tích phần đã đo, không hủy ở đây
                        !MeasurementSessionRules.finishesOnLiftOff(_heartRateData.value)
                    ) {
                        abortSession(MeasurementSessionRules.liftOffMessage(wearCheck.seemsNotWorn))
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
            _heartRateData.update {
                it.copy(
                    isSamsungBioActiveActive = false,
                    isDevModeRequired = isPolicyError,
                    statusMessage = errorMsg
                )
            }
        }
    }

    private val chargerState = ChargerState(readSystem = ::readPluggedFromSystem, nowMs = android.os.SystemClock::elapsedRealtime)

    var isCharging: Boolean = false
        private set(value) {
            field = value
            _heartRateData.update { if (it.isCharging == value) it else it.copy(isCharging = value) }
        }

    private val powerReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: android.content.Intent?) {
            when (intent?.action) {
                android.content.Intent.ACTION_POWER_CONNECTED -> {
                    Log.i(TAG, "Đồng hồ cắm sạc pin -> Tạm dừng cảm biến ECG nhưng giữ kênh đồng bộ Data Layer")
                    chargerState.onPowerEvent(plugged = true)
                    enterChargingMode()
                }
                android.content.Intent.ACTION_POWER_DISCONNECTED -> {
                    Log.i(TAG, "Đồng hồ đã ngắt sạc pin")
                    chargerState.onPowerEvent(plugged = false)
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

        isCharging = chargerState.isCharging()
        if (isCharging) {
            enterChargingMode()
        }
    }

    private fun readPluggedFromSystem(): Boolean {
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
        cancelArmTimeout()
        stopSamsungEcgTracker()
        unregisterQuickHeartRateSensor()
        pauseBackgroundJobs()
        _heartRateData.update { MeasurementSessionRules.chargingStarted(it) }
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

    // Chỉ bật lại cảm biến (rút sạc, đeo lại đồng hồ) khi app đang hiển thị
    @Volatile
    private var isAppInForeground = false

    fun onResume() {
        isAppInForeground = true
        isCharging = chargerState.isCharging()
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
        // Rời màn hình lúc chờ chạm phím thì thôi chờ; để lại bộ hẹn giờ thì nó sẽ bật lại cảm biến ECG ở nền
        if (_heartRateData.value.isArmed) disarmMeasurement()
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
        _heartRateData.update {
            it.copy(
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
                syncStatusMessage = "",
                isSaveFailed = false
            )
        }
        resumeIdleListening()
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
        val pendingNotice = abortNoticeJob
        abortNoticeJob = null
        pendingNotice?.cancel()
        mustLiftFingerFirst = false
        signalProcessor.reset()
        signalProcessor.resetFlatline()
        clearSessionBeatState()
        _heartRateData.update {
            it.copy(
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
                syncStatusMessage = "",
                isSaveFailed = false
            )
        }
        resumeIdleListening()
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
        if (chargerState.isCharging()) {
            enterChargingMode()
            return
        }

        transportBridge.startBridgeServers()
        transportBridge.refreshConnectedNodes()

        val isQuick = _heartRateData.value.activeModelId == "quick_heart_rate" || classifier.activeModelId == "quick_heart_rate"
        cancelArmTimeout()
        _heartRateData.update { MeasurementSessionRules.listening(it, isQuick) }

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

    private fun cancelArmTimeout() {
        armTimeoutJob?.cancel()
        armTimeoutJob = null
    }

    fun stopListening() {
        cancelArmTimeout()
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
        val state = _heartRateData.value
        if (!state.isArmed && !state.isSessionActive) {
            // Cảm biến on-demand chỉ bật sau khi bấm "Đo ECG" hoặc trong phiên đo, không chạy chờ ở màn hình đầu
            stopSamsungEcgTracker()
            return
        }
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
                // Phiên cảm biến mới: chưa biết trạng thái tiếp xúc cho tới gói dữ liệu đầu tiên
                lastKnownLeadOff = 5
                contactSampleRun = 0
                ecgTracker?.setEventListener(samsungEcgListener)
                ecgTrackerStartedAtMs = System.currentTimeMillis()
                Log.i(TAG, "Bật phiên cảm biến ECG mới")

                _heartRateData.update {
                    it.copy(
                        isSamsungBioActiveActive = true,
                        statusMessage = when {
                            it.isSessionActive -> it.statusMessage
                            it.isOffBody -> "Đeo đồng hồ lên cổ tay"
                            else -> "Sẵn sàng đo ECG"
                        }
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
        ecgTrackerStartedAtMs = 0L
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
            if (isOffWrist && MeasurementSessionRules.ignoresOffBody(_heartRateData.value)) {
                Log.i(TAG, "Bỏ qua off-body vì vẫn có tiếp xúc ECG")
                return
            }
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
                        abortSession(MeasurementSessionRules.TAKEN_OFF_MESSAGE)
                    }
                } else {
                    val hr = _heartRateData.value
                    // Đeo lại đồng hồ: nếu cảm biến ECG đã bị tắt lúc đang off-body thì bật lại, không thì chạm phím không đo được
                    if (ecgTracker == null && isAppInForeground && !isCharging &&
                        !hr.isSessionActive && !hr.isSessionCompleted && !hr.isPoorFitOrFlatline
                    ) {
                        startListening()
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
        _heartRateData.update { it.copy(accuracy = accuracy) }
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
                                    _heartRateData.update { it.copy(isSaveFailed = false) }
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

    /** Nhận ra người đo chạm phím mà chưa đeo đồng hồ; mỗi phiên đo một cái mới */
    @Volatile
    private var wearCheck = WearCheck()
    private var abortNoticeJob: Job? = null
    private var armTimeoutJob: Job? = null

    /**
     * Nút "Đo ECG": bật một phiên cảm biến ECG mới rồi chờ ngón tay chạm phím trên (chạm thì phiên tự bắt đầu).
     * Không kiểm tra cờ off-body ở đây: cảm biến đó có thể báo nhầm, còn tiếp xúc ECG hợp lệ sẽ tự xóa cờ.
     */
    fun armMeasurement() {
        if (classifier.activeModelId == "quick_heart_rate" || _heartRateData.value.activeModelId == "quick_heart_rate") {
            startFreshMeasurementSession()
            return
        }
        val hr = _heartRateData.value
        if (isCharging || hr.isSessionActive || hr.isSessionCompleted) return
        mustLiftFingerFirst = false
        signalProcessor.reset()
        _waveformPoints.value = flatWaveform
        _heartRateData.update {
            it.copy(
                isArmed = true,
                isMeasuring = true,
                signalHint = "",
                isPoorFitOrFlatline = false,
                isEcgLeadContact = false,
                statusMessage = MeasurementSessionRules.ARMED_MESSAGE
            )
        }
        Log.i(TAG, "Bấm Đo ECG: bật cảm biến, chờ chạm phím")
        stopSamsungEcgTracker()
        connectSamsungHealthService()
        broadcastMeasurementState()
        armTimeoutJob?.cancel()
        armTimeoutJob = scope.launch {
            fun stillWaiting() = _heartRateData.value.let { it.isArmed && !it.isSessionActive }
            delay(MeasurementSessionRules.TRACKER_START_CHECK_MS)
            if (stillWaiting() && ecgTracker == null) {
                // Dịch vụ Samsung chưa kết nối được hoặc đã chết mà app không biết: kết nối lại từ đầu một lần
                Log.w(TAG, "Bấm Đo ECG ${MeasurementSessionRules.TRACKER_START_CHECK_MS} ms mà chưa bật được cảm biến, kết nối lại dịch vụ Samsung")
                isSamsungServiceConnected = false
                connectSamsungHealthService()
                delay(MeasurementSessionRules.TRACKER_START_CHECK_MS)
                if (stillWaiting() && ecgTracker == null) {
                    Log.e(TAG, "Không bật được cảm biến ECG sau khi kết nối lại")
                    abortSession(MeasurementSessionRules.SENSOR_FAILED_MESSAGE)
                    return@launch
                }
            }
            delay(MeasurementSessionRules.WEAR_REMINDER_MS - MeasurementSessionRules.TRACKER_START_CHECK_MS)
            if (stillWaiting()) {
                Log.i(TAG, "Chờ chạm phím đã lâu mà chưa có tiếp xúc: nhắc đeo đồng hồ")
                _heartRateData.update { MeasurementSessionRules.waitedForContact(it) }
                broadcastMeasurementState()
            }
            delay(MeasurementSessionRules.ARM_TIMEOUT_MS - MeasurementSessionRules.WEAR_REMINDER_MS)
            if (stillWaiting()) disarmMeasurement()
        }
    }

    /** Hủy chờ chạm phím: tắt cảm biến ECG, về màn hình đầu có nút "Đo ECG" */
    fun disarmMeasurement() {
        val pending = armTimeoutJob
        armTimeoutJob = null
        pending?.cancel()
        stopSamsungEcgTracker()
        _heartRateData.update { it.copy(isArmed = false, isEcgLeadContact = false, signalHint = "", statusMessage = "Sẵn sàng đo ECG") }
        broadcastMeasurementState()
    }

    /**
     * Về màn hình chờ đo: luôn bật lại cảm biến ECG, kể cả khi cờ off-body đang bật. Cảm biến off-body có thể báo nhầm,
     * và nếu ECG tắt thì chạm phím không có tác dụng, đồ thị phẳng mãi. Còn ECG chạy thì một lần chạm hợp lệ sẽ xóa cờ đó.
     */
    private fun resumeIdleListening() {
        if (isCharging) return
        val wasOffBody = _heartRateData.value.isOffBody
        startListening()
        if (wasOffBody) {
            _heartRateData.update { it.copy(isOffBody = true, statusMessage = "Đeo đồng hồ lên cổ tay") }
            broadcastMeasurementState()
        }
    }

    /**
     * Dừng phiên dở dang: rung, hiện lý do trên màn hình hướng dẫn rồi tự về màn hình đo sau [MeasurementSessionRules.ABORT_NOTICE_MS].
     * Mọi chỗ dừng phiên giữa chừng đều đi qua đây để người đo luôn thấy phiên đã dừng, không chỉ thấy đồ thị phẳng.
     */
    private fun abortSession(message: String) {
        val now = _heartRateData.value
        // Đã dừng và đang báo rồi: các gói LEAD_OFF đến sau không báo lại lần nữa
        if (now.isPoorFitOrFlatline && !now.isSessionActive && now.sessionElapsedSeconds == 0) return
        Log.i(TAG, "Dừng phiên: $message")
        sessionJob?.cancel()
        sessionJob = null
        // Tắt cảm biến ECG; khi về màn hình đo sẽ bật phiên cảm biến mới (on-demand không dùng liên tục)
        stopSamsungEcgTracker()
        unregisterQuickHeartRateSensor()
        _heartRateData.update {
            it.copy(
                isMeasuring = false,
                isSessionActive = false,
                isSessionCompleted = false,
                isSettling = false,
                isArmed = false,
                isPoorFitOrFlatline = true,
                isEcgLeadContact = false,
                signalHint = "",
                sessionElapsedSeconds = 0,
                bpm = 0,
                statusMessage = message
            )
        }
        _waveformPoints.value = flatWaveform
        vibrateDouble()
        broadcastMeasurementState()
        abortNoticeJob?.cancel()
        abortNoticeJob = scope.launch {
            delay(MeasurementSessionRules.ABORT_NOTICE_MS)
            if (_heartRateData.value.isPoorFitOrFlatline) {
                // Đồ thị phẳng: vẫn phải nhấc ngón tay rồi chạm lại mới đo tiếp, tránh lặp phiên phẳng liên tục
                val mustLift = mustLiftFingerFirst
                dismissFitGuide()
                mustLiftFingerFirst = mustLift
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
                    if (lastLeadContactTimeMs > 0L && timeSinceContact > MeasurementSessionRules.LEAD_OFF_GRACE_MS && _heartRateData.value.isEcgLeadContact) {
                        if (!_heartRateData.value.isSessionCompleted && (_heartRateData.value.isSessionActive || _heartRateData.value.sessionElapsedSeconds > 0)) {
                            // Cảm biến ngừng gửi dữ liệu hẳn (không có cả mẫu LEAD_OFF)
                            if (MeasurementSessionRules.finishesOnLiftOff(_heartRateData.value)) {
                                // Đang đo thêm: báo mất tiếp xúc để vòng lặp phiên kết thúc và phân tích phần đã đo
                                _heartRateData.update { it.copy(isEcgLeadContact = false) }
                            } else {
                                abortSession(MeasurementSessionRules.liftOffMessage(wearCheck.seemsNotWorn))
                            }
                        } else {
                            _heartRateData.update {
                                it.copy(
                                    isEcgLeadContact = false,
                                    statusMessage = if (it.isSessionActive) it.statusMessage else "Sẵn sàng đo ECG"
                                )
                            }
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
                    statusMessage = MeasurementSessionRules.WEAR_WATCH_MESSAGE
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
                syncStatusMessage = "",
                isSaveFailed = false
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
                            statusMessage = MeasurementSessionRules.TAKEN_OFF_MESSAGE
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
                    statusMessage = MeasurementSessionRules.LOOSE_WATCH_MESSAGE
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
            avgBpm = finalBpm
        )
    }

    fun startFreshMeasurementSession() {
        if (classifier.activeModelId == "quick_heart_rate") {
            startQuickHeartRateMeasurement()
            return
        }
        if (_heartRateData.value.isOffBody) {
            abortSession(MeasurementSessionRules.WEAR_WATCH_MESSAGE)
            return
        }
        // Không khởi động lại cảm biến ở đây: nút "Đo ECG" đã bật một phiên cảm biến mới ngay trước đó,
        // còn tắt/bật lại giữa lúc đang nhận dữ liệu (hàm này được gọi từ callback của cảm biến) dễ làm mất tín hiệu
        Log.i(TAG, "Bắt đầu phiên đo, cảm biến đã bật ${if (ecgTrackerStartedAtMs > 0) System.currentTimeMillis() - ecgTrackerStartedAtMs else -1} ms")
        sessionJob?.cancel()
        sessionJob = null
        clearSessionBeatState()
        signalProcessor.reset()
        rawRecorder?.start()
        sessionSettlingSeconds = 0
        wearCheck = WearCheck()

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
                    if (timeSince >= MeasurementSessionRules.LEAD_OFF_GRACE_MS) {
                        if (MeasurementSessionRules.finishesOnLiftOff(current)) {
                            Log.i(TAG, "Nhấc tay sau ${current.sessionElapsedSeconds} giây: kết thúc và phân tích phần đã đo")
                            _heartRateData.update {
                                it.copy(isSessionActive = false, signalHint = "", statusMessage = "Đang phân tích kết quả...")
                            }
                            onSessionFinished(recordedSeconds = current.sessionElapsedSeconds)
                        } else {
                            abortSession(MeasurementSessionRules.liftOffMessage(wearCheck.seemsNotWorn))
                        }
                        break
                    }
                    // Đang hở: không đếm giây này (đoạn hở là nhiễu, đo bù ở phần đo thêm). Lúc chờ ổn định thì điện cực phải lắng lại từ đầu
                    settlingSeconds = 0
                    wearCheck.contactLost()
                    continue
                }

                if (signalProcessor.isFlatlineDetected()) {
                    mustLiftFingerFirst = true
                    abortSession(MeasurementSessionRules.FLATLINE_ABORT_MESSAGE)
                    break
                }

                val wasReminded = wearCheck.seemsNotWorn
                wearCheck.secondPassed(signalProcessor.isHeartbeatMissing())
                val seemsNotWorn = wearCheck.seemsNotWorn
                if (seemsNotWorn && !wasReminded) Log.i(TAG, "Có tiếp xúc mà không thấy nhịp tim: nhắc đeo đồng hồ")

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
                        _heartRateData.update { MeasurementSessionRules.settlingChecked(it, check, seemsNotWorn) }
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
                    val hint = MeasurementSessionRules.signalHint(noise.recentProblem(seconds = 2), seemsNotWorn)
                    val extendNow = current.sessionTargetSeconds <= MeasurementSessionRules.MIN_RECORDING_SECONDS &&
                        (nextElapsed >= current.sessionTargetSeconds ||
                            MeasurementSessionRules.needsExtension(nextElapsed, noise.cleanSeconds))
                    _heartRateData.update {
                        val counted = it.copy(
                            sessionElapsedSeconds = nextElapsed, isSessionActive = true, signalHint = hint,
                            signalNoiseLevel = noise.recentLevel()
                        )
                        val next = if (extendNow) MeasurementSessionRules.extended(counted) else counted
                        next.copy(statusMessage = MeasurementSessionRules.progressMessage(next))
                    }
                    if (extendNow) {
                        // Rung báo sớm để người đo biết còn phải giữ tay, không nhấc tay ở giây 30
                        Log.i(TAG, "Đo thêm từ giây $nextElapsed: mới có ${noise.cleanSeconds} giây sóng sạch")
                        vibrateShort()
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
        _heartRateData.update {
            it.copy(
                sessionTargetSeconds = if (isQuick) 5 else MeasurementSessionRules.MIN_RECORDING_SECONDS,
                sessionElapsedSeconds = 0,
                isSessionActive = false,
                isSessionCompleted = false,
                isEcgLeadContact = isQuick,
                bpm = 0,
                totalBeatsAnalyzed = 0,
                statusMessage = if (it.isOffBody) "Đeo đồng hồ lên cổ tay" else if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Đặt nhẹ ngón tay lên phím trên",
                hrvResult = null,
                afibResult = null,
                classCounts = listOf(0, 0, 0, 0, 0),
                sampleBeat = emptyList(),
                syncStatusMessage = "",
                isSaveFailed = false
            )
        }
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
        val signalNoise = signalProcessor.excludeNoisyStretches(allBeats.map { it.peakSampleIndex })
        // Dò và cắt lại nhịp trên sóng đã làm sạch: nhịp dò lúc đo lẫn gai nhiễu, từng làm nhịp bình thường bị báo là nhịp thất
        val detectedBeats = signalProcessor.beatsOnCleanWaveform(signalNoise)
        val analysis = beatAnalyzer.analyze(detectedBeats, emptyList())
        if (analysis.isInverted) Log.i(TAG, "Phiên đo ngược cực (có thể đeo tay phải): đã lật cả phiên trước khi phân loại")
        // Gai do ngón tay xê dịch chỉ nhận ra được khi đã biết nhịp nào bị gọi là nhịp thất
        val noise = signalProcessor.excludeFingerShifts(signalNoise, analysis.beats)
        val analyzedList = analysis.beats.filterNot { noise.isNoisyAt(it.beat.peakSampleIndex) }
        val cleanBeats = analyzedList.map { it.beat }
        Log.i(TAG, "Sóng sạch ${noise.cleanSeconds}/${noise.totalSeconds} giây (run cơ ${noise.tremorSeconds} giây, ngón tay xê dịch " +
            "${signalNoise.cleanSeconds - noise.cleanSeconds} giây), giữ ${cleanBeats.size}/${allBeats.size} nhịp")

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
        val rhythm = signalProcessor.getRhythmIntervals(noise)
        val avgBpm = signalProcessor.getSessionAverageBpm(rhythm)

        // Rung nhĩ vẫn lấy nhãn của nhịp dò lúc đo để biết khoảng R-R nào kề nhịp ngoại tâm thu. Đã thử lấy nhãn của nhịp dò lại:
        // trên sóng sạch của tập chấm cuối, phiên không rung nhĩ bị báo nhầm tăng từ 1,9% lên 4,6%.
        val liveBeats = signalProcessor.recutOnCleanWaveform(allBeats.filterNot { noise.isNoisyAt(it.peakSampleIndex) })
        val liveLabels = beatAnalyzer.analyze(liveBeats, alreadyAnalyzed).beats
        val afibRes = afibClassifier.classify(
            AfibFeatureExtractor.extractFeaturesWithoutEctopy(
                intervals = rhythm,
                classByPeak = liveLabels.filter { it.result.isValid }.associate { it.beat.peakSampleIndex to it.result.classId }
            )
        )
        val sqiScore = noise.cleanPercent

        val finalResult = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = evaluatedCount,
                classCounts = classCounts,
                probSums = probSums,
                confidenceSum = confSum,
                totalLatencyMs = totalLatency,
                avgBpm = avgBpm,
                afibResult = afibRes,
                invalidBeatCount = invalidBeats,
                cleanSeconds = noise.cleanSeconds,
                recordedSeconds = noise.totalSeconds,
                tremorSeconds = noise.tremorSeconds
            )
        )

        val sampleSnippet = cleanBeats.firstOrNull()?.samples?.toList() ?: emptyList()
        val hrv = signalProcessor.getHrvResult(rhythm)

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
            avgBpm = avgBpm,
            hrv = hrv,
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
        avgBpm: Int,
        hrv: HrvResult = signalProcessor.getHrvResult(),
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
            avgBpm = avgBpm,
            totalBeats = totalBeats,
            result = finalResult,
            modelId = classifier.activeModelId,
            modelName = classifier.activeModelName,
            classCounts = classCounts.copyOf(),
            beats = beats,
            waveformMv = if (isQuickHeartRate) emptyList()
                else signalProcessor.getSessionWaveformDownsampled(step = SessionReport.WAVEFORM_STEP).toList(),
            hrv = hrv,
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
                    it.copy(
                        isSaveFailed = true,
                        syncStatusMessage = "⚠️ Chưa lưu được phiên này: hãy mở app điện thoại để đồng bộ ngay"
                    )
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
        cancelArmTimeout()
        // Bỏ cờ chờ chạm phím trước khi kết nối lại cảm biến bên dưới, nếu không đổi model xong ECG tự bật
        _heartRateData.update { it.copy(isArmed = false, isSettling = false, signalHint = "") }
        sessionJob?.cancel()
        sessionJob = null
        // Tắt cảm biến của chế độ cũ: cảm biến ECG còn bật thì chạm phím ở màn hình đầu cũng tự mở phiên đo
        stopSamsungEcgTracker()
        unregisterQuickHeartRateSensor()
        lastKnownLeadOff = 5
        contactSampleRun = 0
        lastLeadContactTimeMs = 0L

        if (isQuick) {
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
                syncStatusMessage = "",
                isSaveFailed = false
            )
        }

        broadcastMeasurementState()
    }
}
