package com.example.mobile_app.data

data class AiDiagnosticResult(
    val classId: Int = 0,
    val aamiCategory: String = "N",
    val label: String = "Nhịp tim bình thường",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = true,
    val probabilities: List<Float> = listOf(0.96f, 0.01f, 0.02f, 0.005f, 0.005f),
    val totalBeatsAnalyzed: Int = 0
)

data class LiveEcgPacket(
    val timestamp: Long = System.currentTimeMillis(),
    val bpm: Int = 0,
    val accuracy: Int = 0,
    val isMeasuring: Boolean = false,
    val isSimulated: Boolean = false,
    val isWatchConnected: Boolean = false,
    val connectedDeviceName: String? = null,
    val statusMessage: String = "Đang chờ kết nối đồng hồ...",
    val aiResult: AiDiagnosticResult = AiDiagnosticResult(),
    val waveform: List<Float> = List(360) { 0.5f },
    val isOffBody: Boolean = false,
    val isEcgLeadContact: Boolean = false,
    val isBioActive: Boolean = false,
    val sessionElapsedSeconds: Int = 0,
    val sessionTargetSeconds: Int = 30,
    val isSessionActive: Boolean = false,
    val isSessionCompleted: Boolean = false,
    val rmssdMs: Int? = null,
    val sdnnMs: Int? = null,
    val stressLevel: String? = null,
    val stressScore: Int? = null,
    val sqiScore: Int? = null,
    val activeModelId: String = "ecg_1d_cnn",
    val activeModelName: String = "ECG 1D-CNN (Chẩn đoán loạn nhịp)"
)

data class EcgSessionRecord(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String = "14:30:15",
    val dateFormatted: String = "22/09/2026",
    val durationSeconds: Int = 30,
    val totalBeats: Int = 36,
    val avgBpm: Int = 72,
    val diagnosisLabel: String = "Nhịp tim bình thường",
    val aamiClass: String = "N",
    val confidence: Float = 96.5f,
    val isNormal: Boolean = true,
    val probabilities: List<Float> = listOf(0.965f, 0.01f, 0.015f, 0.005f, 0.005f),
    val classDistribution: Map<String, Int> = mapOf("N" to 35, "V" to 1),
    val sampleWaveformSnippet: List<Float> = emptyList(),
    val rmssdMs: Int = 42,
    val sdnnMs: Int = 46,
    val stressLevel: String = "Bình thường",
    val stressScore: Int = 38,
    val sqiScore: Int = 95
)

data class ArrhythmiaEvent(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String = "14:32:10",
    val classId: Int = 2,
    val label: String = "Nhịp tim đập sớm (Lỡ nhịp)",
    val confidence: Float = 94.5f,
    val bpm: Int = 88,
    val waveformSnippet: List<Float> = emptyList()
)

