package com.example.mobile_app.service

import android.content.Context
import com.example.mobile_app.data.AiDiagnosticResult
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.LiveEcgPacket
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

class WearableDataReceiver(private val context: Context) : MessageClient.OnMessageReceivedListener {

    private val messageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)

    private val _livePacket = MutableStateFlow(LiveEcgPacket())
    val livePacket: StateFlow<LiveEcgPacket> = _livePacket.asStateFlow()

    private val _arrhythmiaEvents = MutableStateFlow<List<ArrhythmiaEvent>>(emptyList())
    val arrhythmiaEvents: StateFlow<List<ArrhythmiaEvent>> = _arrhythmiaEvents.asStateFlow()

    private val _dailySummary = MutableStateFlow(DailyHeartSummary())
    val dailySummary: StateFlow<DailyHeartSummary> = _dailySummary.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.Default)
    private var simulationJob: Job? = null
    private var nodePollingJob: Job? = null

    init {
        // Sinh sẵn một vài sự kiện mẫu để người dùng xem trước giao diện lịch sử
        val sampleEvents = listOf(
            ArrhythmiaEvent(
                timeFormatted = "14:32:10",
                classId = 2,
                label = "Ngoại tâm thu thất (PVC)",
                confidence = 94.8f,
                bpm = 88,
                waveformSnippet = generateSampleBeat(classId = 2)
            ),
            ArrhythmiaEvent(
                timeFormatted = "11:15:04",
                classId = 1,
                label = "Ngoại tâm thu trên thất (SVEB)",
                confidence = 89.2f,
                bpm = 104,
                waveformSnippet = generateSampleBeat(classId = 1)
            ),
            ArrhythmiaEvent(
                timeFormatted = "08:45:22",
                classId = 2,
                label = "Ngoại tâm thu thất (PVC)",
                confidence = 96.1f,
                bpm = 79,
                waveformSnippet = generateSampleBeat(classId = 2)
            )
        )
        _arrhythmiaEvents.value = sampleEvents
    }

    fun start() {
        messageClient.addListener(this)
        startNodeWatcher()
    }

    fun stop() {
        messageClient.removeListener(this)
        nodePollingJob?.cancel()
        simulationJob?.cancel()
    }

    private fun startNodeWatcher() {
        nodePollingJob?.cancel()
        nodePollingJob = scope.launch {
            while (isActive) {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        val hasConnectedWatch = nodes.isNotEmpty()
                        _livePacket.value = _livePacket.value.copy(
                            isWatchConnected = hasConnectedWatch,
                            statusMessage = if (hasConnectedWatch) {
                                "Đã kết nối Bluetooth: ${nodes.first().displayName}"
                            } else {
                                "Chưa kết nối đồng hồ • Đang sẵn sàng"
                            }
                        )
                    }
                } catch (_: Exception) {}
                delay(3000)
            }
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == "/ecg_stream") {
            try {
                val jsonString = String(event.data, Charsets.UTF_8)
                parseIncomingPacket(jsonString)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun parseIncomingPacket(jsonString: String) {
        val json = JSONObject(jsonString)
        val bpm = json.optInt("bpm", 0)
        val accuracy = json.optInt("accuracy", 3)
        val isMeasuring = json.optBoolean("isMeasuring", true)
        val isSimulated = json.optBoolean("isSimulated", false)

        val aiObj = json.optJSONObject("aiResult")
        val classId = aiObj?.optInt("classId", 0) ?: 0
        val label = aiObj?.optString("label", "Bình thường (Normal)") ?: "Bình thường (Normal)"
        val confidence = aiObj?.optDouble("confidence", 0.0)?.toFloat() ?: 0f
        val latencyMs = aiObj?.optLong("latencyMs", 0L) ?: 0L
        val isNormal = aiObj?.optBoolean("isNormal", true) ?: true

        val waveformJson = json.optJSONArray("waveform")
        val points = mutableListOf<Float>()
        if (waveformJson != null) {
            for (i in 0 until waveformJson.length()) {
                points.add(waveformJson.optDouble(i, 0.5).toFloat())
            }
        }

        val aiResult = AiDiagnosticResult(
            classId = classId,
            label = label,
            confidence = confidence,
            latencyMs = latencyMs,
            isNormal = isNormal
        )

        _livePacket.value = _livePacket.value.copy(
            timestamp = System.currentTimeMillis(),
            bpm = bpm,
            accuracy = accuracy,
            isMeasuring = isMeasuring,
            isSimulated = isSimulated,
            isWatchConnected = true,
            statusMessage = "Đang nhận dữ liệu trực tiếp từ Galaxy Watch 7",
            aiResult = aiResult,
            waveform = if (points.isNotEmpty()) points else _livePacket.value.waveform
        )

        // Nếu phát hiện nhịp bất thường (PVC/SVEB/Fusion/Unknown) -> tự động thêm vào lịch sử
        if (!isNormal && bpm > 0 && points.size >= 100) {
            val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val newEvent = ArrhythmiaEvent(
                timeFormatted = sdf.format(Date()),
                classId = classId,
                label = label,
                confidence = confidence,
                bpm = bpm,
                waveformSnippet = points.take(187)
            )
            val currentList = _arrhythmiaEvents.value.toMutableList()
            currentList.add(0, newEvent)
            _arrhythmiaEvents.value = currentList.take(50)
        }
    }

    /**
     * Chế độ mô phỏng trực quan phục vụ demo/kiểm thử giao diện khi không có Watch kế bên
     */
    fun toggleSimulation(enable: Boolean) {
        if (!enable) {
            simulationJob?.cancel()
            simulationJob = null
            _livePacket.value = LiveEcgPacket()
            return
        }

        simulationJob?.cancel()
        simulationJob = scope.launch {
            var phase = 0f
            var bpm = 74
            val maxPoints = 187
            val buffer = ArrayDeque<Float>(maxPoints)
            repeat(maxPoints) { buffer.add(0.5f) }

            while (isActive) {
                // Biến thiên BPM nhẹ
                if ((0..10).random() == 0) {
                    bpm = (bpm + (-1..1).random()).coerceIn(68, 86)
                }

                // Sinh điểm sóng ECG
                val freq = bpm / 60f
                phase += 0.06f
                val p = (phase * freq * 2 * Math.PI) % (2 * Math.PI)
                var y = 0.5f + 0.05f * sin(p).toFloat()

                // Phức hợp QRS
                if (p in 1.2..1.5) {
                    y += 0.38f * sin((p - 1.2) / 0.3 * Math.PI).toFloat()
                } else if (p in 1.1..1.2) {
                    y -= 0.12f
                } else if (p in 1.5..1.6) {
                    y -= 0.14f
                }

                val normalizedY = y.coerceIn(0.05f, 0.98f)
                buffer.removeFirst()
                buffer.addLast(normalizedY)

                _livePacket.value = _livePacket.value.copy(
                    bpm = bpm,
                    accuracy = 3,
                    isMeasuring = true,
                    isSimulated = true,
                    isWatchConnected = true,
                    statusMessage = "Chế độ mô phỏng trực tiếp (Demo UI 60fps)",
                    aiResult = AiDiagnosticResult(
                        classId = 0,
                        label = "Bình thường (Normal)",
                        confidence = 98.7f,
                        latencyMs = 8L,
                        isNormal = true
                    ),
                    waveform = buffer.toList()
                )
                delay(16)
            }
        }
    }

    companion object {
        fun generateSampleBeat(classId: Int): List<Float> {
            val list = mutableListOf<Float>()
            for (i in 0 until 187) {
                val t = i / 187.0
                var y = 0.5 + 0.04 * sin(2 * Math.PI * t)
                if (classId == 2) {
                    // Sóng PVC: QRS giãn rộng và đảo pha
                    if (t in 0.35..0.55) {
                        y += -0.42 * sin((t - 0.35) / 0.20 * Math.PI)
                    }
                } else {
                    // Sóng bình thường / SVEB
                    if (t in 0.40..0.48) {
                        y += 0.40 * sin((t - 0.40) / 0.08 * Math.PI)
                    }
                }
                list.add(y.coerceIn(0.05, 0.95).toFloat())
            }
            return list
        }
    }
}
