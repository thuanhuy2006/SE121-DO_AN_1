package com.example.doan1.sensor

enum class ResumeAction { NONE, START_LISTENING, CONTINUE_SESSION }

/**
 * Quy tắc chuyển trạng thái của phiên đo, tách khỏi Android để kiểm thử được.
 * HeartRateSensorManager chỉ điều khiển cảm biến rồi áp trạng thái do các hàm này trả về.
 */
object MeasurementSessionRules {
    /** Chờ ít nhất chừng này giây sau khi chạm, vì điện thế da - điện cực cần khoảng 2 giây để lắng */
    const val MIN_SETTLING_SECONDS = 3
    /**
     * Quá chừng này thì vẫn bắt đầu đo dù sóng chưa yên: nhịp thất dày cũng làm nền không yên, và cuối phiên còn bước loại
     * đoạn nhiễu. Trong lúc chờ, đồng hồ nhắc cách sửa để người đo kịp thả lỏng tay hoặc giữ yên ngón tay.
     */
    const val MAX_SETTLING_SECONDS = 10
    /** Phiên đo thường dài chừng này giây */
    const val MIN_RECORDING_SECONDS = 30
    /** Chưa đủ sóng sạch thì đo thêm, tối đa tới chừng này giây */
    const val MAX_RECORDING_SECONDS = 60

    fun started(state: HeartRateData, isBioActiveConnected: Boolean): HeartRateData = state.copy(
        isMeasuring = true,
        isOffBody = false,
        isEcgLeadContact = true,
        isSamsungBioActiveActive = isBioActiveConnected,
        // Đóng màn hướng dẫn tiếp xúc, nếu không phiên mới sẽ chạy ngầm phía sau nó
        isPoorFitOrFlatline = false,
        sessionTargetSeconds = MIN_RECORDING_SECONDS,
        sessionElapsedSeconds = 0,
        signalHint = "",
        signalNoiseLevel = 0f,
        isSessionActive = true,
        isSettling = true,
        isSessionCompleted = false,
        totalBeatsAnalyzed = 0,
        bpm = 0,
        statusMessage = SETTLING_MESSAGE,
        hrvResult = null,
        afibResult = null,
        classCounts = listOf(0, 0, 0, 0, 0),
        sampleBeat = emptyList(),
        syncStatusMessage = ""
    )

    const val SETTLING_MESSAGE = "Đang ổn định tín hiệu…"

    /** @param problem kết quả xét 2 giây sóng gần nhất; null khi chưa đủ sóng để xét */
    fun canStartRecording(settlingSeconds: Int, problem: SignalProblem?): Boolean =
        settlingSeconds >= MAX_SETTLING_SECONDS || (settlingSeconds >= MIN_SETTLING_SECONDS && problem == SignalProblem.NONE)

    /** Trong lúc chờ ổn định: hiện lời nhắc và mức nhiễu để người đo sửa trước khi bắt đầu đếm */
    fun settlingChecked(state: HeartRateData, check: SignalCheck?): HeartRateData = state.copy(
        signalHint = signalHint(check?.problem ?: SignalProblem.NONE),
        signalNoiseLevel = check?.level ?: 0f
    )

    fun progressMessage(state: HeartRateData): String = when {
        state.isSettling -> SETTLING_MESSAGE
        state.sessionTargetSeconds > MIN_RECORDING_SECONDS ->
            "Đo thêm để đủ sóng rõ: ${state.sessionElapsedSeconds}/${state.sessionTargetSeconds}s"
        else -> "Đang đo: ${state.sessionElapsedSeconds}/${state.sessionTargetSeconds}s"
    }

    /**
     * Sau [MIN_RECORDING_SECONDS] giây: dừng khi đã đủ sóng sạch để kết luận bình thường, hoặc khi thời gian còn lại không thể
     * gom đủ số giây sạch tối thiểu nữa. Bộ đếm nhịp bất thường vẫn chỉ xét trên khoảng 25-30 giây sóng sạch như phiên thường.
     */
    fun shouldFinishRecording(elapsedSeconds: Int, cleanSeconds: Float): Boolean = when {
        elapsedSeconds >= MAX_RECORDING_SECONDS -> true
        elapsedSeconds < MIN_RECORDING_SECONDS -> false
        cleanSeconds >= SessionDecisionEngine.MIN_CLEAN_SECONDS_FOR_NORMAL -> true
        else -> cleanSeconds + (MAX_RECORDING_SECONDS - elapsedSeconds) < SessionDecisionEngine.MIN_CLEAN_SECONDS
    }

    /** Hết 30 giây mà sóng sạch chưa đủ: đo tiếp tới [MAX_RECORDING_SECONDS] giây */
    fun extended(state: HeartRateData): HeartRateData {
        val longer = state.copy(sessionTargetSeconds = MAX_RECORDING_SECONDS, isSessionActive = true)
        return longer.copy(statusMessage = progressMessage(longer))
    }

    /** Lời nhắc khi phần sóng gần nhất bị nhiễu; rỗng khi sóng ổn */
    fun signalHint(problem: SignalProblem): String = when (problem) {
        SignalProblem.NONE -> ""
        SignalProblem.TREMOR -> "Thả lỏng tay, tựa cẳng tay lên bàn"
        SignalProblem.DRIFT -> "Giữ yên lực chạm ngón tay"
    }

    /** Tín hiệu đã ổn định: từ đây mới tính 30 giây của phiên. */
    fun recordingStarted(state: HeartRateData): HeartRateData = state.copy(
        isSettling = false,
        sessionElapsedSeconds = 0,
        totalBeatsAnalyzed = 0,
        bpm = 0,
        signalHint = "",
        statusMessage = "Đang đo: 0/${state.sessionTargetSeconds}s"
    )

    /**
     * Dừng đo theo yêu cầu. Giữ nguyên isOffBody vì chỉ cảm biến off-body mới biết đồng hồ còn trên tay hay không;
     * gán bừa isOffBody = true sẽ khiến lần đo sau bị từ chối với "Đeo đồng hồ lên cổ tay để đo!".
     */
    fun stopped(state: HeartRateData, message: String): HeartRateData = state.copy(
        isMeasuring = false,
        isSessionActive = false,
        isSettling = false,
        isSessionCompleted = false,
        isEcgLeadContact = state.activeModelId == "quick_heart_rate",
        sessionElapsedSeconds = 0,
        totalBeatsAnalyzed = 0,
        bpm = 0,
        statusMessage = message,
        hrvResult = null,
        afibResult = null,
        classCounts = listOf(0, 0, 0, 0, 0),
        sampleBeat = emptyList(),
        syncStatusMessage = ""
    )

    /** App ra nền thì cảm biến bị ngắt: phiên dở dang phải hủy, kết quả đã xong thì giữ lại. */
    fun movedToBackground(state: HeartRateData): HeartRateData =
        if (state.isSessionCompleted) state else stopped(state, "Phiên đo đã hủy vì ứng dụng ra nền")

    fun resumeAction(state: HeartRateData, isCharging: Boolean): ResumeAction = when {
        isCharging || state.isSessionCompleted -> ResumeAction.NONE
        state.isSessionActive -> ResumeAction.CONTINUE_SESSION
        else -> ResumeAction.START_LISTENING
    }

    /** Chạm ngón tay vào phím có được tự bắt đầu phiên mới hay không. */
    fun shouldAutoStart(state: HeartRateData, isTimerRunning: Boolean, mustLiftFingerFirst: Boolean): Boolean =
        !state.isSessionCompleted && !state.isSessionActive && !isTimerRunning && !mustLiftFingerFirst
}