fun getFriendlyDiagnosis(aamiClass: String, rawLabel: String = ""): Pair<String, String> {
    return when (aamiClass) {
        "N" -> {
            when {
                rawLabel.contains("chậm", ignoreCase = true) ->
                    "Nhịp tim chậm" to "Nhịp tim dưới 50 lần/phút. Thường gặp khi đang nghỉ ngơi sâu hoặc ở người có rèn luyện thể thao."
                rawLabel.contains("nhanh", ignoreCase = true) ->
                    "Nhịp tim nhanh" to "Nhịp tim trên 100 lần/phút. Bạn hãy ngồi nghỉ ngơi, uống nước và thở đều."
                rawLabel.contains("đơn lẻ", ignoreCase = true) ->
                    "Nhịp tim bình thường" to "Tim đập đều đặn, chỉ có 1-2 nhịp phụ nhỏ không đáng kể."
                else ->
                    "Nhịp tim bình thường" to "Tim đập đều đặn, không phát hiện dấu hiệu bất thường."
            }
        }
        "V" -> "Nhịp tim đập sớm (Lỡ nhịp)" to "Phát hiện nhịp tim co bóp sớm hơn bình thường (cảm giác hẫng một nhịp). Hãy ngồi nghỉ ngơi thư giãn và hít thở sâu."
        "S" -> "Nhịp tim nhanh bất thường" to "Phát hiện nhịp tim đập nhanh xuất phát sớm từ tâm nhĩ. Hãy ngồi nghỉ ngơi thư giãn."
        "F" -> "Nhịp tim hỗn hợp" to "Phát hiện nhịp tim phối hợp bất thường giữa các buồng tim."
        "Q" -> "Chưa xác định được nhịp" to "Tín hiệu tim chưa rõ ràng để xác định loại nhịp tim."
        "I" -> "Tín hiệu bị nhiễu" to "Tay bị rung hoặc mất tiếp xúc. Vui lòng giữ yên ngón tay và đo lại."
        else -> {
            if (rawLabel.contains("bình thường", ignoreCase = true) || rawLabel.contains("xoang", ignoreCase = true)) {
                "Nhịp tim bình thường" to "Tim đập đều đặn, khỏe mạnh."
            } else if (rawLabel.contains("ngoại tâm thu", ignoreCase = true)) {
                "Nhịp tim đập sớm (Lỡ nhịp)" to "Phát hiện nhịp tim co bóp sớm. Hãy ngồi nghỉ ngơi thư giãn."
            } else {
                "Cần theo dõi thêm" to "Phát hiện nhịp tim có dấu hiệu bất thường, hãy theo dõi thêm."
            }
        }
    }
}

data class DailyHeartSummary(
    val minBpm: Int = 58,
    val avgBpm: Int = 74,
    val maxBpm: Int = 126,
    val normalCount: Int = 72450,
    val pvcCount: Int = 184,
    val svebCount: Int = 92,
    val fusionCount: Int = 31,
    val unknownCount: Int = 15,
    val hrvRmssdMs: Int = 46,
    val hourlyBpmTrend: List<Pair<String, Int>> = listOf(
        "00h" to 62, "02h" to 58, "04h" to 60, "06h" to 68,
        "08h" to 82, "10h" to 76, "12h" to 79, "14h" to 85,
        "16h" to 78, "18h" to 92, "20h" to 75, "22h" to 67
    )
)

enum class ConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

data class DiscoveredWatchDevice(
    val id: String,
    val name: String,
    val isBonded: Boolean = true,
    val isWearOsNode: Boolean = true,
    val isConnected: Boolean = false
)

data class AiModelItem(
    val id: String,
    val name: String,
    val function: String,
    val fileName: String,
    val isDefault: Boolean = false
)

sealed class ModelTransferState {
    object Idle : ModelTransferState()
    data class Preparing(val modelName: String) : ModelTransferState()
    data class Transferring(
        val modelName: String,
        val progressPercent: Int,
        val currentChunk: Int,
        val totalChunks: Int,
        val bytesSent: Long,
        val totalBytes: Long
    ) : ModelTransferState()
    data class Installing(val modelName: String) : ModelTransferState()
    data class Success(val modelName: String, val message: String) : ModelTransferState()
    data class Error(val modelName: String, val error: String) : ModelTransferState()
}

val DEFAULT_AI_MODELS = listOf(
    AiModelItem(
        id = "ecg_1d_cnn",
        name = "ECG 1D-CNN (Mặc định)",
        function = "Chẩn đoán rối loạn nhịp tim",
        fileName = "ecg_1d_cnn.tflite",
        isDefault = true
    ),
    AiModelItem(
        id = "heart_rate_cnn",
        name = "Heart Rate CNN",
        function = "Đo và theo dõi nhịp tim liên tục",
        fileName = "heart_rate_cnn.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "ecg_tiny_cnn",
        name = "ECG Tiny-CNN",
        function = "Đo nhịp tim tiết kiệm pin",
        fileName = "ecg_tiny_cnn.tflite",
        isDefault = false
    )
)

