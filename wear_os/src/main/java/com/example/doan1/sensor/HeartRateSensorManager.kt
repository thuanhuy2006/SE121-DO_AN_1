package com.example.doan1.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.ml.TfliteEcgClassifier
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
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
    val statusMessage: String = "Sẵn sàng đo"
)

class HeartRateSensorManager(context: Context) : SensorEventListener, MessageClient.OnMessageReceivedListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val heartRateSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
    
    // Cảm biến phát hiện tiếp xúc cơ thể (Low-latency off-body detect) trên Wear OS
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

    private val _heartRateData = MutableStateFlow(
        HeartRateData(
            isSensorAvailable = heartRateSensor != null,
            isOffBody = true,
            statusMessage = "Hãy đeo đồng hồ vào cổ tay..."
        )
    )
    val heartRateData: StateFlow<HeartRateData> = _heartRateData.asStateFlow()

    private val _waveformPoints = MutableStateFlow<List<Float>>(List(187) { 0.5f }) // Đường đẳng điện phẳng ban đầu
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

    private var simulationJob: Job? = null
    private var waveformJob: Job? = null
    private var inferenceJob: Job? = null
    private var watchdogJob: Job? = null
    private var heartbeatJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    @Volatile
    private var lastEventTimeMs: Long = 0L

    // Bộ đệm 187 điểm cho sóng ECG (chuẩn window size của mô hình 1D-CNN)
    private val maxPoints = 187
    private val buffer = ArrayDeque<Float>(maxPoints)

    init {
        // Khởi tạo đường đẳng điện phẳng
        repeat(maxPoints) { buffer.add(0.5f) }
        messageClient.addListener(this)
        startHeartbeatSender()
    }

    fun release() {
        messageClient.removeListener(this)
        stopListening()
        heartbeatJob?.cancel()
    }

    fun startListening(forceSimulation: Boolean = false) {
        if (!forceSimulation && heartRateSensor != null && sensorManager != null) {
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
                    bpm = 0,
                    statusMessage = "Đang tìm kiếm mạch đập cổ tay..."
                )
                startWatchdog()
                startWaveformAndInference()
                return
            }
        }

        // Fallback sang chế độ mô phỏng nếu không có cảm biến vật lý (ví dụ chạy trên Emulator)
        startSimulation()
    }

    fun stopListening() {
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

        resetToOffWristState("Đã dừng đo")
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        // 1. Xử lý cảm biến rời cổ tay (Off-body sensor)
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            val isOff = event.values.firstOrNull() == 0.0f
            if (isOff) {
                resetToOffWristState("Đồng hồ đã tháo khỏi cổ tay")
                return
            }
        }

        // 2. Xử lý cảm biến nhịp tim (Heart rate sensor)
        if (event.sensor.type == Sensor.TYPE_HEART_RATE) {
            val heartRate = event.values.firstOrNull()?.toInt() ?: 0
            lastEventTimeMs = System.currentTimeMillis()

            if (heartRate > 0) {
                _heartRateData.value = _heartRateData.value.copy(
                    bpm = heartRate,
                    accuracy = event.accuracy,
                    isMeasuring = true,
                    isSimulated = false,
                    isOffBody = false,
                    statusMessage = when (event.accuracy) {
                        SensorManager.SENSOR_STATUS_UNRELIABLE -> "Độ chính xác thấp - Hãy đeo chặt đồng hồ"
                        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "Tín hiệu BioActive yếu..."
                        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Tín hiệu ổn định"
                        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "Tín hiệu tối ưu"
                        else -> "Cảm biến BioActive đang đo trực tiếp"
                    }
                )
            } else {
                resetToOffWristState("Hãy áp sát cảm biến vào cổ tay...")
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        _heartRateData.value = _heartRateData.value.copy(accuracy = accuracy)
    }

    /**
     * Lắng nghe lệnh từ Điện thoại qua Google Play Services Wearable
     */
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

    /**
     * Gửi định kỳ trạng thái đồng hồ sang điện thoại (ngay cả khi chưa đeo vào cổ tay)
     * Giúp điện thoại luôn biết trạng thái chính xác thay vì bị im lặng
     */
    private fun startHeartbeatSender() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        _isPhoneConnected.value = nodes.isNotEmpty()
                        for (node in nodes) {
                            val json = JSONObject().apply {
                                put("status", _heartRateData.value.statusMessage)
                                put("isOffBody", _heartRateData.value.isOffBody)
                                put("isMeasuring", _heartRateData.value.isMeasuring)
                                put("bpm", _heartRateData.value.bpm)
                            }
                            val payload = json.toString().toByteArray(Charsets.UTF_8)
                            messageClient.sendMessage(node.id, "/watch_status", payload)
                        }
                    }
                } catch (_: Exception) {}
                delay(3000)
            }
        }
    }

    /**
     * Bộ giám sát thời gian thực (Watchdog):
     * Nếu sau 2.5s không nhận được tín hiệu cảm biến -> tự động ngắt trạng thái đo & dừng suy luận.
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(800)
                if (!_heartRateData.value.isSimulated && _heartRateData.value.isMeasuring) {
                    val timeSinceLastEvent = System.currentTimeMillis() - lastEventTimeMs
                    // Nếu quá 2.5s không có sự kiện nhịp tim và đồng hồ đang ghi nhận > 0 BPM
                    if (lastEventTimeMs > 0L && timeSinceLastEvent > 2500L && _heartRateData.value.bpm > 0) {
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
            statusMessage = message
        )

        // Đưa đường đồ thị về đường đẳng điện phẳng
        synchronized(buffer) {
            buffer.clear()
            repeat(maxPoints) { buffer.add(0.5f) }
            _waveformPoints.value = buffer.toList()
        }

        // Đặt lại kết quả AI về trạng thái chờ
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
                    statusMessage = "Mô phỏng thời gian thực: $currentBpm BPM"
                )
                delay(1200)
            }
        }
        startWaveformAndInference()
    }

    private fun startWaveformAndInference() {
        waveformJob?.cancel()
        waveformJob = scope.launch {
            var t = 0f
            while (isActive) {
                val bpm = _heartRateData.value.bpm
                val isOff = _heartRateData.value.isOffBody

                // Khi tháo đồng hồ (bpm == 0 hoặc isOffBody == true), vẽ đường thẳng tĩnh (flatline)
                if (bpm <= 0 || isOff) {
                    synchronized(buffer) {
                        if (buffer.size >= maxPoints) buffer.removeFirst()
                        buffer.addLast(0.5f)
                        _waveformPoints.value = buffer.toList()
                    }
                    delay(50)
                    continue
                }

                // Khi đang đeo và có nhịp tim thật > 0
                val freq = bpm / 60f
                t += 0.05f

                val phase = (t * freq * 2 * Math.PI) % (2 * Math.PI)
                var y = 0.5f + 0.05f * sin(phase).toFloat()

                // Phức hợp QRS
                if (phase in 1.2..1.5) {
                    y += 0.35f * sin((phase - 1.2) / 0.3 * Math.PI).toFloat()
                } else if (phase in 1.1..1.2) {
                    y -= 0.1f
                } else if (phase in 1.5..1.6) {
                    y -= 0.12f
                }

                val normalizedY = y.coerceIn(0.05f, 0.98f)

                synchronized(buffer) {
                    if (buffer.size >= maxPoints) {
                        buffer.removeFirst()
                    }
                    buffer.addLast(normalizedY)
                    _waveformPoints.value = buffer.toList()
                }

                delay(16)
            }
        }

        // Chạy suy luận qua mô hình 1D-CNN TFLite CHỈ KHI đang đeo và có nhịp tim > 0
        inferenceJob?.cancel()
        inferenceJob = scope.launch {
            while (isActive) {
                val bpm = _heartRateData.value.bpm
                val isOff = _heartRateData.value.isOffBody

                if (bpm > 0 && !isOff) {
                    val points = synchronized(buffer) { buffer.toFloatArray() }
                    // Chỉ suy luận khi đã tích lũy đủ các điểm sóng có biến thiên nhịp
                    if (points.size >= 100) {
                        val result = classifier.classify(points)
                        _classificationResult.value = result
                        sendEcgStreamToPhone(bpm, result, points.toList())
                    }
                }
                delay(800)
            }
        }
    }

    private fun sendEcgStreamToPhone(bpm: Int, result: EcgClassificationResult, points: List<Float>) {
        scope.launch(Dispatchers.IO) {
            try {
                nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        val json = JSONObject().apply {
                            put("bpm", bpm)
                            put("accuracy", _heartRateData.value.accuracy)
                            put("isMeasuring", _heartRateData.value.isMeasuring)
                            put("isSimulated", _heartRateData.value.isSimulated)
                            put("aiResult", JSONObject().apply {
                                put("classId", result.classId)
                                put("label", result.label)
                                put("confidence", result.confidence)
                                put("latencyMs", result.latencyMs)
                                put("isNormal", result.isNormal)
                            })
                            put("waveform", JSONArray(points))
                        }
                        val payload = json.toString().toByteArray(Charsets.UTF_8)
                        messageClient.sendMessage(node.id, "/ecg_stream", payload)
                    }
                }
            } catch (_: Exception) {}
        }
    }
}
