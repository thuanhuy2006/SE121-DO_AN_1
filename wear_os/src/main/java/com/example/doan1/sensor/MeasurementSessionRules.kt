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

    /**
     * Ngón tay rời phím ngắn hơn chừng này: đồ thị dừng vẽ, đoạn hở tính là nhiễu (không là sóng sạch) và không đếm giây,
     * nên được bù ở phần đo thêm. Dài hơn thì dừng phiên.
     */
    const val LEAD_OFF_GRACE_MS = 2000L
    /**
     * Phải tiếp xúc liền chừng này mẫu 500 Hz (0,3 giây) mới tính là đã chạm phím. Lúc cảm biến vừa bật, điện áp còn quét
     * khoảng 0,2 giây và có thể báo tiếp xúc trong một gói 10 mẫu dù chưa ai chạm; tin ngay thì phiên tự mở rồi tự hủy.
     */
    const val MIN_CONTACT_SAMPLES = 150
    /** Màn hình báo dừng phiên tự đóng sau chừng này để về màn hình đo */
    const val ABORT_NOTICE_MS = 3000L
    /** Bấm "Đo ECG" mà chừng này thời gian chưa chạm phím thì tắt cảm biến, về màn hình đầu */
    const val ARM_TIMEOUT_MS = 30_000L
    /** Bấm "Đo ECG" chừng này mà chưa có tiếp xúc thì nhắc đeo đồng hồ; người đang đeo thường chạm trong khoảng 6 giây */
    const val WEAR_REMINDER_MS = 8_000L
    /** Bấm "Đo ECG" chừng này mà cảm biến chưa bật thì kết nối lại dịch vụ Samsung; lần thứ hai vẫn không được thì báo lỗi */
    const val TRACKER_START_CHECK_MS = 3000L
    const val ARMED_MESSAGE = "Đặt ngón tay lên phím trên"
    const val LEAD_OFF_HOLD_MESSAGE = "Mất tiếp xúc • Chạm lại phím trên"

    // Lý do dừng phiên, hiện nguyên văn trên màn hình đồng hồ nên phải ngắn
    const val LEAD_OFF_ABORT_MESSAGE = "Nhấc tay quá sớm"
    const val FLATLINE_ABORT_MESSAGE = "Chưa có tín hiệu"
    const val TAKEN_OFF_MESSAGE = "Đồng hồ đã tháo"
    const val WEAR_WATCH_MESSAGE = "Hãy đeo đồng hồ"
    const val LOOSE_WATCH_MESSAGE = "Đeo chặt hơn"
    const val SENSOR_FAILED_MESSAGE = "Lỗi cảm biến, thử lại"

    fun started(state: HeartRateData, isBioActiveConnected: Boolean): HeartRateData = state.copy(
        isArmed = false,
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
        syncStatusMessage = "",
        isSaveFailed = false
    )

    const val SETTLING_MESSAGE = "Đang ổn định tín hiệu…"

    /** @param problem kết quả xét 2 giây sóng gần nhất; null khi chưa đủ sóng để xét */
    fun canStartRecording(settlingSeconds: Int, problem: SignalProblem?): Boolean =
        settlingSeconds >= MAX_SETTLING_SECONDS || (settlingSeconds >= MIN_SETTLING_SECONDS && problem == SignalProblem.NONE)

    /** Trong lúc chờ ổn định: hiện lời nhắc và mức nhiễu để người đo sửa trước khi bắt đầu đếm */
    fun settlingChecked(state: HeartRateData, check: SignalCheck?, seemsNotWorn: Boolean = false): HeartRateData = state.copy(
        signalHint = signalHint(check?.problem ?: SignalProblem.NONE, seemsNotWorn),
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

    /** Chưa đủ chừng này giây thì bản đồ nhiễu còn quá ngắn để đoán trước có cần đo thêm hay không */
    const val MIN_EXTENSION_CHECK_SECONDS = 5

    /**
     * Báo đo thêm ngay khi biết chắc 30 giây không gom đủ sóng sạch, kể cả khi chưa tới giây 30. Người đo thấy trước
     * thời gian tăng lên (kèm rung) nên giữ tay, thay vì đồng hồ đổi từ 30 sang 60 giây đúng lúc họ định nhấc tay.
     */
    fun needsExtension(elapsedSeconds: Int, cleanSeconds: Float): Boolean =
        elapsedSeconds in MIN_EXTENSION_CHECK_SECONDS until MIN_RECORDING_SECONDS &&
            cleanSeconds + (MIN_RECORDING_SECONDS - elapsedSeconds) < SessionDecisionEngine.MIN_CLEAN_SECONDS_FOR_NORMAL

    /**
     * Đã đo được ít nhất chừng này giây (gồm cả lúc đang đo thêm) mà nhấc tay quá [LEAD_OFF_GRACE_MS]: coi là người đo
     * muốn dừng, phân tích phần đã có thay vì hủy cả phiên. Bằng số giây sạch tối thiểu để báo bất thường; thiếu sóng sạch
     * thì kết quả tự ra "Tín hiệu kém" kèm lời khuyên.
     */
    val MIN_SECONDS_TO_ANALYZE_ON_LIFT_OFF = SessionDecisionEngine.MIN_CLEAN_SECONDS.toInt()

    fun finishesOnLiftOff(state: HeartRateData): Boolean =
        state.isSessionActive && !state.isSettling && state.sessionElapsedSeconds >= MIN_SECONDS_TO_ANALYZE_ON_LIFT_OFF

    /** Hết 30 giây mà sóng sạch chưa đủ: đo tiếp tới [MAX_RECORDING_SECONDS] giây */
    fun extended(state: HeartRateData): HeartRateData {
        val longer = state.copy(sessionTargetSeconds = MAX_RECORDING_SECONDS, isSessionActive = true)
        return longer.copy(statusMessage = progressMessage(longer))
    }

    /** Lời nhắc khi phần sóng gần nhất bị nhiễu; rỗng khi sóng ổn. Hiện nguyên văn trên đồng hồ nên phải ngắn. */
    fun signalHint(problem: SignalProblem, seemsNotWorn: Boolean = false): String = when {
        // Không đeo thì sóng toàn nhiễu nên cũng bị xếp là run tay hoặc trôi nền: phải nhắc đeo trước
        seemsNotWorn -> WEAR_WATCH_MESSAGE
        problem == SignalProblem.TREMOR -> "Thả lỏng tay"
        problem == SignalProblem.DRIFT -> "Giữ yên ngón tay"
        else -> ""
    }

    /** Bấm "Đo ECG" đã [WEAR_REMINDER_MS] mà chưa có tiếp xúc: nhắc đeo đồng hồ, cảm biến vẫn bật để chạm là đo được ngay */
    fun waitedForContact(state: HeartRateData): HeartRateData =
        if (state.isArmed && !state.isSessionActive) state.copy(signalHint = WEAR_WATCH_MESSAGE) else state

    /** Lý do dừng khi ngón tay rời phím: tới lúc đó vẫn không thấy nhịp tim thì lỗi là chưa đeo, không phải nhấc tay sớm */
    fun liftOffMessage(seemsNotWorn: Boolean): String = if (seemsNotWorn) WEAR_WATCH_MESSAGE else LEAD_OFF_ABORT_MESSAGE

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
     * gán bừa isOffBody = true sẽ khiến lần đo sau bị từ chối với [WEAR_WATCH_MESSAGE].
     */
    fun stopped(state: HeartRateData, message: String): HeartRateData = state.copy(
        isArmed = false,
        signalHint = "",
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
        syncStatusMessage = "",
        isSaveFailed = false
    )

    /**
     * Cắm sạc: cảm biến tắt, phiên dở dang phải dừng. Kết quả đang hiện thì giữ nguyên nhịp tim: xóa về 0 làm màn hình kết quả
     * mất số đo, và ở chế độ đo nhịp tim nhanh còn bị đọc thành "Nhịp tim chậm".
     */
    fun chargingStarted(state: HeartRateData): HeartRateData {
        val idle = state.copy(
            isArmed = false,
            signalHint = "",
            isMeasuring = false,
            isEcgLeadContact = false,
            isSessionActive = false,
            statusMessage = "Đang sạc pin • Vẫn đồng bộ báo cáo qua Data Layer"
        )
        return if (state.isSessionCompleted) idle else idle.copy(bpm = 0, isOffBody = true)
    }

    /** Về màn hình sẵn sàng đo. Kết quả chưa được người đo đóng (bấm OK) thì giữ nguyên, ví dụ khi rút sạc lúc đang xem. */
    fun listening(state: HeartRateData, isQuick: Boolean): HeartRateData {
        if (state.isSessionCompleted) return state
        return state.copy(
            isArmed = false,
            isMeasuring = true,
            isOffBody = false,
            isEcgLeadContact = isQuick,
            sessionTargetSeconds = if (isQuick) 5 else MIN_RECORDING_SECONDS,
            sessionElapsedSeconds = 0,
            bpm = 0,
            statusMessage = if (isQuick) "Sẵn sàng đo nhịp tim nhanh" else "Sẵn sàng đo ECG"
        )
    }

    /** App ra nền thì cảm biến bị ngắt: phiên dở dang phải hủy, kết quả đã xong thì giữ lại. */
    fun movedToBackground(state: HeartRateData): HeartRateData =
        if (state.isSessionCompleted) state else stopped(state, "Phiên đo đã hủy vì ứng dụng ra nền")

    /**
     * Giữ sáng màn hình khi đang đo, có tiếp xúc hoặc chờ chạm phím (tối đa khoảng [ARM_TIMEOUT_MS]); còn lại thì nhả để đỡ
     * nóng máy và tốn pin. Màn hình tắt lúc chờ chạm phím sẽ ngắt cảm biến và bắt người đo bấm lại.
     * Chế độ đo nhanh luôn đặt isEcgLeadContact = true (không cần chạm phím), nên ở đó chỉ tính lúc đang đo.
     */
    fun keepsScreenOn(state: HeartRateData): Boolean =
        state.isSessionActive || state.isArmed || (state.isEcgLeadContact && state.activeModelId != "quick_heart_rate")

    const val MODEL_BUSY_MESSAGE = "Đồng hồ đang đo. Hãy đổi mô hình sau khi đo xong."

    /**
     * Có tiếp xúc ECG thì điện cực sau lưng đang chạm da, cảm biến đeo tay báo "đã tháo" là báo nhầm.
     * Chế độ đo nhanh luôn đặt isEcgLeadContact = true chứ không đo tiếp xúc, nên ở đó phải tin cảm biến đeo tay.
     */
    fun ignoresOffBody(state: HeartRateData): Boolean =
        state.isEcgLeadContact && state.activeModelId != "quick_heart_rate"

    /** Đang đo hoặc đang phân tích thì không đổi model: phiên sẽ mất, hoặc bị phân loại bằng hai model khác nhau */
    fun mayChangeModel(state: HeartRateData): Boolean =
        !state.isSessionActive && (state.sessionElapsedSeconds == 0 || state.isSessionCompleted || state.isPoorFitOrFlatline)

    fun resumeAction(state: HeartRateData, isCharging: Boolean): ResumeAction = when {
        isCharging || state.isSessionCompleted -> ResumeAction.NONE
        state.isSessionActive -> ResumeAction.CONTINUE_SESSION
        else -> ResumeAction.START_LISTENING
    }

    /**
     * Chạm ngón tay vào phím có được tự bắt đầu phiên mới hay không.
     * @param contactSamples số mẫu ECG liên tiếp đang báo tiếp xúc
     */
    fun shouldAutoStart(state: HeartRateData, isTimerRunning: Boolean, mustLiftFingerFirst: Boolean, contactSamples: Int): Boolean =
        !state.isSessionCompleted && !state.isSessionActive && !isTimerRunning && !mustLiftFingerFirst &&
            contactSamples >= MIN_CONTACT_SAMPLES
}
