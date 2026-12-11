package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementSessionRulesTest {

    private val running = HeartRateData(
        isMeasuring = true,
        isEcgLeadContact = true,
        isSessionActive = true,
        sessionElapsedSeconds = 12,
        sessionTargetSeconds = 30,
        bpm = 72,
        totalBeatsAnalyzed = 14
    )

    @Test
    fun newSessionClosesTheContactGuide() {
        val started = MeasurementSessionRules.started(
            HeartRateData(isPoorFitOrFlatline = true, sessionElapsedSeconds = 9, totalBeatsAnalyzed = 5),
            isBioActiveConnected = true
        )
        assertFalse("Phiên mới không được chạy ngầm sau màn hướng dẫn", started.isPoorFitOrFlatline)
        assertTrue(started.isSessionActive)
        assertEquals(0, started.sessionElapsedSeconds)
        assertEquals(0, started.totalBeatsAnalyzed)
    }

    @Test
    fun newSessionWaitsForTheSignalToSettle() {
        val started = MeasurementSessionRules.started(HeartRateData(), isBioActiveConnected = true)
        assertTrue("Chưa được đếm 30 giây ngay khi vừa chạm", started.isSettling)
        assertEquals("Đang ổn định tín hiệu…", started.statusMessage)

        val recording = MeasurementSessionRules.recordingStarted(started.copy(bpm = 130, totalBeatsAnalyzed = 3))
        assertFalse(recording.isSettling)
        assertTrue(recording.isSessionActive)
        assertEquals(0, recording.sessionElapsedSeconds)
        assertEquals(0, recording.totalBeatsAnalyzed)
        assertEquals("Đang đo: 0/30s", recording.statusMessage)
    }

    @Test
    fun recordingStartsOnceTheSignalIsQuietButNeverBeforeThreeSeconds() {
        assertFalse(MeasurementSessionRules.canStartRecording(settlingSeconds = 2, problem = SignalProblem.NONE))
        assertTrue(MeasurementSessionRules.canStartRecording(settlingSeconds = 3, problem = SignalProblem.NONE))
        assertFalse(MeasurementSessionRules.canStartRecording(settlingSeconds = 9, problem = SignalProblem.DRIFT))
        assertFalse("Còn run tay thì chờ, để người đo kịp thả lỏng", 
            MeasurementSessionRules.canStartRecording(settlingSeconds = 5, problem = SignalProblem.TREMOR))
        assertFalse("Chưa đủ 2 giây sóng để xét", MeasurementSessionRules.canStartRecording(settlingSeconds = 4, problem = null))
        // Nhịp thất dày cũng làm nền không yên: không được chờ mãi, phần loại nhiễu cuối phiên sẽ quyết định
        assertTrue(MeasurementSessionRules.canStartRecording(settlingSeconds = 10, problem = SignalProblem.DRIFT))
        assertTrue(MeasurementSessionRules.canStartRecording(settlingSeconds = 10, problem = SignalProblem.TREMOR))
    }

    @Test
    fun settlingShowsTheHintAndTheNoiseLevel() {
        val settling = MeasurementSessionRules.started(HeartRateData(), isBioActiveConnected = true)
        val shaky = MeasurementSessionRules.settlingChecked(settling, SignalCheck(SignalProblem.TREMOR, 1.6f))
        assertEquals("Thả lỏng tay, tựa cẳng tay lên bàn", shaky.signalHint)
        assertEquals(1.6f, shaky.signalNoiseLevel, 0f)
        assertTrue(shaky.isSettling)
        val quiet = MeasurementSessionRules.settlingChecked(shaky, SignalCheck(SignalProblem.NONE, 0.3f))
        assertEquals("", quiet.signalHint)
        assertEquals(0.3f, quiet.signalNoiseLevel, 0f)
        assertEquals("Chưa đủ dữ liệu thì không nhắc", "", MeasurementSessionRules.settlingChecked(shaky, null).signalHint)
    }

    @Test
    fun stoppingEndsTheSettlingPhase() {
        val settling = running.copy(isSettling = true, sessionElapsedSeconds = 0)
        assertFalse(MeasurementSessionRules.stopped(settling, "Đã dừng đo").isSettling)
        assertFalse(MeasurementSessionRules.movedToBackground(settling).isSettling)
    }

    @Test
    fun stoppingDoesNotPretendTheWatchLeftTheWrist() {
        val stopped = MeasurementSessionRules.stopped(running.copy(isOffBody = false), "Đã dừng đo")
        assertFalse("Dừng đo không có nghĩa là đã tháo đồng hồ", stopped.isOffBody)
        assertFalse(stopped.isSessionActive)
        assertFalse(stopped.isMeasuring)
        assertEquals(0, stopped.sessionElapsedSeconds)
        assertEquals("Đã dừng đo", stopped.statusMessage)
    }

    @Test
    fun stoppingKeepsTheRealOffWristState() {
        assertTrue(MeasurementSessionRules.stopped(running.copy(isOffBody = true), "Đã dừng đo").isOffBody)
    }

    @Test
    fun goingToBackgroundDiscardsAPartialSession() {
        val state = MeasurementSessionRules.movedToBackground(running)
        assertFalse("Phiên dở dang không được tính là hoàn tất", state.isSessionCompleted)
        assertFalse(state.isSessionActive)
        assertEquals(0, state.sessionElapsedSeconds)
        assertEquals(0, state.bpm)
    }

    @Test
    fun goingToBackgroundKeepsAFinishedResult() {
        val finished = running.copy(isSessionActive = false, isSessionCompleted = true, sessionElapsedSeconds = 30)
        assertEquals(finished, MeasurementSessionRules.movedToBackground(finished))
    }

    @Test
    fun resumeContinuesARunningSessionInsteadOfResettingIt() {
        assertEquals(ResumeAction.CONTINUE_SESSION, MeasurementSessionRules.resumeAction(running, isCharging = false))
    }

    @Test
    fun resumeActionCoversTheOtherStates() {
        assertEquals(ResumeAction.START_LISTENING, MeasurementSessionRules.resumeAction(HeartRateData(), isCharging = false))
        assertEquals(ResumeAction.NONE, MeasurementSessionRules.resumeAction(HeartRateData(), isCharging = true))
        assertEquals(
            ResumeAction.NONE,
            MeasurementSessionRules.resumeAction(HeartRateData(isSessionCompleted = true), isCharging = false)
        )
    }

    @Test
    fun afterFlatlineTheFingerMustBeLiftedBeforeAnAutomaticRestart() {
        val afterFlatline = HeartRateData(isPoorFitOrFlatline = true)
        assertFalse(
            "Ngón tay vẫn đặt trên nút: phải để người dùng đọc hướng dẫn",
            MeasurementSessionRules.shouldAutoStart(afterFlatline, isTimerRunning = false, mustLiftFingerFirst = true)
        )
        assertTrue(
            MeasurementSessionRules.shouldAutoStart(afterFlatline, isTimerRunning = false, mustLiftFingerFirst = false)
        )
    }

    @Test
    fun touchingTheKeyNeverRestartsARunningOrFinishedSession() {
        assertFalse(MeasurementSessionRules.shouldAutoStart(running, isTimerRunning = true, mustLiftFingerFirst = false))
        assertFalse(
            "Mất tiếp xúc dưới 1 giây rồi chạm lại phải đo tiếp phiên cũ",
            MeasurementSessionRules.shouldAutoStart(running.copy(isEcgLeadContact = false), isTimerRunning = true, mustLiftFingerFirst = false)
        )
        assertFalse(
            MeasurementSessionRules.shouldAutoStart(HeartRateData(isSessionCompleted = true), isTimerRunning = false, mustLiftFingerFirst = false)
        )
    }

    @Test
    fun recordingStopsAtThirtySecondsWhenEnoughSignalIsClean() {
        assertFalse(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 29, cleanSeconds = 29f))
        assertTrue(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 30, cleanSeconds = 25f))
    }

    @Test
    fun noisyRecordingContinuesUpToSixtySeconds() {
        assertFalse(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 30, cleanSeconds = 18f))
        assertFalse(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 45, cleanSeconds = 24f))
        assertTrue(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 45, cleanSeconds = 25f))
        assertTrue(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 60, cleanSeconds = 10f))
    }

    @Test
    fun recordingThatCanNoLongerReachTwentyCleanSecondsStopsEarly() {
        // 4 giây sạch + 15 giây còn lại vẫn dưới 20 giây cần để kết luận
        assertTrue(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 45, cleanSeconds = 4f))
        assertFalse(MeasurementSessionRules.shouldFinishRecording(elapsedSeconds = 45, cleanSeconds = 5f))
    }

    @Test
    fun extendingTheRecordingRaisesTheTargetAndSaysWhy() {
        val extended = MeasurementSessionRules.extended(running.copy(sessionElapsedSeconds = 30))
        assertEquals(60, extended.sessionTargetSeconds)
        assertEquals(30, extended.sessionElapsedSeconds)
        assertTrue(extended.isSessionActive)
        assertEquals("Đo thêm để đủ sóng rõ: 30/60s", MeasurementSessionRules.progressMessage(extended))
    }

    @Test
    fun hintTellsHowToFixTheCurrentNoise() {
        assertEquals("", MeasurementSessionRules.signalHint(SignalProblem.NONE))
        assertTrue(MeasurementSessionRules.signalHint(SignalProblem.TREMOR).contains("Thả lỏng tay"))
        assertTrue(MeasurementSessionRules.signalHint(SignalProblem.DRIFT).contains("ngón tay"))
    }

    @Test
    fun extensionIsAnnouncedAsSoonAsThirtySecondsCannotBeEnough() {
        // Giây 10 mới có 4 giây sạch: 4 + 20 còn lại < 25 nên báo đo thêm ngay, không đợi tới giây 30
        assertTrue(MeasurementSessionRules.needsExtension(elapsedSeconds = 10, cleanSeconds = 4f))
        assertFalse(MeasurementSessionRules.needsExtension(elapsedSeconds = 10, cleanSeconds = 9f))
        assertFalse("Quá sớm để đoán", MeasurementSessionRules.needsExtension(elapsedSeconds = 2, cleanSeconds = 0f))
        assertFalse("Giây 30 trở đi do shouldFinishRecording quyết định", MeasurementSessionRules.needsExtension(30, 0f))
    }

    @Test
    fun liftingTheFingerAfterTwentySecondsFinishesInsteadOfAborting() {
        val extending = HeartRateData(isSessionActive = true, isSettling = false, sessionElapsedSeconds = 34, sessionTargetSeconds = 60)
        assertTrue(MeasurementSessionRules.finishesOnLiftOff(extending))
        assertTrue("Đủ 20 giây: phân tích, không bỏ phí", MeasurementSessionRules.finishesOnLiftOff(extending.copy(sessionElapsedSeconds = 20)))
        assertFalse(MeasurementSessionRules.finishesOnLiftOff(extending.copy(sessionElapsedSeconds = 15)))
        assertFalse(MeasurementSessionRules.finishesOnLiftOff(extending.copy(isSettling = true)))
    }
}
