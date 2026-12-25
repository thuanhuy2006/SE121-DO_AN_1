package com.example.mobile_app.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class SummaryTone { GOOD, CAUTION, ALERT }

/**
 * Phần người dùng cần đọc của một phiên đo, dùng chung cho trang chủ, lịch sử, báo cáo và thông báo: một kết luận, một câu
 * giải thích và chỉ những điều đáng chú ý. Số liệu kỹ thuật nằm trong mục thu gọn của báo cáo.
 */
data class SessionSummary(
    val title: String,
    val message: String,
    val tone: SummaryTone,
    /** null khi không có số đo đáng tin (sóng kém hoặc không tính được) */
    val bpm: Int?,
    /** Rỗng khi không có gì cần lưu ý */
    val highlights: List<String> = emptyList()
)

const val RESULT_DISCLAIMER = "Chỉ để tham khảo, không thay chẩn đoán của bác sĩ."

/** Lúc đo, viết theo cách dễ nhận ra nhất: "Hôm nay, 19:34", "Hôm qua, 09:15", "22/12, 10:42" */
fun EcgSessionRecord.measuredAtText(nowMs: Long = System.currentTimeMillis()): String {
    val format = SimpleDateFormat("dd/MM/yyyy", Locale.US)
    val today = format.format(Date(nowMs))
    val yesterday = format.format(Calendar.getInstance().apply { timeInMillis = nowMs; add(Calendar.DAY_OF_YEAR, -1) }.time)
    val day = when {
        dateFormatted == today -> "Hôm nay"
        dateFormatted == yesterday -> "Hôm qua"
        dateFormatted.takeLast(4) == today.takeLast(4) -> dateFormatted.take(5)
        else -> dateFormatted
    }
    return "$day, ${timeFormatted.take(5)}"
}

/** Số giây trong câu "Đã bỏ qua 8 giây sóng nhiễu…" mà đồng hồ ghi vào kết luận (SessionDecisionEngine) */
private val SKIPPED_SECONDS = Regex("Đã bỏ qua (\\d+) giây")

fun EcgSessionRecord.summary(): SessionSummary {
    if (activeModelId == "quick_heart_rate") return quickHeartRateSummary()
    if (isInconclusive) return inconclusiveSummary()

    val ventricularBeats = classDistribution["V"] ?: reportedAbnormalBeats().size
    val (title, message) = when {
        // Xét rung nhĩ trước nhãn: phiên bản cũ có thể gửi nhãn N kèm cờ rung nhĩ
        afibAssessment() == AfibAssessment.SUSPECTED || aamiClass == "AF" ->
            "Nghi ngờ rung nhĩ" to "Nhịp tim không đều. Nên nghỉ ngơi, đo lại và đi khám tim mạch."
        aamiClass == "V" -> "Ngoại tâm thu thất" to "Có nhịp thất đập sớm. Nên hỏi bác sĩ tim mạch."
        aamiClass == "N" && diagnosisLabel.contains("chậm", ignoreCase = true) ->
            "Nhịp tim chậm" to "Dưới 50 nhịp/phút. Hỏi bác sĩ nếu bạn thấy chóng mặt, mệt."
        aamiClass == "N" && diagnosisLabel.contains("nhanh", ignoreCase = true) ->
            "Nhịp tim nhanh" to "Trên 100 nhịp/phút. Ngồi nghỉ vài phút rồi đo lại."
        outcome() == SessionOutcome.NORMAL && ventricularBeats > 0 ->
            "Nhịp tim bình thường" to "Nhịp tim đều, chỉ có vài nhịp đập sớm lẻ tẻ."
        outcome() == SessionOutcome.NORMAL -> "Nhịp tim bình thường" to "Không thấy dấu hiệu bất thường trong lần đo này."
        // Nhãn S, F, Q chỉ còn ở phiên do bản đồng hồ cũ gửi
        else -> "Nhịp chưa phân loại rõ" to "Hãy giữ yên tay và đo lại."
    }
    return SessionSummary(
        title = title,
        message = message,
        tone = if (outcome() == SessionOutcome.NORMAL) SummaryTone.GOOD else SummaryTone.ALERT,
        bpm = avgBpm.takeIf { it > 0 },
        highlights = listOfNotNull(
            "Độ tin cậy thấp, nên đo lại".takeIf { isLowConfidence },
            "$ventricularBeats nhịp thất".takeIf { ventricularBeats > 0 },
            // Chưa đánh giá không có nghĩa là không có rung nhĩ, nên phải nói ra
            "Chưa đánh giá được rung nhĩ".takeIf { afibAssessment() == AfibAssessment.NOT_ASSESSED },
            // Kết quả bình thường và đủ tin cậy thì đoạn nhiễu đã bỏ không làm thay đổi điều gì
            SKIPPED_SECONDS.find(resultSummary)?.takeIf { isLowConfidence || outcome() != SessionOutcome.NORMAL }
                ?.let { "${it.groupValues[1]} giây sóng nhiễu không được xét" }
        )
    )
}

private fun EcgSessionRecord.inconclusiveSummary(): SessionSummary {
    val isPoor = isPoorSignal || diagnosisLabel.contains("Tín hiệu kém", ignoreCase = true)
    return SessionSummary(
        title = if (isPoor) "Tín hiệu kém, cần đo lại" else "Không thể kết luận",
        message = resultAdvice.ifBlank {
            if (isPoor) "Thả lỏng tay, tựa cẳng tay lên bàn, giữ yên ngón tay rồi đo lại." else "Hãy giữ yên tay và đo lại."
        },
        tone = SummaryTone.CAUTION,
        bpm = avgBpm.takeIf { it > 0 && !isPoor }
    )
}

private fun EcgSessionRecord.quickHeartRateSummary(): SessionSummary = when {
    avgBpm <= 0 -> SessionSummary("Không đo được nhịp tim", "Đeo đồng hồ chặt hơn rồi đo lại.", SummaryTone.CAUTION, null)
    avgBpm < 60 -> SessionSummary("Nhịp tim chậm", "Hỏi bác sĩ nếu bạn thường thấy mệt hoặc choáng váng.", SummaryTone.CAUTION, avgBpm)
    avgBpm <= 100 -> SessionSummary("Nhịp tim bình thường", "Trong khoảng 60–100 nhịp/phút.", SummaryTone.GOOD, avgBpm)
    else -> SessionSummary("Nhịp tim nhanh", "Ngồi nghỉ vài phút rồi đo lại.", SummaryTone.ALERT, avgBpm)
}
