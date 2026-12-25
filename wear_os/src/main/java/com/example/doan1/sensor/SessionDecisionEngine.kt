package com.example.doan1.sensor

import com.example.doan1.ml.AfibResult
import com.example.doan1.ml.EcgClassificationResult
import java.util.Locale

data class SessionDecisionInput(
    val evaluatedCount: Int,
    val classCounts: IntArray,
    val probSums: FloatArray,
    val confidenceSum: Float,
    val totalLatencyMs: Long,
    val avgBpm: Int,
    /** Tính trên các khoảng R-R không kề nhịp ngoại tâm thu (AfibFeatureExtractor.extractFeaturesWithoutEctopy) */
    val afibResult: AfibResult,
    /** Số nhịp không có suy luận hợp lệ (model chưa nạp / lỗi runtime). */
    val invalidBeatCount: Int = 0,
    /** Số giây sóng không bị trôi nền (NoiseMap.cleanSeconds); các nhịp trong đoạn nhiễu đã bị bỏ trước đó */
    val cleanSeconds: Float = 30f,
    /** Số giây sóng đã ghi (30 tới 60) */
    val recordedSeconds: Float = 30f,
    /** Số giây bị run cơ (NoiseMap.tremorSeconds), để khuyên đúng cách khắc phục */
    val tremorSeconds: Float = 0f
)

/**
 * Pure decision engine producing the 30-second ECG session screening summary
 * from per-beat 1D-CNN AAMI counts, seconds of clean signal, heart rate, and AFib R-R inference.
 */
object SessionDecisionEngine {
    /** Từ chừng này giây sóng sạch trở lên thì kết quả có độ tin cậy cao; ít hơn thì vẫn ra kết quả nhưng độ tin cậy thấp */
    const val MIN_CLEAN_SECONDS_FOR_NORMAL = 25f
    /** Mục tiêu tối thiểu khi đo thêm và khi nhấc tay giữa chừng (MeasurementSessionRules) */
    const val MIN_CLEAN_SECONDS = 20f
    /** Dưới chừng này giây sóng sạch thì quá ít để phân tích: báo tín hiệu kém, đo lại */
    const val MIN_CLEAN_SECONDS_FOR_RESULT = 10f

    const val POOR_SIGNAL_LABEL = "Tín hiệu kém"
    const val LOW_CONFIDENCE_NOTE = "Độ tin cậy thấp"
    private const val MIN_SKIPPED_SECONDS_TO_MENTION = 5

    private const val STEADY_FINGER_ADVICE =
        "Tựa cẳng tay lên bàn, đặt ngón tay nhẹ và giữ nguyên lực chạm trên nút Home. Siết dây vừa khít, lau khô tay và mặt sau đồng hồ, rồi đo lại."
    private const val RELAX_ARM_ADVICE =
        "Thả lỏng tay, tựa cả hai cẳng tay lên bàn, ngồi yên và không nói chuyện khi đo. Lau khô tay và mặt sau đồng hồ, tránh xa bộ sạc và thiết bị đang cắm điện, rồi đo lại."

    private fun isTremorMostly(input: SessionDecisionInput) =
        input.tremorSeconds > 0f && 2 * input.tremorSeconds >= input.recordedSeconds - input.cleanSeconds

    private fun notEnoughCleanSignal(input: SessionDecisionInput) =
        "Chỉ có ${input.cleanSeconds.toInt()} giây sóng đủ rõ để phân tích, phần còn lại bị " +
            if (isTremorMostly(input)) "nhiễu do run tay (cơ tay đang căng)." else "trôi do ngón tay chưa tiếp xúc vững."

    private fun cleanSignalAdvice(input: SessionDecisionInput) =
        if (isTremorMostly(input)) RELAX_ARM_ADVICE else STEADY_FINGER_ADVICE

    /** Cùng lời nhắc với lúc đang đo, để người đo nhận ra ngay */
    private fun shortTip(input: SessionDecisionInput) =
        MeasurementSessionRules.signalHint(if (isTremorMostly(input)) SignalProblem.TREMOR else SignalProblem.DRIFT)

