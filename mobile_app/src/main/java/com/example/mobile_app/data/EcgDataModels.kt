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
    val isAfib: Boolean = false,
    val afibProbability: Float = 0.0f,
    val activeModelId: String = "ecg_1d_cnn",
    val activeModelName: String = "ECG 1D-CNN (Sàng lọc nhịp AAMI)"
)

data class AbnormalBeatMarker(
    val peakSampleIndex: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val classId: Int = 2,
    val aamiClass: String = "V",
    val confidence: Float = 0.0f,
    val label: String = "Gợi ý nhịp tim sớm",
    val beatSnippet: List<Float> = emptyList()
)

data class EcgSessionRecord(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String = "--:--:--",
    val dateFormatted: String = "--/--/----",
    val durationSeconds: Int = 30,
    val totalBeats: Int = 0,
    val avgBpm: Int = 0,
    val diagnosisLabel: String = "Nhịp xoang ổn định (Tham khảo)",
    val aamiClass: String = "N",
    val confidence: Float = 0.0f,
    val isNormal: Boolean = true,
    val isSimulated: Boolean = false,
    val probabilities: List<Float> = listOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f),
    val classDistribution: Map<String, Int> = emptyMap(),
    val sampleWaveformSnippet: List<Float> = emptyList(),
    val fullWaveform: List<Float> = emptyList(),
    val abnormalBeats: List<AbnormalBeatMarker> = emptyList(),
    val rmssdMs: Int = 0,
    val sdnnMs: Int = 0,
    val stressLevel: String = "Chưa đủ dữ liệu",
    val stressScore: Int = 0,
    val sqiScore: Int = 0,
    val isAfib: Boolean = false,
    val afibProbability: Float = 0.0f,
    val symptoms: List<String> = emptyList(),
    val activeModelId: String = "ecg_1d_cnn"
)

data class ArrhythmiaEvent(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String = "--:--:--",
    val classId: Int = 2,
    val label: String = "Gợi ý nhịp tim sớm (Tham khảo)",
    val confidence: Float = 0.0f,
    val bpm: Int = 0,
    val waveformSnippet: List<Float> = emptyList()
)

