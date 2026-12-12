package com.example.mobile_app.data

data class AiDiagnosticResult(
    val classId: Int = 0,
    val aamiCategory: String = "I",
    val label: String = "Chưa có kết quả",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = false,
    val probabilities: List<Float> = emptyList(),
    val totalBeatsAnalyzed: Int = 0
)

data class LiveEcgPacket(
    val timestamp: Long = System.currentTimeMillis(),
    val bpm: Int = 0,
    val accuracy: Int = 0,
    val isMeasuring: Boolean = false,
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
    val activeModelName: String = "ECG 1D-CNN (Mặc định)"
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
    // Mặc định là "chưa kết luận": thiếu dữ liệu thì không được hiện thành "bình thường"
    val diagnosisLabel: String = "Không xác định",
    val aamiClass: String = "I",
    val confidence: Float = 0.0f,
    val isNormal: Boolean = false,
    val probabilities: List<Float> = emptyList(),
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
    /** false khi không đủ khoảng R-R để đánh giá rung nhĩ; lúc đó isAfib = false KHÔNG có nghĩa là âm tính */
    val afibValid: Boolean = false,
    val symptoms: List<String> = emptyList(),
    val activeModelId: String = "ecg_1d_cnn",
    val waveformSampleRateHz: Int = 180,
    /** true: fullWaveform là mV; false: bản cũ đã nén về 0..1. Dùng waveformMillivolts() để đọc. */
    val isWaveformInMillivolts: Boolean = false,
    /** Không kết luận vì sóng nhiễu hoặc yếu, đo lại đúng cách có thể có kết quả (khác lỗi mô hình) */
    val isPoorSignal: Boolean = false,
    /** Có kết luận nhưng độ tin cậy thấp (dưới 25 giây sóng sạch hoặc nhiều nhiễu); false với bản đồng hồ cũ */
    val isLowConfidence: Boolean = false,
    /** Giải thích và lời khuyên do đồng hồ viết cho chính phiên này; rỗng với bản đồng hồ cũ */
    val resultSummary: String = "",
    val resultAdvice: String = "",
    /** Mức nhiễu từng giây do đồng hồ đo; null với bản đồng hồ cũ */
    val noise: SessionNoiseReport? = null
)

/**
 * Mức nhiễu từng giây của một phiên, đúng như đồng hồ đã dùng để bỏ đoạn nhiễu. Dùng để hiệu chỉnh ngưỡng bằng số đo
 * của chính đồng hồ (sóng 120 Hz lưu ở điện thoại không đo lại được nhiễu trên 60 Hz).
 */
data class SessionNoiseReport(
    /** Ngưỡng run cơ: độ lệch chuẩn phần sóng nhanh hơn ~18 Hz chia biên độ QRS trung vị */
    val tremorLimit: Float,
    /** Ngưỡng trôi nền: độ trôi trong ±1,5 giây chia biên độ QRS ở gần */
    val driftLimit: Float,
    val settlingSeconds: Int,
    val tremorPerSecond: List<Float>,
    val driftPerSecond: List<Float>
)

