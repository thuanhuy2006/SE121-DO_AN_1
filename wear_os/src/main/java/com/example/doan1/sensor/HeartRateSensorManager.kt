package com.example.doan1.sensor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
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
    val isOffBody: Boolean = true,
    val isEcgLeadContact: Boolean = false,
    val isSamsungBioActiveActive: Boolean = false,
    val statusMessage: String = "Sẵn sàng đo"
)

class HeartRateSensorManager(private val context: Context) : 
    SensorEventListener, 
    MessageClient.OnMessageReceivedListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val heartRateSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
    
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
            isSensorAvailable = heartRateSensor != null,
            isOffBody = true,
            statusMessage = "Hãy đeo đồng hồ vào cổ tay..."
        )
    )
    val heartRateData: StateFlow<HeartRateData> = _heartRateData.asStateFlow()

    private val TAG = "EcgSensor"
    private val maxPoints = 187
    private val _waveformPoints = MutableStateFlow<List<Float>>(List(maxPoints) { 0.5f })
    val waveformPoints: StateFlow<List<Float>> = _waveformPoints.asStateFlow()

    private val _classificationResult = MutableStateFlow(
        EcgClassificationResult(
            classId = 0,
            label = "Chưa phát hiện nhịp đập",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
    )
    val classificationResult: StateFlow<EcgClassificationResult> = _classificationResult.asStateFlow()

    private val _isPhoneConnected = MutableStateFlow(false)
    val isPhoneConnected: StateFlow<Boolean> = _isPhoneConnected.asStateFlow()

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
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    @Volatile
    private var lastEventTimeMs: Long = 0L

    @Volatile
    private var lastLeadContactTimeMs: Long = 0L

    @Volatile
    private var lastUiWaveformEmitTimeMs: Long = 0L

    // Bộ đệm dự phòng khi chạy fallback / simulation
    private val fallbackBuffer = ArrayDeque<Float>(maxPoints)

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
            var contactDetected = false
            val currentTime = System.currentTimeMillis()

            for (point in dataPoints) {
                // LEAD_OFF: 0 = tiếp xúc ngón tay vào phím kim loại, 1 = hở mạch (thả tay)
                val leadOff = point.getValue(ValueKey.EcgSet.LEAD_OFF)
                if (leadOff != null && leadOff == 0) {
                    contactDetected = true
                    val ecgMv: Float? = point.getValue(ValueKey.EcgSet.ECG_MV)
                    if (ecgMv != null) {
                        signalProcessor.processSample(ecgMv, currentTime)
                    }
                }
            }

            if (contactDetected) {
                lastLeadContactTimeMs = currentTime
                lastEventTimeMs = currentTime
                val estimatedBpm = signalProcessor.getEstimatedBpm()
                val currentBpm = if (estimatedBpm > 0) estimatedBpm else _heartRateData.value.bpm

                _heartRateData.value = _heartRateData.value.copy(
                    bpm = currentBpm,
                    isMeasuring = true,
                    isOffBody = false,
                    isSimulated = false,
                    isEcgLeadContact = true,
                    isSamsungBioActiveActive = true,
                    statusMessage = "BioActive đang đo: Giữ yên ngón tay..."
                )

                // Cập nhật đồ thị giao diện ~33 fps (30ms), tránh nghẽn luồng Compose trên Wear OS
                if (currentTime - lastUiWaveformEmitTimeMs >= 30L) {
                    lastUiWaveformEmitTimeMs = currentTime
                    _waveformPoints.value = signalProcessor.getDisplayPoints()
                }
            } else {
                // Cơ chế chống ngắt quãng (Debounce 1500ms): Nếu mất tiếp xúc trong thoáng chốc do nhấc/chỉnh ngón tay, giữ trạng thái đo
                val timeSinceContact = currentTime - lastLeadContactTimeMs
                if (timeSinceContact < 1500L && lastLeadContactTimeMs > 0L) {
                    if (currentTime - lastUiWaveformEmitTimeMs >= 30L) {
                        lastUiWaveformEmitTimeMs = currentTime
                        _waveformPoints.value = signalProcessor.getDisplayPoints()
                    }
                } else {
                    // Người dùng thực sự đã thả tay quá 1.5 giây
                    _heartRateData.value = _heartRateData.value.copy(
                        isEcgLeadContact = false,
                        statusMessage = "Chạm ngón tay vào phím trên để đo ECG..."
                    )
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
                else -> "Lỗi cảm biến BioActive: ${trackerError.name}"
            }
            _heartRateData.value = _heartRateData.value.copy(
                isSamsungBioActiveActive = false,
                statusMessage = errorMsg
            )
        }
    }

    init {
        repeat(maxPoints) { fallbackBuffer.add(0.5f) }
        messageClient.addListener(this)
        startBluetoothServer()
        startHeartbeatSender()
    }

    fun release() {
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

        // Đảm bảo Bluetooth Server Socket luôn lắng nghe khi cảm biến hoạt động
        startBluetoothServer()

        // Ưu tiên 1: Kết nối Samsung Health Sensor SDK cho Galaxy Watch
        connectSamsungHealthService()

        // Đồng thời đăng ký cảm biến nhịp tim cơ bản làm lớp bảo vệ dự phòng
        startStandardSensors()
        startWatchdog()
        startInferenceLoop()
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

        signalProcessor.reset()
        resetToOffWristState("Đã dừng đo")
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

                // Hủy đăng ký cảm biến nhịp tim cơ bản để tránh xung đột phần cứng BioActive AFE
                try {
                    heartRateSensor?.let { sensorManager?.unregisterListener(this, it) }
                } catch (_: Exception) {}

                _heartRateData.value = _heartRateData.value.copy(
                    isSamsungBioActiveActive = true,
                    isOffBody = false,
                    statusMessage = "Cảm biến sẵn sàng. Hãy chạm ngón tay vào phím trên!"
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
        if (heartRateSensor != null && sensorManager != null) {
            val registeredHr = sensorManager.registerListener(
                this,
                heartRateSensor,
                SensorManager.SENSOR_DELAY_FASTEST
            )
            offBodySensor?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }

            if (registeredHr) {
                _heartRateData.value = _heartRateData.value.copy(
                    isMeasuring = true,
                    isSimulated = false,
                    isOffBody = true,
                    statusMessage = if (_heartRateData.value.isSamsungBioActiveActive) 
                        "Sẵn sàng đo BioActive ECG..." 
                    else 
                        "Đang tìm kiếm mạch đập cổ tay..."
                )
            }
        } else if (!_heartRateData.value.isSamsungBioActiveActive) {
            startSimulation()
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        // Nếu cảm biến Samsung BioActive đang phụ trách đo ECG, hoàn toàn bỏ qua các sự kiện từ cảm biến cơ bản
        if (_heartRateData.value.isSamsungBioActiveActive) {
            return
        }

        // Xử lý cảm biến rời cổ tay (chỉ dùng cho chế độ cảm biến thông thường)
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            val isOff = event.values.firstOrNull() == 0.0f
            if (isOff) {
                resetToOffWristState("Đồng hồ đã tháo khỏi cổ tay")
                return
            }
        }

        // Xử lý nhịp tim quang học (PPG) nếu chưa có luồng ECG trực tiếp
        if (event.sensor.type == Sensor.TYPE_HEART_RATE) {
            val heartRate = event.values.firstOrNull()?.toInt() ?: 0
            lastEventTimeMs = System.currentTimeMillis()

            if (heartRate > 0) {
                val isBioActive = _heartRateData.value.isSamsungBioActiveActive
                val hasContact = isBioActive && _heartRateData.value.isEcgLeadContact

                val currentStatus = _heartRateData.value.statusMessage
                val isCriticalStatus = currentStatus.contains("Lỗi") || 
                                       currentStatus.contains("Developer Mode") || 
                                       currentStatus.contains("chưa hỗ trợ") ||
                                       currentStatus.contains("Chưa cài") ||
                                       currentStatus.contains("cập nhật")

                val updatedStatus = if (isCriticalStatus) {
                    currentStatus
                } else if (hasContact) {
                    "BioActive đang đo: Giữ yên ngón tay..."
                } else if (isBioActive) {
                    "Chạm ngón tay vào phím trên để đo ECG"
                } else {
                    "Đang đo bằng cảm biến quang học cổ tay"
                }

                _heartRateData.value = _heartRateData.value.copy(
                    bpm = if (!hasContact || _heartRateData.value.bpm == 0) heartRate else _heartRateData.value.bpm,
                    accuracy = event.accuracy,
                    isMeasuring = true,
                    isSimulated = false,
                    isOffBody = false,
                    statusMessage = updatedStatus
                )

                // Nếu chưa có sóng ECG thật từ BioActive, chạy sóng mô phỏng dự phòng
                if (!hasContact && waveformJob == null) {
                    startFallbackWaveform()
                }
            } else {
                resetToOffWristState("Hãy áp sát cảm biến vào cổ tay...")
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        _heartRateData.value = _heartRateData.value.copy(accuracy = accuracy)
    }

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            "/handshake_request" -> {
                _isPhoneConnected.value = true
                vibrateShort()
                sendHandshakeAck(event.sourceNodeId)
            }
            "/ping_test" -> {
                _isPhoneConnected.value = true
                vibrateDouble()
                sendHandshakeAck(event.sourceNodeId)
            }
            "/disconnect" -> {
                _isPhoneConnected.value = false
            }
        }
    }

    private fun sendHandshakeAck(targetNodeId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("watchName", "Galaxy Watch 7")
                    put("status", _heartRateData.value.statusMessage)
                    put("isMeasuring", _heartRateData.value.isMeasuring)
                    put("isOffBody", _heartRateData.value.isOffBody)
                    put("bpm", _heartRateData.value.bpm)
                    put("isBioActive", _heartRateData.value.isSamsungBioActiveActive)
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
                val json = JSONObject().apply {
                    put("path", "/watch_status")
                    put("status", _heartRateData.value.statusMessage)
                    put("isOffBody", _heartRateData.value.isOffBody)
                    put("isMeasuring", _heartRateData.value.isMeasuring)
                    put("bpm", _heartRateData.value.bpm)
                    put("isBioActive", _heartRateData.value.isSamsungBioActiveActive)
                    put("isEcgLeadContact", _heartRateData.value.isEcgLeadContact)
                }
                val jsonString = json.toString()
                val payload = jsonString.toByteArray(Charsets.UTF_8)

                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        if (nodes.isNotEmpty()) {
                            _isPhoneConnected.value = true
                        }
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, "/watch_status", payload)
                        }
                    }
                } catch (_: Exception) {}

                sendToClientSocket(jsonString)

                delay(2000)
            }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(1000)
                val isBioActive = _heartRateData.value.isSamsungBioActiveActive
                if (!_heartRateData.value.isSimulated && _heartRateData.value.isMeasuring && !isBioActive) {
                    val timeSinceLastEvent = System.currentTimeMillis() - lastEventTimeMs
                    if (lastEventTimeMs > 0L && timeSinceLastEvent > 5000L && _heartRateData.value.bpm > 0) {
                        resetToOffWristState("Đã tháo đồng hồ • Đang chờ đeo lại...")
                    }
                }
            }
        }
    }

    private fun resetToOffWristState(message: String) {
        _heartRateData.value = _heartRateData.value.copy(
            bpm = 0,
            isOffBody = true,
            isEcgLeadContact = false,
            statusMessage = message
        )

        signalProcessor.reset()
        classifier.resetConsensus()
        synchronized(fallbackBuffer) {
            fallbackBuffer.clear()
            repeat(maxPoints) { fallbackBuffer.add(0.5f) }
            _waveformPoints.value = fallbackBuffer.toList()
        }

        _classificationResult.value = EcgClassificationResult(
            classId = 0,
            label = "Chưa tiếp xúc da",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )
    }

    private fun startSimulation() {
        simulationJob?.cancel()
        simulationJob = scope.launch {
            _heartRateData.value = _heartRateData.value.copy(
                isMeasuring = true,
                isSimulated = true,
                isOffBody = false,
                isEcgLeadContact = true,
                statusMessage = "Chế độ kiểm thử (Mô phỏng ECG)"
            )

            var currentBpm = 72
            while (isActive) {
                val variation = (-2..2).random()
                currentBpm = (currentBpm + variation).coerceIn(68, 85)

                _heartRateData.value = _heartRateData.value.copy(
                    bpm = currentBpm,
                    accuracy = 3,
                    isMeasuring = true,
                    isSimulated = true,
                    isOffBody = false,
                    isEcgLeadContact = true,
                    statusMessage = "Mô phỏng thời gian thực: $currentBpm BPM"
                )
                delay(1200)
            }
        }
        startFallbackWaveform()
    }

    private fun startFallbackWaveform() {
        waveformJob?.cancel()
        waveformJob = scope.launch {
            var t = 0f
            while (isActive) {
                // Nếu đang có luồng BioActive ECG thật, không ghi đè bằng sóng mô phỏng
                if (_heartRateData.value.isSamsungBioActiveActive && _heartRateData.value.isEcgLeadContact) {
                    delay(50)
                    continue
                }

                val bpm = _heartRateData.value.bpm
                val isOff = _heartRateData.value.isOffBody

                if (bpm <= 0 || isOff) {
                    synchronized(fallbackBuffer) {
                        if (fallbackBuffer.size >= maxPoints) fallbackBuffer.removeFirst()
                        fallbackBuffer.addLast(0.5f)
                        _waveformPoints.value = fallbackBuffer.toList()
                    }
                    delay(50)
                    continue
                }

                val freq = bpm / 60f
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

    private fun startInferenceLoop() {
        inferenceJob?.cancel()
        inferenceJob = scope.launch {
            while (isActive) {
                val bpm = _heartRateData.value.bpm
                val isOff = _heartRateData.value.isOffBody
                val isBioActive = _heartRateData.value.isSamsungBioActiveActive && _heartRateData.value.isEcgLeadContact

                if ((bpm > 0 || isBioActive) && !isOff) {
                    val displayPoints = if (isBioActive) {
                        signalProcessor.getDisplayPoints()
                    } else {
                        synchronized(fallbackBuffer) { fallbackBuffer.toList() }
                    }

                    val isSignalGood = if (isBioActive) signalProcessor.isSignalQualityGood() else true

                    val result = if (isBioActive) {
                        if (!isSignalGood) {
                            EcgClassificationResult(
                                classId = 0,
                                label = "Đang ổn định tín hiệu...",
                                confidence = 0f,
                                latencyMs = 0L,
                                isNormal = true
                            )
                        } else if (signalProcessor.hasNewBeatReady()) {
                            val beatWindow = signalProcessor.getModelInputWindow()
                            if (beatWindow != null && beatWindow.size == maxPoints) {
                                val r = classifier.classify(beatWindow)
                                _classificationResult.value = r
                                r
                            } else {
                                _classificationResult.value
                            }
                        } else {
                            _classificationResult.value
                        }
                    } else {
                        // Fallback mô phỏng
                        val simWindow = synchronized(fallbackBuffer) {
                            if (fallbackBuffer.size >= maxPoints) fallbackBuffer.toFloatArray() else null
                        }
                        if (simWindow != null) {
                            val r = classifier.classify(simWindow)
                            _classificationResult.value = r
                            r
                        } else {
                            _classificationResult.value
                        }
                    }

                    if (isBioActive && !isSignalGood && _heartRateData.value.statusMessage.contains("BioActive đang đo")) {
                        _heartRateData.value = _heartRateData.value.copy(
                            statusMessage = "BioActive đang đo: Đang ổn định tín hiệu..."
                        )
                    }

                    if (displayPoints.isNotEmpty()) {
                        sendEcgStreamToPhone(bpm, result, displayPoints)
                    }
                }
                delay(400)
            }
        }
    }

    private fun sendEcgStreamToPhone(bpm: Int, result: EcgClassificationResult, points: List<Float>) {
        scope.launch(Dispatchers.IO) {
            val json = JSONObject().apply {
                put("path", "/ecg_stream")
                put("bpm", bpm)
                put("accuracy", _heartRateData.value.accuracy)
                put("isMeasuring", _heartRateData.value.isMeasuring)
                put("isSimulated", _heartRateData.value.isSimulated)
                put("isBioActive", _heartRateData.value.isSamsungBioActiveActive)
                put("isEcgLeadContact", _heartRateData.value.isEcgLeadContact)
                put("aiResult", JSONObject().apply {
                    put("classId", result.classId)
                    put("label", result.label)
                    put("confidence", result.confidence)
                    put("latencyMs", result.latencyMs)
                    put("isNormal", result.isNormal)
                })
                put("waveform", JSONArray(points))
            }
            val jsonString = json.toString()
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            try {
                nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, "/ecg_stream", payload)
                    }
                }
            } catch (_: Exception) {}

            sendToClientSocket(jsonString)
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
            }
        } catch (_: Exception) {}
    }

    private val socketLock = Any()

    private fun sendHandshakeAckDirect(socket: BluetoothSocket) {
        try {
            val payload = JSONObject().apply {
                put("path", "/handshake_ack")
                put("watchName", "Galaxy Watch 7")
                put("status", _heartRateData.value.statusMessage)
                put("isMeasuring", _heartRateData.value.isMeasuring)
                put("isOffBody", _heartRateData.value.isOffBody)
                put("bpm", _heartRateData.value.bpm)
                put("isBioActive", _heartRateData.value.isSamsungBioActiveActive)
                put("timestamp", System.currentTimeMillis())
            }
            synchronized(socketLock) {
                val bytes = (payload.toString() + "\n").toByteArray(Charsets.UTF_8)
                socket.outputStream.write(bytes)
                socket.outputStream.flush()
            }
        } catch (_: Exception) {}
    }

    private fun sendToClientSocket(jsonString: String) {
        val socket = connectedClientSocket ?: return
        if (!socket.isConnected) return
        try {
            synchronized(socketLock) {
                val bytes = (jsonString + "\n").toByteArray(Charsets.UTF_8)
                socket.outputStream.write(bytes)
                socket.outputStream.flush()
            }
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) {}
            connectedClientSocket = null
            _isPhoneConnected.value = false
        }
    }
}
