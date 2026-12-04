package com.example.doan1.ml

/** Chuyển xác suất 5 lớp AAMI của một nhịp thành nhãn hiển thị. Ngưỡng PHẢI khớp ai_pipeline/device_rules.py. */
object BeatDecisionRules {

    private val labels = arrayOf(
        "Nhịp bình thường (N - Tham khảo)",
        "Nghi ngờ nhịp sớm trên thất (SVEB)",
        "Nghi ngờ ngoại tâm thu thất (PVC)",
        "Nghi ngờ nhịp hợp nhất (Fusion)",
        "Nhịp chưa xác định (Unknown)"
    )
    private val aamiClasses = arrayOf("N", "S", "V", "F", "Q")

    /** 1D-CNN chỉ nhìn một nhịp riêng lẻ nên phải đủ chắc mới báo bất thường */
    fun fromSingleBeat(probabilities: FloatArray, latencyMs: Long): EcgClassificationResult {
        val top = argmax(probabilities)
        val topProb = probabilities[top]
        val normalProb = probabilities[0]
        val classId = when {
            top == 4 && (topProb < 0.80f || normalProb >= 0.15f) -> 0
            top != 0 && (topProb < 0.60f || normalProb >= 0.30f) -> 0
            else -> top
        }
        return result(classId, probabilities, latencyMs)
    }

    /** Tầng 2 đã so nhịp với cả phiên đo nên lấy thẳng lớp có xác suất cao nhất */
    fun fromSessionContext(probabilities: FloatArray): EcgClassificationResult =
        result(argmax(probabilities), probabilities, latencyMs = 0L)

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in 1 until values.size) if (values[i] > values[best]) best = i
        return best
    }

    private fun result(classId: Int, probabilities: FloatArray, latencyMs: Long) = EcgClassificationResult(
        classId = classId,
        aamiClass = aamiClasses[classId],
        label = labels[classId],
        // P2-2: độ tin cậy phải là xác suất của chính lớp được báo (kể cả khi bị ép về N)
        confidence = (probabilities[classId] * 100f).coerceIn(0f, 99.9f),
        latencyMs = latencyMs,
        isNormal = classId == 0,
        probabilities = probabilities
    )
}