fun getFriendlyDiagnosis(aamiClass: String, rawLabel: String = ""): Pair<String, String> {
    return when (aamiClass) {
        "N" -> {
            when {
                rawLabel.contains("chậm", ignoreCase = true) ->
                    "Gợi ý nhịp tim chậm" to "Tần số tim ghi nhận dưới 50 lần/phút. Có thể gặp khi nghỉ ngơi sâu hoặc ở người tập luyện thể thao. Tham khảo ý kiến bác sĩ nếu có triệu chứng chóng mặt, mệt mỏi."
                rawLabel.contains("nhanh", ignoreCase = true) ->
                    "Gợi ý nhịp tim nhanh" to "Tần số tim ghi nhận trên 100 lần/phút. Hãy ngồi nghỉ ngơi, thở đều và tham khảo bác sĩ chuyên khoa nếu tình trạng kéo dài."
                rawLabel.contains("đơn lẻ", ignoreCase = true) || rawLabel.contains("nhịp phụ", ignoreCase = true) ->
                    "Nhịp xoang ổn định (Có nhịp phụ đơn lẻ)" to "Đa số nhịp tim đều đặn thuộc nhóm N (AAMI), có ghi nhận 1–2 nhịp phụ rải rác."
                else ->
                    "Nhịp xoang ổn định (Nhóm N)" to "Hình thái sóng Q-R-S-T ổn định theo phân nhóm AAMI N trên đạo trình Lead I."
            }
        }
        "V" -> "Gợi ý nhịp sớm thất (Nhóm V)" to "Ghi nhận hình thái sóng gợi ý nhịp co bóp thất sớm (PVC) theo phân nhóm AAMI. Hãy nghỉ ngơi và tham vấn bác sĩ tim mạch."
        "S" -> "Gợi ý nhịp sớm trên thất (Nhóm S)" to "Ghi nhận hình thái sóng gợi ý nhịp sớm trên thất (SVEB) theo phân nhóm AAMI. Nên theo dõi thêm và hỏi ý kiến bác sĩ."
        "F" -> "Gợi ý nhịp hợp nhất (Nhóm F)" to "Ghi nhận dạng sóng giao thoa (Fusion) theo phân nhóm AAMI. Vui lòng giữ yên tư thế khi đo hoặc tham khảo ý kiến chuyên môn."
        "Q" -> "Nhịp chưa phân loại rõ (Nhóm Q)" to "Hình thái tín hiệu chưa khớp rõ với các mẫu chuẩn AAMI. Hãy giữ yên cổ tay và thử đo lại."
        "AF" -> "Dấu hiệu nghi ngờ Rung nhĩ (AFib)" to "Phát hiện nhịp tim không đều hoàn toàn từ phân tích biến thiên khoảng R-R trong 30 giây. Kết quả chỉ mang tính sàng lọc tham khảo; vui lòng nghỉ ngơi và tham khảo ý kiến bác sĩ chuyên khoa tim mạch."
        "I" -> if (rawLabel.contains("Tín hiệu kém", ignoreCase = true)) {
            "Tín hiệu kém, cần đo lại" to "Sóng bị nhiễu hoặc quá yếu nên chưa đủ đoạn rõ để phân tích. Thả lỏng tay, tựa cẳng tay lên bàn, giữ yên lực chạm ngón tay và đo lại."
        } else {
            "Không thể kết luận" to "Chưa phân loại được phiên đo này. Hãy đo lại; nếu vẫn vậy, khôi phục mô hình mặc định trên điện thoại."
        }
        else -> {
            if (rawLabel.contains("Không thể kết luận", ignoreCase = true) || rawLabel.contains("nhiễu", ignoreCase = true)) {
                "Không thể kết luận (Tín hiệu nhiễu)" to "Tín hiệu chưa đủ rõ để phân tích. Vui lòng giữ yên ngón tay và đo lại."
            } else if (rawLabel.contains("bình thường", ignoreCase = true) || rawLabel.contains("xoang", ignoreCase = true)) {
                "Nhịp xoang ổn định" to "Hình thái sóng ổn định theo phân nhóm AAMI N."
            } else if (rawLabel.contains("ngoại tâm thu", ignoreCase = true) || rawLabel.contains("nhịp sớm", ignoreCase = true)) {
                "Gợi ý nhịp tim sớm" to "Ghi nhận dấu hiệu nhịp co bóp sớm trên đạo trình Lead I. Hãy nghỉ ngơi và tham khảo ý kiến bác sĩ."
            } else {
                "Gợi ý theo dõi thêm" to "Ghi nhận dao động hình thái nhịp trên Lead I."
            }
        }
    }
}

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
        function = "Đo ECG, sàng lọc 5 lớp nhịp tim AAMI",
        fileName = "ecg_1d_cnn.tflite",
        isDefault = true
    ),
    AiModelItem(
        id = "ecg_tiny_cnn",
        name = "ECG Tiny-CNN",
        function = "Đo ECG, sàng lọc 5 lớp nhịp tim AAMI (Bản nén tối ưu pin)",
        fileName = "ecg_tiny_cnn.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "quick_heart_rate",
        name = "Đo nhịp tim nhanh (PPG 5s)",
        function = "Đo nhịp tim nhanh 5 giây bằng cảm biến quang học PPG",
        fileName = "",
        isDefault = false
    )
)
