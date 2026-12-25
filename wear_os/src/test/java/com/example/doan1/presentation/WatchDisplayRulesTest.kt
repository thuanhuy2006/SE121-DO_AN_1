package com.example.doan1.presentation

import com.example.doan1.ml.AfibResult
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.sensor.HeartRateData
import com.example.doan1.sensor.MeasurementSessionRules
import com.example.doan1.sensor.SignalCheck
import com.example.doan1.sensor.SignalProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDisplayRulesTest {

    private val noAfib = AfibResult(isAfib = false, probability = 0.1f, isValid = true)
    private val normal = EcgClassificationResult(aamiClass = "N", label = "Nhịp xoang bình thường", isNormal = true)
    private val finished = HeartRateData(
        bpm = 72, isSessionCompleted = true, sessionElapsedSeconds = 30, afibResult = noAfib, classCounts = listOf(35, 1, 0, 0, 0)
    )

    // ---- Màn hình đo ----

    @Test
    fun homeScreenHasNoTextBesidesTheButton() {
        assertEquals(MeasurePrompt(), WatchDisplayRules.measurePrompt(HeartRateData()))
    }

    @Test
    fun chargingWatchSaysWhyTheButtonDoesNothing() {
        val prompt = WatchDisplayRules.measurePrompt(HeartRateData(isCharging = true, isOffBody = true))
        assertEquals("Tháo sạc để đo", prompt.text)
        assertFalse(prompt.showsFingerGuide)
    }

    @Test
    fun waitingForTheFingerShowsTheGuide() {
        val prompt = WatchDisplayRules.measurePrompt(HeartRateData(isArmed = true, isMeasuring = true))
        assertTrue(prompt.showsFingerGuide)
        assertEquals("Chạm giữ nút Home", prompt.text)
        assertFalse(prompt.isWarning)
    }

    @Test
    fun waitingLongSaysToWearTheWatchAndKeepsTheGuide() {
        val waiting = MeasurementSessionRules.waitedForContact(HeartRateData(isArmed = true, isMeasuring = true))
        assertEquals(MeasurePrompt("Hãy đeo đồng hồ", isWarning = true, showsFingerGuide = true), WatchDisplayRules.measurePrompt(waiting))
    }

    @Test
    fun losingContactShowsTheGuideAgainAsAWarning() {
        val recording = HeartRateData(isSessionActive = true, isMeasuring = true, isEcgLeadContact = false, sessionElapsedSeconds = 12)
        val prompt = WatchDisplayRules.measurePrompt(recording)
        assertTrue(prompt.showsFingerGuide)
        assertTrue(prompt.isWarning)
        assertEquals("Chạm lại nút Home", prompt.text)
    }

    @Test
    fun settlingAsksToHoldStillUntilThereIsSomethingToFix() {
        val settling = MeasurementSessionRules.started(HeartRateData(), isBioActiveConnected = true)
        assertEquals(MeasurePrompt("Giữ yên"), WatchDisplayRules.measurePrompt(settling))
        val shaky = MeasurementSessionRules.settlingChecked(settling, SignalCheck(SignalProblem.TREMOR, 1.6f))
        assertEquals(MeasurePrompt("Thả lỏng tay", isWarning = true), WatchDisplayRules.measurePrompt(shaky))
    }

    @Test
    fun cleanRecordingNeedsNoWords() {
        val recording = HeartRateData(isSessionActive = true, isEcgLeadContact = true, sessionElapsedSeconds = 8, bpm = 70)
        assertEquals(MeasurePrompt(), WatchDisplayRules.measurePrompt(recording))
        val moving = recording.copy(signalHint = MeasurementSessionRules.signalHint(SignalProblem.DRIFT))
        assertEquals(MeasurePrompt("Giữ yên ngón tay", isWarning = true), WatchDisplayRules.measurePrompt(moving))
    }

    @Test
    fun extendedRecordingAsksToKeepHolding() {
        val recording = HeartRateData(isSessionActive = true, isEcgLeadContact = true, sessionElapsedSeconds = 28)
        assertEquals(MeasurePrompt("Giữ thêm"), WatchDisplayRules.measurePrompt(MeasurementSessionRules.extended(recording)))
    }

    @Test
    fun analysingIsNotMistakenForTheHomeScreen() {
        val analysing = HeartRateData(isEcgLeadContact = true, isMeasuring = true, sessionElapsedSeconds = 30)
        assertTrue(WatchDisplayRules.isAnalysing(analysing))
        assertEquals("Đang phân tích", WatchDisplayRules.measurePrompt(analysing).text)
        assertFalse(WatchDisplayRules.isAnalysing(HeartRateData()))
        assertFalse(WatchDisplayRules.isAnalysing(finished))
    }

    @Test
    fun everyPromptFitsOnOneShortLine() {
        val recording = HeartRateData(isSessionActive = true, isEcgLeadContact = true, sessionElapsedSeconds = 8)
        val prompts = listOf(
            HeartRateData(isCharging = true), HeartRateData(isArmed = true), recording.copy(isEcgLeadContact = false),
            recording.copy(isSettling = true), MeasurementSessionRules.extended(recording),
            recording.copy(signalHint = MeasurementSessionRules.signalHint(SignalProblem.TREMOR)),
            recording.copy(signalHint = MeasurementSessionRules.signalHint(SignalProblem.DRIFT))
        ).map { WatchDisplayRules.measurePrompt(it).text }
        prompts.forEach { assertTrue(it, it.isNotEmpty() && it.length <= 18) }
    }

    // ---- Màn hình báo dừng phiên ----

    @Test
    fun noticePicturesTheFingerOnlyWhenTheFingerIsTheProblem() {
        assertTrue(WatchDisplayRules.noticeShowsFinger(MeasurementSessionRules.LEAD_OFF_ABORT_MESSAGE))
        assertTrue(WatchDisplayRules.noticeShowsFinger(MeasurementSessionRules.FLATLINE_ABORT_MESSAGE))
        assertFalse(WatchDisplayRules.noticeShowsFinger(MeasurementSessionRules.TAKEN_OFF_MESSAGE))
        assertFalse(WatchDisplayRules.noticeShowsFinger(MeasurementSessionRules.WEAR_WATCH_MESSAGE))
    }

    // ---- Màn hình kết quả ----

    @Test
    fun normalResultIsOneWordAndTwoFacts() {
        val view = WatchDisplayRules.resultView(normal, finished)
        assertEquals("72", view.bpmText)
        assertEquals("Bình thường", view.conclusion)
        assertEquals(ResultTone.GOOD, view.tone)
        assertEquals(
            listOf(ResultFact("Rung nhĩ", "Không thấy", ResultTone.GOOD), ResultFact("Nhịp thất", "0", ResultTone.GOOD)),
            view.facts
        )
        assertEquals("", view.note)
    }

    @Test
    fun unassessedAfibIsNeverShownAsAbsent() {
        val unknown = ResultFact("Rung nhĩ", "Chưa rõ", ResultTone.CAUTION)
        assertEquals(unknown, WatchDisplayRules.resultView(normal, finished.copy(afibResult = null)).facts.first())
        assertEquals(unknown, WatchDisplayRules.resultView(normal, finished.copy(afibResult = AfibResult(isValid = false))).facts.first())
    }

    @Test
    fun isolatedVentricularBeatsStayVisibleInANormalResult() {
        val few = normal.copy(label = "Nhịp xoang (Vài nhịp phụ đơn lẻ)")
        val view = WatchDisplayRules.resultView(few, finished.copy(classCounts = listOf(33, 0, 2, 0, 0)))
        assertEquals("Bình thường", view.conclusion)
        assertEquals(ResultFact("Nhịp thất", "2", ResultTone.CAUTION), view.facts.last())
    }

    @Test
    fun supraventricularBeatsAreNotReported() {
        // Model chưa đủ chính xác với nhịp S và F nên đồng hồ không nêu ra
        val view = WatchDisplayRules.resultView(normal, finished.copy(classCounts = listOf(20, 9, 0, 6, 0)))
        assertEquals("0", view.facts.last().value)
        assertEquals(2, view.facts.size)
    }

    @Test
    fun abnormalResultsNameTheFindingOnceAndSuggestADoctor() {
        val afib = WatchDisplayRules.resultView(
            normal.copy(aamiClass = "AF", label = "Nghi ngờ Rung nhĩ", isNormal = false),
            finished.copy(afibResult = AfibResult(isAfib = true, probability = 0.9f, isValid = true))
        )
        assertEquals("Nghi rung nhĩ", afib.conclusion)
        assertEquals(ResultTone.ALERT, afib.tone)
        assertTrue("Không để ô màu xanh cạnh kết luận màu đỏ khi không có gì thêm để nói", afib.facts.isEmpty())
        assertEquals("Nên hỏi bác sĩ", afib.note)

        val pvc = WatchDisplayRules.resultView(
            normal.copy(classId = 2, aamiClass = "V", label = "Ngoại tâm thu thất", isNormal = false),
            finished.copy(classCounts = listOf(30, 0, 4, 0, 0))
        )
        assertEquals("Ngoại tâm thu thất", pvc.conclusion)
        assertEquals(ResultFact("Nhịp thất", "4", ResultTone.ALERT), pvc.facts.last())
        assertEquals("Nên hỏi bác sĩ", pvc.note)
    }

    @Test
    fun ventricularBeatsStayVisibleNextToSuspectedAfib() {
        val view = WatchDisplayRules.resultView(
            normal.copy(aamiClass = "AF", label = "Nghi ngờ Rung nhĩ", isNormal = false), finished.copy(classCounts = listOf(30, 0, 3, 0, 0))
        )
        assertEquals(listOf(ResultFact("Nhịp thất", "3", ResultTone.CAUTION)), view.facts)
    }

    @Test
    fun slowAndFastRatesAreNamed() {
        val slow = WatchDisplayRules.resultView(normal.copy(label = "Nhịp tim chậm", isNormal = false), finished.copy(bpm = 44))
        assertEquals("Nhịp tim chậm", slow.conclusion)
        assertEquals(ResultTone.ALERT, slow.tone)
        assertEquals("", slow.note)
    }

    @Test
    fun lowConfidenceIsNotShownOnTheWatch() {
        val abnormal = normal.copy(aamiClass = "V", label = "Ngoại tâm thu thất", isNormal = false)
        assertEquals(WatchDisplayRules.resultView(abnormal, finished), WatchDisplayRules.resultView(abnormal.copy(isLowConfidence = true), finished))
        assertEquals("", WatchDisplayRules.resultView(normal.copy(isLowConfidence = true), finished).note)
    }

    @Test
    fun poorSignalHidesTheNumbersAndGivesOneTip() {
        val poor = EcgClassificationResult(
            aamiClass = "I", label = "Tín hiệu kém", isNormal = false, isPoorSignal = true, shortTip = "Thả lỏng tay"
        )
        val view = WatchDisplayRules.resultView(poor, finished)
        assertEquals("--", view.bpmText)
        assertEquals("Tín hiệu kém", view.conclusion)
        assertEquals(ResultTone.CAUTION, view.tone)
        assertTrue(view.facts.isEmpty())
        assertEquals("Thả lỏng tay, đo lại", view.note)
    }

    @Test
    fun inconclusiveResultHasNoFacts() {
        val view = WatchDisplayRules.resultView(
            EcgClassificationResult(aamiClass = "I", label = "Không thể kết luận", isNormal = false), finished
        )
        assertEquals("Chưa kết luận được", view.conclusion)
        assertEquals(ResultTone.CAUTION, view.tone)
        assertTrue(view.facts.isEmpty())
        assertEquals("Thử đo lại", view.note)
    }

    @Test
    fun quickHeartRateOnlyShowsTheRate() {
        val quick = finished.copy(activeModelId = "quick_heart_rate", afibResult = null)
        val view = WatchDisplayRules.resultView(normal, quick)
        assertEquals("Bình thường", view.conclusion)
        assertTrue(view.facts.isEmpty())
        assertEquals("Nhịp tim chậm", WatchDisplayRules.resultView(normal, quick.copy(bpm = 55)).conclusion)
        assertEquals("Nhịp tim nhanh", WatchDisplayRules.resultView(normal, quick.copy(bpm = 110)).conclusion)
    }

    @Test
    fun quickModeSaysItIsLookingForThePulse() {
        // Cảm biến quang cần khoảng 10 giây mới có nhịp đầu tiên; màn hình chỉ có "--" từng bị tưởng là treo
        val waiting = HeartRateData(activeModelId = "quick_heart_rate", isSessionActive = true, isEcgLeadContact = true)
        assertEquals("Đang tìm mạch", WatchDisplayRules.measurePrompt(waiting).text)
        assertEquals("", WatchDisplayRules.measurePrompt(waiting.copy(bpm = 70)).text)
        assertEquals("Màn hình đầu chỉ có nút đo", "", WatchDisplayRules.measurePrompt(waiting.copy(isSessionActive = false)).text)
    }

    @Test
    fun unsavedSessionIsReportedWithoutHidingTheAdvice() {
        assertEquals("", WatchDisplayRules.resultView(normal, finished).warning)
        assertEquals("Chưa lưu được", WatchDisplayRules.resultView(normal, finished.copy(isSaveFailed = true)).warning)
        val pvc = normal.copy(aamiClass = "V", label = "Ngoại tâm thu thất", isNormal = false)
        val view = WatchDisplayRules.resultView(pvc, finished.copy(isSaveFailed = true))
        assertEquals("Chưa lưu được", view.warning)
        assertEquals("Nên hỏi bác sĩ", view.note)
        val quick = finished.copy(activeModelId = "quick_heart_rate", isSaveFailed = true)
        assertEquals("Chưa lưu được", WatchDisplayRules.resultView(normal, quick).warning)
    }

    @Test
    fun saveFailureDoesNotCarryOverToTheNextSession() {
        val failed = finished.copy(isSaveFailed = true)
        assertFalse(MeasurementSessionRules.started(failed, isBioActiveConnected = true).isSaveFailed)
    }

    // ---- Hoạt hình ngón tay ----

    @Test
    fun fingerApproachesThenRestsOnTheKey() {
        val start = FingerGuideTimeline.at(0f)
        assertEquals(0f, start.approach, 1e-3f)
        assertEquals("Chưa chạm thì chưa có sóng", 0f, start.trace, 0f)
        val touch = FingerGuideTimeline.at(FingerGuideTimeline.TOUCH_AT)
        assertEquals(1f, touch.approach, 1e-3f)
        val steps = (0..100).map { FingerGuideTimeline.at(it / 100f) }
        assertTrue("Phải giữ yên hơn nửa vòng lặp, không phải bấm rồi nhả", steps.count { it.approach == 1f } > 50)
        steps.filter { it.approach < 1f }.forEach { assertEquals(0f, it.trace, 0f) }
        assertTrue(steps.zipWithNext().all { (a, b) -> b.trace >= a.trace })
    }

    @Test
    fun fingerLoopRestartsWithoutAJump() {
        assertEquals(0f, FingerGuideTimeline.at(0f).alpha, 1e-3f)
        assertEquals(0f, FingerGuideTimeline.at(1f).alpha, 1e-3f)
        assertEquals(1f, FingerGuideTimeline.at(0.6f).alpha, 1e-3f)
        assertEquals(1f, FingerGuideTimeline.at(1f).trace, 1e-3f)
    }
}
