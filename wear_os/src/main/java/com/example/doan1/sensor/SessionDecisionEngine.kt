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
    val noiseRatio: Float,
    val sqiScore: Int,
    val afibResult: AfibResult,
    /** Số nhịp không có suy luận hợp lệ (model chưa nạp / lỗi runtime). */
    val invalidBeatCount: Int = 0
)

/**
 * Pure decision engine producing the 30-second ECG session screening summary
 * from per-beat 1D-CNN AAMI counts, signal quality index (SQI), heart rate, and AFib R-R inference.
 */
object SessionDecisionEngine {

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

        val svebCount = classCounts.getOrElse(1) { 0 }
        val pvcCount = classCounts.getOrElse(2) { 0 }
        val fusionCount = classCounts.getOrElse(3) { 0 }
        val unknownCount = classCounts.getOrElse(4) { 0 }

        val finalClassId: Int
        val finalAami: String
        val finalLabel: String
        val isNormalSession: Boolean
        val simpleDesc: String
        val advice: String

        val ectopicRatio = if (evaluatedCount > 0) (pvcCount + svebCount).toFloat() / evaluatedCount else 0f

        val invalidRatio = if (evaluatedCount > 0) input.invalidBeatCount.toFloat() / evaluatedCount else 0f

        if (evaluatedCount > 0 && invalidRatio > 0.20f) {
            // Fail-safe: không có suy luận thật thì KHÔNG được kết luận "bình thường"
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Mô hình AI chưa sẵn sàng hoặc gặp lỗi nên chưa phân tích được ${input.invalidBeatCount}/$evaluatedCount nhịp."
            advice = "Khởi động lại ứng dụng hoặc khôi phục mô hình mặc định trên điện thoại, sau đó đo lại."
            isNormalSession = false
        } else if (evaluatedCount < 5 || input.noiseRatio >= 0.35f || input.sqiScore < 45) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = if (input.noiseRatio >= 0.35f || input.sqiScore < 45)
                "Tín hiệu bị nhiễu do cử động hoặc rung tay trong quá trình đo (Độ sạch tín hiệu SQI: ${input.sqiScore}%)."
            else
                "Chưa trích xuất đủ nhịp QRS rõ ràng do tiếp xúc điện cực kém."
            advice = "Tựa cẳng tay lên bàn phẳng, giữ ngón tay yên trên nút Home và thử đo lại."
            isNormalSession = false
        } else if (input.avgBpm < 30) {
            // P2-3: 0 BPM (không tính được R-R) hoặc < 30 BPM không thể coi là nhịp xoang bình thường
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = if (input.avgBpm <= 0)
                "Không tính được nhịp tim từ khoảng R-R trong phiên đo."
            else
                "Nhịp tim đo được ${input.avgBpm} BPM thấp bất thường, có thể do bỏ sót phức hợp QRS."
            advice = "Giữ ngón tay yên trên nút Home và đo lại. Nếu nhịp chậm kèm chóng mặt hoặc ngất, hãy đi khám ngay."
            isNormalSession = false
        } else if (input.afibResult.isValid && input.afibResult.isAfib && ectopicRatio < 0.30f) {
            finalClassId = 0
            finalAami = "AF"
            finalLabel = "Nghi ngờ Rung nhĩ"
            simpleDesc = "Phát hiện nhịp tim không đều hoàn toàn (khoảng cách R-R biến thiên hỗn loạn, độ tin cậy " +
                String.format(Locale.US, "%.1f", input.afibResult.probability * 100f) + "%)."
            advice = "Dấu hiệu nghi rung nhĩ (AFib) chỉ mang tính sàng lọc tham khảo, không khẳng định bệnh lý. Bạn nên nghỉ ngơi và đi khám chuyên khoa tim mạch."
            isNormalSession = false
        } else if (pvcCount >= 3 || (evaluatedCount >= 10 && pvcCount.toFloat() / evaluatedCount >= 0.10f)) {
            finalClassId = 2
            finalAami = "V"
            finalLabel = "Ngoại tâm thu thất"
            simpleDesc = "Ghi nhận $pvcCount/$evaluatedCount nhịp có hình thái gợi ý ngoại tâm thu thất (PVC)."
            advice = "Kết quả chỉ mang tính sàng lọc tham khảo. Nên nghỉ ngơi và tham vấn bác sĩ chuyên khoa tim mạch."
            isNormalSession = false
        } else if (svebCount >= 3 || (evaluatedCount >= 10 && svebCount.toFloat() / evaluatedCount >= 0.10f)) {
            finalClassId = 1
            finalAami = "S"
            finalLabel = "Ngoại tâm thu trên thất"
            simpleDesc = "Ghi nhận $svebCount/$evaluatedCount nhịp có hình thái gợi ý nhịp sớm trên thất (SVEB)."
            advice = "Kết quả chỉ mang tính sàng lọc tham khảo. Hãy nghỉ ngơi thư giãn và tham khảo ý kiến bác sĩ nếu cần."
            isNormalSession = false
        } else if (fusionCount >= 3) {
            finalClassId = 3
            finalAami = "F"
            finalLabel = "Nhịp hợp nhất"
            simpleDesc = "Ghi nhận $fusionCount/$evaluatedCount nhịp có dạng sóng giao thoa (Fusion)."
            advice = "Kết quả mang tính tham khảo kỹ thuật. Giữ yên tư thế và đo lại hoặc hỏi ý kiến bác sĩ."
            isNormalSession = false
        } else if (unknownCount.toFloat() / evaluatedCount >= 0.50f) {
            finalClassId = 0
            finalAami = "I"
            finalLabel = "Không thể kết luận"
            simpleDesc = "Hơn 50% số nhịp bị biến dạng hoặc không rõ phức hợp QRS chuẩn."
            advice = "Vui lòng làm sạch ngón tay, tựa tay lên mặt phẳng và thử đo lại."
            isNormalSession = false
        } else if (input.avgBpm in 30..49) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim chậm"
            simpleDesc = "Nhịp tim trung bình ${input.avgBpm} BPM thấp hơn mức sinh lý thông thường khi nghỉ ngơi (< 50 BPM)."
            advice = "Nếu bạn không phải vận động viên thể thao và cảm thấy mệt mỏi, hãy tham khảo ý kiến bác sĩ."
            isNormalSession = false
        } else if (input.avgBpm > 100) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp tim nhanh"
            simpleDesc = "Nhịp tim trung bình ${input.avgBpm} BPM cao hơn mức bình thường khi nghỉ ngơi (> 100 BPM)."
            advice = "Hãy ngồi thư giãn, hít thở sâu và đo lại sau vài phút nghỉ ngơi."
            isNormalSession = false
        } else if (pvcCount in 1..2) {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang (Vài nhịp phụ đơn lẻ)"
            simpleDesc = "Đa số nhịp đều đặn thuộc nhóm N, ghi nhận $pvcCount nhịp sớm rải rác (Tham khảo)."
            advice = "Kết quả sàng lọc tham khảo trên đạo trình Lead I, không thay thế chẩn đoán y khoa."
            isNormalSession = true
        } else {
            finalClassId = 0
            finalAami = "N"
            finalLabel = "Nhịp xoang bình thường"
            simpleDesc = "Hình thái phức hợp QRS ổn định trong 30 giây đo theo phân loại AAMI."
            advice = "Kết quả chỉ mang tính tham khảo sàng lọc, không thay thế thiết bị điện tim y tế 12 đạo trình."
            isNormalSession = true
        }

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
            simpleDescription = simpleDesc,
            adviceText = advice
        )
    }
}
