package com.example.doan1.presentation

import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.sensor.HeartRateData
import com.example.doan1.sensor.MeasurementSessionRules

/** Câu nhắc duy nhất trên màn hình đo; rỗng khi không có gì cần nói */
data class MeasurePrompt(
    val text: String = "",
    val isWarning: Boolean = false,
    /** Thay đồ thị bằng hoạt hình chạm nút Home */
    val showsFingerGuide: Boolean = false
)

enum class ResultTone { GOOD, CAUTION, ALERT }

/** Một ô thông tin trên màn hình kết quả: nhãn ngắn và giá trị ngắn */
data class ResultFact(val label: String, val value: String, val tone: ResultTone)

data class ResultView(
    val bpmText: String,
    val conclusion: String,
    val tone: ResultTone,
    /** Tối đa hai ô; rỗng khi phiên không có kết luận */
    val facts: List<ResultFact> = emptyList(),
    /** Một việc nên làm tiếp; rỗng khi không cần */
    val note: String = "",
    /** Lỗi của app cần báo, tách khỏi lời khuyên để không che mất lời khuyên; thường là rỗng */
    val warning: String = ""
)

/**
 * Chữ hiển thị trên đồng hồ, tách khỏi Compose để kiểm thử được. Màn hình nhỏ và người đo đang phải giữ yên tay nên mỗi
 * lúc chỉ có tối đa một câu ngắn; phần giải thích đầy đủ nằm trong báo cáo gửi sang điện thoại.
 */
object WatchDisplayRules {
    private const val QUICK_HEART_RATE = "quick_heart_rate"

    /** Đã đo xong, đang tính kết quả: không được hiện lại nút "Đo ECG" của màn hình đầu */
    fun isAnalysing(state: HeartRateData): Boolean =
        state.activeModelId != QUICK_HEART_RATE && !state.isSessionActive && !state.isSessionCompleted &&
            state.sessionElapsedSeconds > 0

    fun measurePrompt(state: HeartRateData): MeasurePrompt = when {
        // Cảm biến quang cần khoảng 10 giây mới có nhịp đầu tiên: phải báo là đang chạy, không để người đo tưởng treo
        state.activeModelId == QUICK_HEART_RATE ->
            if (state.isSessionActive && state.bpm <= 0) MeasurePrompt("Đang tìm mạch") else MeasurePrompt()
        isAnalysing(state) -> MeasurePrompt("Đang phân tích")
        state.isArmed && !state.isSessionActive ->
            if (state.signalHint.isEmpty()) MeasurePrompt("Chạm giữ nút Home", showsFingerGuide = true)
            else MeasurePrompt(state.signalHint, isWarning = true, showsFingerGuide = true)
        !state.isSessionActive -> if (state.isCharging) MeasurePrompt("Tháo sạc để đo", isWarning = true) else MeasurePrompt()
        !state.isEcgLeadContact -> MeasurePrompt("Chạm lại nút Home", isWarning = true, showsFingerGuide = true)
        state.signalHint.isNotEmpty() -> MeasurePrompt(state.signalHint, isWarning = true)
        state.isSettling -> MeasurePrompt("Giữ yên")
        state.sessionTargetSeconds > MeasurementSessionRules.MIN_RECORDING_SECONDS -> MeasurePrompt("Giữ thêm")
        else -> MeasurePrompt()
    }

    /** Màn hình báo dừng phiên: vẽ ngón tay chạm phím khi lỗi do ngón tay, ngược lại vẽ cách đeo đồng hồ */
    fun noticeShowsFinger(message: String): Boolean =
        message == MeasurementSessionRules.LEAD_OFF_ABORT_MESSAGE || message == MeasurementSessionRules.FLATLINE_ABORT_MESSAGE

    fun resultView(result: EcgClassificationResult, state: HeartRateData): ResultView =
        conclusionView(result, state).copy(warning = if (state.isSaveFailed) "Chưa lưu được" else "")

    private fun conclusionView(result: EcgClassificationResult, state: HeartRateData): ResultView {
        val bpmText = if (state.bpm > 0) "${state.bpm}" else "--"
        if (state.activeModelId == QUICK_HEART_RATE) {
            return when {
                state.bpm < 60 -> ResultView(bpmText, "Nhịp tim chậm", ResultTone.CAUTION)
                state.bpm <= 100 -> ResultView(bpmText, "Bình thường", ResultTone.GOOD)
                else -> ResultView(bpmText, "Nhịp tim nhanh", ResultTone.ALERT)
            }
        }
        // Sóng kém thì nhịp tim cũng không đáng tin, không hiện để khỏi bị hiểu là số đo thật
        if (result.isPoorSignal) {
            val note = if (result.shortTip.isEmpty()) "Thử đo lại" else "${result.shortTip}, đo lại"
            return ResultView("--", "Tín hiệu kém", ResultTone.CAUTION, note = note)
        }
        if (result.aamiClass == "I") {
            return ResultView(bpmText, "Chưa kết luận được", ResultTone.CAUTION, note = "Thử đo lại")
        }

        val afib = state.afibResult
        val isAfib = result.aamiClass == "AF" || (afib != null && afib.isValid && afib.isAfib)
        val isVentricular = result.aamiClass == "V"
        val tone = if (result.isNormal && !isAfib) ResultTone.GOOD else ResultTone.ALERT
        return ResultView(
            bpmText = bpmText,
            conclusion = when {
                isAfib -> "Nghi rung nhĩ"
                isVentricular -> "Ngoại tâm thu thất"
                result.isNormal -> "Bình thường"
                else -> result.label
            },
            tone = tone,
            facts = listOfNotNull(
                when {
                    isAfib -> null
                    // Thiếu khoảng R-R để xét thì là chưa biết, không phải không có rung nhĩ
                    afib == null || !afib.isValid -> ResultFact("Rung nhĩ", "Chưa rõ", ResultTone.CAUTION)
                    else -> ResultFact("Rung nhĩ", "Không thấy", ResultTone.GOOD)
                },
                // Chỉ nêu nhịp thất: model chưa đủ chính xác với nhịp S và F
                (state.classCounts.getOrElse(2) { 0 }).let { count ->
                    val factTone = when {
                        isVentricular -> ResultTone.ALERT
                        count > 0 -> ResultTone.CAUTION
                        else -> ResultTone.GOOD
                    }
                    // Nghi rung nhĩ mà không có nhịp thất: ô "0" màu xanh chỉ gây rối cạnh kết luận màu đỏ
                    if (isAfib && count == 0) null else ResultFact("Nhịp thất", "$count", factTone)
                }
            ),
            // Độ tin cậy không hiện trên đồng hồ, chỉ gửi sang điện thoại
            note = if (isAfib || isVentricular) "Nên hỏi bác sĩ" else ""
        )
    }
}