    fun evaluateSession(input: SessionDecisionInput): EcgClassificationResult {
        val evaluatedCount = input.evaluatedCount
        val classCounts = input.classCounts
        val avgProbs = FloatArray(5)
        if (evaluatedCount > 0) {
            for (i in 0 until 5) {
                avgProbs[i] = input.probSums.getOrElse(i) { 0f } / evaluatedCount
            }
        } else {
            avgProbs[0] = 1.0f
        }

        val pvcCount = classCounts.getOrElse(2) { 0 }
        val unknownCount = classCounts.getOrElse(4) { 0 }

        val finalClassId: Int
        val finalAami: String
        val finalLabel: String
        val isNormalSession: Boolean
        val simpleDesc: String
        val baseAdvice: String

        val invalidRatio = if (evaluatedCount > 0) input.invalidBeatCount.toFloat() / evaluatedCount else 0f
        var isPoorSignal = false

        if (evaluatedCount > 0 && invalidRatio > 0.20f) {
            // Fail-safe: không có suy luận thật thì KHÔNG được kết luận "bình thường"
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Mô hình AI chưa sẵn sàng hoặc gặp lỗi nên chưa phân tích được ${input.invalidBeatCount}/$evaluatedCount nhịp."
            baseAdvice = "Khởi động lại ứng dụng hoặc khôi phục mô hình mặc định trên điện thoại, sau đó đo lại."
            isNormalSession = false
        } else if (input.cleanSeconds < MIN_CLEAN_SECONDS_FOR_RESULT) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = POOR_SIGNAL_LABEL
            simpleDesc = notEnoughCleanSignal(input)
            baseAdvice = cleanSignalAdvice(input)
            isNormalSession = false
            isPoorSignal = true
        } else if (evaluatedCount < 5) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = POOR_SIGNAL_LABEL
            isPoorSignal = true
            simpleDesc = "Chưa trích xuất đủ nhịp QRS rõ ràng do tiếp xúc điện cực kém."
            baseAdvice = "Tựa cẳng tay lên bàn phẳng, giữ ngón tay yên trên nút Home và thử đo lại."
            isNormalSession = false
        } else if (input.avgBpm < 30) {
            // P2-3: 0 BPM (không tính được R-R) hoặc < 30 BPM không thể coi là nhịp xoang bình thường
            finalClassId = 0
            finalAami = "I"
            finalLabel = POOR_SIGNAL_LABEL
            isPoorSignal = true
            simpleDesc = if (input.avgBpm <= 0)
                "Không tính được nhịp tim từ khoảng R-R trong phiên đo."
            else
                "Nhịp tim đo được ${input.avgBpm} BPM thấp bất thường, có thể do bỏ sót phức hợp QRS."
            baseAdvice = "Giữ ngón tay yên trên nút Home và đo lại. Nếu nhịp chậm kèm chóng mặt hoặc ngất, hãy đi khám ngay."
            isNormalSession = false
        } else if (input.afibResult.isValid && input.afibResult.isAfib) {
            finalClassId = 0
            finalAami = "AF"
            finalLabel = "Nghi ngờ Rung nhĩ"
            simpleDesc = "Phát hiện nhịp tim không đều hoàn toàn (khoảng cách R-R biến thiên hỗn loạn, độ tin cậy " +
                String.format(Locale.US, "%.1f", input.afibResult.probability * 100f) + "%)." +
                if (pvcCount >= 3) " Kèm $pvcCount/$evaluatedCount nhịp gợi ý ngoại tâm thu thất (PVC)." else ""
            baseAdvice = "Dấu hiệu nghi rung nhĩ (AFib) chỉ mang tính sàng lọc tham khảo, không khẳng định bệnh lý. Bạn nên nghỉ ngơi và đi khám chuyên khoa tim mạch."
            isNormalSession = false
        } else if (pvcCount >= 3 || (evaluatedCount >= 10 && pvcCount.toFloat() / evaluatedCount >= 0.10f)) {
            finalClassId = 2
            finalAami = "V"
            finalLabel = "Ngoại tâm thu thất"
            simpleDesc = "Ghi nhận $pvcCount/$evaluatedCount nhịp có hình thái gợi ý ngoại tâm thu thất (PVC)."
            baseAdvice = "Kết quả chỉ mang tính sàng lọc tham khảo. Nên nghỉ ngơi và tham vấn bác sĩ chuyên khoa tim mạch."
            isNormalSession = false
        } else if (unknownCount.toFloat() / evaluatedCount >= 0.50f) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Hơn 50% số nhịp bị biến dạng hoặc không rõ phức hợp QRS chuẩn."
            baseAdvice = "Vui lòng làm sạch ngón tay, tựa tay lên mặt phẳng và thử đo lại."
            isNormalSession = false
        } else if (input.avgBpm in 30..49) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim chậm"
            simpleDesc = "Nhịp tim trung bình ${input.avgBpm} BPM thấp hơn mức sinh lý thông thường khi nghỉ ngơi (< 50 BPM)."
            baseAdvice = "Nếu bạn không phải vận động viên thể thao và cảm thấy mệt mỏi, hãy tham khảo ý kiến bác sĩ."
            isNormalSession = false
        } else if (input.avgBpm > 100) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim nhanh"
            simpleDesc = "Nhịp tim trung bình ${input.avgBpm} BPM cao hơn mức bình thường khi nghỉ ngơi (> 100 BPM)."
            baseAdvice = "Hãy ngồi thư giãn, hít thở sâu và đo lại sau vài phút nghỉ ngơi."
            isNormalSession = false
        } else if (pvcCount > 0) {
            // Nhịp S và F không được nêu thành kết luận: model chưa đủ chính xác (DS2 Se_S 12.98%, PPV_S 21.64%),
            // số đếm của chúng vẫn gửi sang điện thoại để tham khảo
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang (Vài nhịp phụ đơn lẻ)"
            simpleDesc = "Đa số nhịp đều đặn thuộc nhóm N, ghi nhận $pvcCount nhịp sớm thất rải rác (Tham khảo)."
            baseAdvice = "Kết quả sàng lọc tham khảo trên đạo trình Lead I, không thay thế chẩn đoán y khoa."
            isNormalSession = true
        } else {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang bình thường"
            simpleDesc = "Hình thái phức hợp QRS ổn định trong ${input.cleanSeconds.toInt()} giây sóng sạch theo phân loại AAMI."
            baseAdvice = "Kết quả chỉ mang tính tham khảo sàng lọc, không thay thế thiết bị điện tim y tế 12 đạo trình."
            isNormalSession = true
        }

        // Kết luận "N" khi đã bỏ một đoạn nhiễu: phải nói rõ, vì nhịp bất thường nằm trong đoạn đó không được xét
        val skippedSeconds = (input.recordedSeconds - input.cleanSeconds).toInt()
        val withSkipNote = if (finalAami == "N" && skippedSeconds >= MIN_SKIPPED_SECONDS_TO_MENTION) {
            "$simpleDesc Đã bỏ qua $skippedSeconds giây sóng nhiễu; nhịp bất thường nếu có trong đoạn đó không được xét."
        } else {
            simpleDesc
        }

        // Chỉ xét số giây sóng sạch: nhịp trong đoạn nhiễu đã bị bỏ trước đó. Không chấm trên sóng thô, vì điện lưới 1-3 mV
        // làm sóng thô nhiều gai dù bộ lọc loại sạch. DS1 ghép điện lưới thật: báo nhầm nhịp thất 6,5% -> 7,0%, rung nhĩ 4,7% -> 6,3%.
        val isLowConfidence = !isPoorSignal && finalAami != "I" && input.cleanSeconds < MIN_CLEAN_SECONDS_FOR_NORMAL
        val description = if (isLowConfidence) "$withSkipNote $LOW_CONFIDENCE_NOTE: ${notEnoughCleanSignal(input)}" else withSkipNote
        val advice = if (isLowConfidence) "$baseAdvice ${cleanSignalAdvice(input)}" else baseAdvice

        val avgConf = if (evaluatedCount > 0) (input.confidenceSum / evaluatedCount).coerceIn(0f, 99.5f) else 0.0f
        val avgLatency = if (evaluatedCount > 0) input.totalLatencyMs / evaluatedCount else 0L

        return EcgClassificationResult(
            classId = finalClassId,
            aamiClass = finalAami,
            label = finalLabel,
            confidence = avgConf,
            latencyMs = avgLatency,
            isNormal = isNormalSession,
            probabilities = avgProbs,
            simpleDescription = description,
            adviceText = advice,
            isPoorSignal = isPoorSignal,
            shortTip = if (isPoorSignal) shortTip(input) else "",
            isLowConfidence = isLowConfidence
        )
    }
}
