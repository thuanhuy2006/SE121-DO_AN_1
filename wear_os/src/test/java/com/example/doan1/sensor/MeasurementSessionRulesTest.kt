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
        assertEquals("Thả lỏng tay", shaky.signalHint)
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

    private val armed = HeartRateData(isMeasuring = true, isArmed = true)

    @Test
    fun leavingTheAppWhileWaitingForTheTouchCancelsTheWait() {
        assertFalse(MeasurementSessionRules.stopped(armed, "Đã dừng đo").isArmed)
        assertFalse(
            "Còn cờ chờ chạm phím thì cảm biến ECG có thể bật lại ở nền",
            MeasurementSessionRules.movedToBackground(armed).isArmed
        )
    }

    @Test
    fun screenStaysOnWhileWaitingForTheTouchAndWhileMeasuring() {
        assertTrue("Màn hình tắt lúc chờ chạm phím thì phải bấm Đo ECG lại", MeasurementSessionRules.keepsScreenOn(armed))
        assertTrue(MeasurementSessionRules.keepsScreenOn(running))
        assertFalse(MeasurementSessionRules.keepsScreenOn(HeartRateData()))
        assertFalse(MeasurementSessionRules.keepsScreenOn(HeartRateData(isSessionCompleted = true)))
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
    fun pluggingInTheChargerKeepsAFinishedResult() {
        val finished = running.copy(isSessionActive = false, isSessionCompleted = true, sessionElapsedSeconds = 30, bpm = 84)
        val charging = MeasurementSessionRules.chargingStarted(finished)
        assertEquals("Kết quả đang hiện không được mất nhịp tim khi đặt lên sạc", 84, charging.bpm)
        assertTrue(charging.isSessionCompleted)
        assertFalse("Cảm biến đã tắt thì không được giữ sáng màn hình", MeasurementSessionRules.keepsScreenOn(charging))
        assertFalse("Đóng kết quả sau khi rút sạc không được báo chưa đeo đồng hồ", charging.isOffBody)
    }

    @Test
    fun pluggingInTheChargerStopsAnUnfinishedSession() {
        for (state in listOf(running, armed)) {
            val charging = MeasurementSessionRules.chargingStarted(state)
            assertFalse(charging.isArmed)
            assertFalse(charging.isMeasuring)
            assertFalse(charging.isSessionActive)
            assertFalse(charging.isEcgLeadContact)
            assertTrue(charging.isOffBody)
            assertEquals(0, charging.bpm)
        }
    }

    @Test
    fun unpluggingTheChargerKeepsAFinishedResult() {
        val finished = running.copy(isSessionActive = false, isSessionCompleted = true, sessionElapsedSeconds = 30, bpm = 84)
        assertEquals(finished, MeasurementSessionRules.listening(finished, isQuick = false))
    }

    @Test
    fun listeningStartsFromACleanMeasuringScreen() {
        val ecg = MeasurementSessionRules.listening(
            HeartRateData(isArmed = true, isOffBody = true, bpm = 72, sessionElapsedSeconds = 9), isQuick = false
        )
        assertTrue(ecg.isMeasuring)
        assertFalse(ecg.isArmed)
        assertFalse(ecg.isOffBody)
        assertFalse(ecg.isEcgLeadContact)
        assertEquals(0, ecg.bpm)
        assertEquals(0, ecg.sessionElapsedSeconds)
        assertEquals(30, ecg.sessionTargetSeconds)
        assertEquals("Sẵn sàng đo ECG", ecg.statusMessage)

        val quick = MeasurementSessionRules.listening(HeartRateData(), isQuick = true)
        assertTrue(quick.isEcgLeadContact)
        assertEquals(5, quick.sessionTargetSeconds)
        assertEquals("Sẵn sàng đo nhịp tim nhanh", quick.statusMessage)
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
            MeasurementSessionRules.shouldAutoStart(afterFlatline, isTimerRunning = false, mustLiftFingerFirst = true, contactSamples = MeasurementSessionRules.MIN_CONTACT_SAMPLES)
        )
        assertTrue(
            MeasurementSessionRules.shouldAutoStart(afterFlatline, isTimerRunning = false, mustLiftFingerFirst = false, contactSamples = MeasurementSessionRules.MIN_CONTACT_SAMPLES)
        )
    }

    @Test
    fun contactBlipWhileTheSensorPowersUpDoesNotStartASession() {
        val armed = HeartRateData(isArmed = true)
        fun starts(contactSamples: Int) = MeasurementSessionRules.shouldAutoStart(
            armed, isTimerRunning = false, mustLiftFingerFirst = false, contactSamples = contactSamples
        )
        // Đo được 23/12 lúc 09:41:46: một gói 10 mẫu báo tiếp xúc ngay khi cảm biến vừa bật, sau đó hở suốt 2 giây
        assertFalse("Một gói báo nhầm không phải là đã chạm phím", starts(10))
        assertFalse(starts(MeasurementSessionRules.MIN_CONTACT_SAMPLES - 1))
        assertTrue(starts(MeasurementSessionRules.MIN_CONTACT_SAMPLES))
    }

    @Test
    fun touchingTheKeyNeverRestartsARunningOrFinishedSession() {
        assertFalse(MeasurementSessionRules.shouldAutoStart(running, isTimerRunning = true, mustLiftFingerFirst = false, contactSamples = MeasurementSessionRules.MIN_CONTACT_SAMPLES))
        assertFalse(
            "Mất tiếp xúc dưới 1 giây rồi chạm lại phải đo tiếp phiên cũ",
            MeasurementSessionRules.shouldAutoStart(running.copy(isEcgLeadContact = false), isTimerRunning = true, mustLiftFingerFirst = false, contactSamples = MeasurementSessionRules.MIN_CONTACT_SAMPLES)
        )
        assertFalse(
            MeasurementSessionRules.shouldAutoStart(HeartRateData(isSessionCompleted = true), isTimerRunning = false, mustLiftFingerFirst = false, contactSamples = MeasurementSessionRules.MIN_CONTACT_SAMPLES)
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

    // ---- Chưa đeo đồng hồ ----

    @Test
    fun waitingLongWithoutContactRemindsToWearTheWatch() {
        val waiting = HeartRateData(isArmed = true, isMeasuring = true)
        assertEquals("Hãy đeo đồng hồ", MeasurementSessionRules.waitedForContact(waiting).signalHint)
        assertEquals("Đã chạm thì thôi nhắc", "",
            MeasurementSessionRules.started(MeasurementSessionRules.waitedForContact(waiting), isBioActiveConnected = true).signalHint)
        assertEquals("Đang đo hoặc đã hủy chờ thì không nhắc", running, MeasurementSessionRules.waitedForContact(running))
        assertEquals(HeartRateData(), MeasurementSessionRules.waitedForContact(HeartRateData()))
    }

    @Test
    fun wearingTheWatchComesBeforeAnyOtherHint() {
        for (problem in SignalProblem.entries) {
            assertEquals("Hãy đeo đồng hồ", MeasurementSessionRules.signalHint(problem, seemsNotWorn = true))
        }
        assertEquals("Thả lỏng tay", MeasurementSessionRules.signalHint(SignalProblem.TREMOR, seemsNotWorn = false))
        val settling = MeasurementSessionRules.started(HeartRateData(), isBioActiveConnected = true)
        assertEquals("Hãy đeo đồng hồ", MeasurementSessionRules.settlingChecked(settling, null, seemsNotWorn = true).signalHint)
    }

    @Test
    fun liftingOffWithoutAHeartbeatBlamesTheMissingWatchNotTheFinger() {
        assertEquals("Nhấc tay quá sớm", MeasurementSessionRules.liftOffMessage(seemsNotWorn = false))
        assertEquals("Hãy đeo đồng hồ", MeasurementSessionRules.liftOffMessage(seemsNotWorn = true))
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

    @Test
    fun quickModeLetsTheScreenSleepUnlessMeasuring() {
        // Chế độ đo nhanh luôn đặt isEcgLeadContact = true, nên màn hình chờ từng sáng mãi
        val home = MeasurementSessionRules.listening(HeartRateData(activeModelId = "quick_heart_rate"), isQuick = true)
        assertFalse(MeasurementSessionRules.keepsScreenOn(home))
        assertTrue(MeasurementSessionRules.keepsScreenOn(home.copy(isSessionActive = true)))
    }

    @Test
    fun quickModeNoticesTheWatchIsTakenOff() {
        // isEcgLeadContact ở chế độ đo nhanh không phải tiếp xúc thật, nên không được dùng để bác cảm biến đeo tay
        val quick = MeasurementSessionRules.listening(HeartRateData(activeModelId = "quick_heart_rate"), isQuick = true)
        assertFalse(MeasurementSessionRules.ignoresOffBody(quick))
        assertFalse(MeasurementSessionRules.ignoresOffBody(quick.copy(isSessionActive = true)))
        assertTrue("Đang chạm phím đo ECG thì cảm biến đeo tay báo nhầm", MeasurementSessionRules.ignoresOffBody(running))
        assertFalse(MeasurementSessionRules.ignoresOffBody(HeartRateData()))
    }

    @Test
    fun modelCannotChangeWhileMeasuringOrAnalysing() {
        val recording = HeartRateData(isSessionActive = true, sessionElapsedSeconds = 12)
        assertFalse("Đổi giữa chừng sẽ mất phiên đang đo", MeasurementSessionRules.mayChangeModel(recording))
        assertFalse(MeasurementSessionRules.mayChangeModel(recording.copy(activeModelId = "quick_heart_rate")))
        assertFalse("Một phiên không được phân loại bằng hai model", MeasurementSessionRules.mayChangeModel(recording.copy(isSessionActive = false, sessionElapsedSeconds = 30)))
    }

    @Test
    fun modelCanChangeWhenNothingIsBeingMeasured() {
        assertTrue(MeasurementSessionRules.mayChangeModel(HeartRateData()))
        assertTrue(MeasurementSessionRules.mayChangeModel(HeartRateData(isArmed = true)))
        assertTrue(MeasurementSessionRules.mayChangeModel(HeartRateData(isCharging = true)))
        assertTrue(MeasurementSessionRules.mayChangeModel(HeartRateData(isSessionCompleted = true, sessionElapsedSeconds = 30)))
        // Đo nhanh xong mà không bắt được mạch: màn hình "Đeo chặt hơn" vẫn giữ số giây cũ
        assertTrue(MeasurementSessionRules.mayChangeModel(HeartRateData(isPoorFitOrFlatline = true, sessionElapsedSeconds = 5)))
    }
}
