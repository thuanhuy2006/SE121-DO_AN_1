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
        function = "Đo ECG 30 giây",
        fileName = "ecg_1d_cnn.tflite",
        isDefault = true
    ),
    AiModelItem(
        id = "ecg_tiny_cnn",
        name = "ECG Tiny-CNN",
        function = "Đo ECG 30 giây, tiết kiệm pin",
        fileName = "ecg_tiny_cnn.tflite",
        isDefault = false
    ),
    AiModelItem(
        id = "quick_heart_rate",
        name = "Đo nhịp tim nhanh (PPG 5s)",
        function = "Chỉ đo nhịp tim, 5 giây",
        fileName = "",
        isDefault = false
    )
)