fun getFriendlyDiagnosis(aamiClass: String, rawLabel: String = ""): Pair<String, String> {
    return when (aamiClass) {
        "N" -> {
            when {
                rawLabel.contains("chậm", ignoreCase = true) ->
                    "Gợi ý nhịp tim chậm (Tham khảo)" to "Tần số tim ghi nhận dưới 50 lần/phút. Có thể gặp khi nghỉ ngơi sâu hoặc ở người tập luyện thể thao. Tham khảo ý kiến bác sĩ nếu có triệu chứng chóng mặt, mệt mỏi."
                rawLabel.contains("nhanh", ignoreCase = true) ->
                    "Gợi ý nhịp tim nhanh (Tham khảo)" to "Tần số tim ghi nhận trên 100 lần/phút. Hãy ngồi nghỉ ngơi, thở đều và tham khảo bác sĩ chuyên khoa nếu tình trạng kéo dài."
                rawLabel.contains("đơn lẻ", ignoreCase = true) || rawLabel.contains("nhịp phụ", ignoreCase = true) ->
                    "Nhịp xoang ổn định (Có nhịp phụ đơn lẻ)" to "Đa số nhịp tim đều đặn thuộc nhóm N (AAMI), có ghi nhận 1–2 nhịp phụ rải rác. Kết quả chỉ mang tính chất tham khảo kỹ thuật."
                else ->
                    "Nhịp xoang ổn định (Nhóm N - Tham khảo)" to "Hình thái sóng Q-R-S-T ổn định theo phân nhóm AAMI N trên đạo trình Lead I. Kết quả mang tính tham khảo sàng lọc, không thay thế chẩn đoán lâm sàng."
            }
        }
        "V" -> "Gợi ý nhịp sớm thất (Nhóm V - Tham khảo)" to "Ghi nhận hình thái sóng gợi ý nhịp co bóp thất sớm (PVC) theo phân nhóm AAMI. Đây là kết quả sàng lọc kỹ thuật trên 1 đạo trình, hãy nghỉ ngơi và tham vấn bác sĩ tim mạch."
        "S" -> "Gợi ý nhịp sớm trên thất (Nhóm S - Tham khảo)" to "Ghi nhận hình thái sóng gợi ý nhịp sớm trên thất (SVEB) theo phân nhóm AAMI. Kết quả chỉ mang tính tham khảo sàng lọc, nên theo dõi thêm và hỏi ý kiến bác sĩ."
        "F" -> "Gợi ý nhịp hợp nhất (Nhóm F - Tham khảo)" to "Ghi nhận dạng sóng giao thoa (Fusion) theo phân nhóm AAMI. Vui lòng giữ yên tư thế khi đo hoặc tham khảo ý kiến chuyên môn."
        "Q" -> "Nhịp chưa phân loại rõ (Nhóm Q)" to "Hình thái tín hiệu chưa khớp rõ với các mẫu chuẩn AAMI. Hãy giữ yên cổ tay và thử đo lại."
        "I" -> "Không thể kết luận (Tín hiệu nhiễu)" to "Tín hiệu bị nhiễu cử động hoặc chưa đủ nhịp QRS rõ ràng. Vui lòng đặt tay lên mặt phẳng, giữ yên ngón tay và đo lại."
        else -> {
            if (rawLabel.contains("Không thể kết luận", ignoreCase = true) || rawLabel.contains("nhiễu", ignoreCase = true)) {
                "Không thể kết luận (Tín hiệu nhiễu)" to "Tín hiệu chưa đủ rõ để phân tích. Vui lòng giữ yên ngón tay và đo lại."
            } else if (rawLabel.contains("bình thường", ignoreCase = true) || rawLabel.contains("xoang", ignoreCase = true)) {
                "Nhịp xoang ổn định (Tham khảo)" to "Hình thái sóng ổn định theo phân nhóm AAMI N. Kết quả chỉ mang tính tham khảo kỹ thuật."
            } else if (rawLabel.contains("ngoại tâm thu", ignoreCase = true) || rawLabel.contains("nhịp sớm", ignoreCase = true)) {
                "Gợi ý nhịp tim sớm (Tham khảo)" to "Ghi nhận dấu hiệu nhịp co bóp sớm trên đạo trình Lead I. Hãy nghỉ ngơi và tham khảo ý kiến bác sĩ."
            } else {
                "Gợi ý theo dõi thêm (Tham khảo)" to "Ghi nhận dao động hình thái nhịp trên Lead I. Kết quả chỉ mang tính tham khảo sàng lọc."
            }
        }
    }
}

data class DailyHeartSummary(
    val minBpm: Int = 0,
    val avgBpm: Int = 0,
    val maxBpm: Int = 0,
    val restingBpm: Int = 0,
    val totalBeatsToday: Int = 0,
    val normalRatioPercent: Float = 100f,
    val normalCount: Int = 0,
    val pvcCount: Int = 0,
    val svebCount: Int = 0,
    val fusionCount: Int = 0,
    val unknownCount: Int = 0,
    val afibEpisodeCount: Int = 0,
    val hrvRmssdMs: Int = 0,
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
        function = "Sàng lọc 5 nhóm nhịp tim chuẩn AAMI (Lead I)",
        fileName = "ecg_1d_cnn.tflite",
        isDefault = true
    ),
    AiModelItem(
        id = "heart_rate_cnn",
        name = "Heart Rate CNN",
        function = "Phân tích tần số nhịp & dao động xung nhịp",
        fileName = "heart_rate_cnn.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "ecg_tiny_cnn",
        name = "ECG Tiny-CNN",
        function = "Sàng lọc nhịp tim siêu nhẹ tiết kiệm pin",
        fileName = "ecg_tiny_cnn.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "ecg_sqi",
        name = "ECG SQI (Chất lượng sóng)",
        function = "Đánh giá chất lượng tín hiệu & chống nhiễu rung tay",
        fileName = "ecg_sqi.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "quick_heart_rate",
        name = "Đo nhịp tim nhanh (Quick BPM)",
        function = "Đo nhịp tim tức thì khi vận động/chạy bộ (Thấp - Vừa - Cao)",
        fileName = "quick_heart_rate.tflite",
        isDefault = false
    )
)
