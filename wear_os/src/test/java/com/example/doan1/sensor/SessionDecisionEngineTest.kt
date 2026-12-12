package com.example.doan1.sensor

import com.example.doan1.ml.AfibResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDecisionEngineTest {

    @Test
    fun testAfibDetected() {
        val counts = intArrayOf(35, 1, 0, 0, 0)
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 36,
                classCounts = counts,
                probSums = floatArrayOf(34.5f, 1.0f, 0.2f, 0.2f, 0.1f),
                confidenceSum = 36 * 92f,
                totalLatencyMs = 36 * 8L,
                avgBpm = 88,
                noiseRatio = 0.05f,
                sqiScore = 92,
                afibResult = AfibResult(isAfib = true, probability = 0.88f, latencyMs = 2L, isValid = true)
            )
        )
        assertEquals("AF", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testPvcThresholdTriggersClassV() {
        val counts = intArrayOf(30, 0, 4, 0, 0)
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 34,
                classCounts = counts,
                probSums = floatArrayOf(28f, 0.5f, 5.0f, 0.3f, 0.2f),
                confidenceSum = 34 * 90f,
                totalLatencyMs = 34 * 7L,
                avgBpm = 74,
                noiseRatio = 0.02f,
                sqiScore = 95,
                afibResult = AfibResult(isAfib = false, probability = 0.10f, latencyMs = 1L, isValid = true)
            )
        )
        assertEquals("V", result.aamiClass)
        assertEquals(2, result.classId)
        assertFalse(result.isNormal)
    }

    @Test
    fun testBigeminyPvcIsReportedAsV() {
        // Bigeminy: nhịp nào cũng kề PVC nên không còn khoảng R-R sạch, rung nhĩ không xét được
        val counts = intArrayOf(15, 0, 15, 0, 0)
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 30,
                classCounts = counts,
                probSums = floatArrayOf(15f, 0f, 15f, 0f, 0f),
                confidenceSum = 30 * 91f,
                totalLatencyMs = 30 * 7L,
                avgBpm = 72,
                noiseRatio = 0.03f,
                sqiScore = 94,
                afibResult = AfibResult(isValid = false)
            )
        )
        assertEquals("V", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testAfibWithManyPvcsReportsBoth() {
        // afibResult đã bỏ các khoảng R-R kề PVC, nên dương tính nghĩa là nhịp nền thật sự không đều
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 40,
                classCounts = intArrayOf(26, 0, 14, 0, 0),
                probSums = floatArrayOf(26f, 0f, 14f, 0f, 0f),
                confidenceSum = 40 * 91f,
                totalLatencyMs = 40 * 7L,
                avgBpm = 92,
                noiseRatio = 0.03f,
                sqiScore = 94,
                afibResult = AfibResult(isAfib = true, probability = 0.82f, latencyMs = 1L, isValid = true)
            )
        )
        assertEquals("AF", result.aamiClass)
        assertTrue("Phải nói cả số nhịp thất: ${result.simpleDescription}", result.simpleDescription.contains("14/40"))
    }

    @Test
    fun testIsolatedBeatsMentionOnlyVentricular() {
        val result = SessionDecisionEngine.evaluateSession(
            cleanInputWithBpm(72).copy(classCounts = intArrayOf(28, 1, 1, 0, 0))
        )
        assertEquals("N", result.aamiClass)
        assertTrue(result.label, result.label.contains("nhịp phụ đơn lẻ"))
        assertTrue(result.simpleDescription, result.simpleDescription.contains("1 nhịp sớm thất"))
    }

    @Test
    fun testSupraventricularAndFusionBeatsAreNotReportedAsConclusion() {
        // Model chưa đủ chính xác với nhịp S và F (DS2 Se_S 12.98%) nên không được thành kết luận của phiên
        for (counts in listOf(intArrayOf(24, 6, 0, 0, 0), intArrayOf(25, 0, 0, 5, 0))) {
            val result = SessionDecisionEngine.evaluateSession(cleanInputWithBpm(72).copy(classCounts = counts))
            assertEquals(result.label, "N", result.aamiClass)
            assertTrue(result.label, result.isNormal)
            assertFalse(result.label, result.label.contains("trên thất") || result.label.contains("hợp nhất"))
        }
    }

    @Test
    fun testLowSqiGivesLowConfidenceAndFewBeatsAreInconclusive() {
        val lowSqi = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 20,
                classCounts = intArrayOf(20, 0, 0, 0, 0),
                probSums = floatArrayOf(19f, 0.3f, 0.3f, 0.2f, 0.2f),
                confidenceSum = 20 * 80f,
                totalLatencyMs = 20 * 7L,
                avgBpm = 75,
                noiseRatio = 0.40f,
                sqiScore = 30,
                afibResult = AfibResult(isAfib = false, probability = 0.05f, latencyMs = 1L, isValid = true)
            )
        )
        // Sóng sạch đủ nhưng nhiều gai nhiễu: vẫn có kết luận, kèm độ tin cậy thấp
        assertEquals("N", lowSqi.aamiClass)
        assertTrue(lowSqi.isLowConfidence)
        assertFalse(lowSqi.isPoorSignal)

        val fewBeats = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 4,
                classCounts = intArrayOf(4, 0, 0, 0, 0),
                probSums = floatArrayOf(4f, 0f, 0f, 0f, 0f),
                confidenceSum = 360f,
                totalLatencyMs = 28L,
                avgBpm = 70,
                noiseRatio = 0.0f,
                sqiScore = 95,
                afibResult = AfibResult(isValid = false)
            )
        )
        assertEquals("I", fewBeats.aamiClass)
        assertFalse(fewBeats.isNormal)
    }

    @Test
    fun testNormalSinusRhythmReturnsNormalN() {
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 35,
                classCounts = intArrayOf(35, 0, 0, 0, 0),
                probSums = floatArrayOf(34f, 0.4f, 0.3f, 0.2f, 0.1f),
                confidenceSum = 35 * 96f,
                totalLatencyMs = 35 * 6L,
                avgBpm = 72,
                noiseRatio = 0.02f,
                sqiScore = 96,
                afibResult = AfibResult(isAfib = false, probability = 0.05f, latencyMs = 1L, isValid = true)
            )
        )
        assertEquals("N", result.aamiClass)
        assertEquals(0, result.classId)
        assertTrue(result.isNormal)
    }

    @Test
    fun testModelNotLoadedIsInconclusiveNotNormal() {
        // P0-4: Interpreter null -> moi nhip isValid=false, khong duoc ket luan "Nhip xoang binh thuong"
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 34,
                classCounts = intArrayOf(0, 0, 0, 0, 0),
                probSums = floatArrayOf(0f, 0f, 0f, 0f, 0f),
                confidenceSum = 0f,
                totalLatencyMs = 0L,
                avgBpm = 72,
                noiseRatio = 0.02f,
                sqiScore = 95,
                afibResult = AfibResult(isAfib = false, probability = 0.05f, latencyMs = 1L, isValid = true),
                invalidBeatCount = 34
            )
        )
        assertEquals("I", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testFewInvalidBeatsStillEvaluated() {
        // Duoi 20% nhip khong hop le van cho phep ket luan binh thuong
        val result = SessionDecisionEngine.evaluateSession(
            SessionDecisionInput(
                evaluatedCount = 34,
                classCounts = intArrayOf(32, 0, 0, 0, 0),
                probSums = floatArrayOf(31f, 0.3f, 0.3f, 0.2f, 0.2f),
                confidenceSum = 32 * 92f,
                totalLatencyMs = 32 * 8L,
                avgBpm = 72,
                noiseRatio = 0.02f,
                sqiScore = 95,
                afibResult = AfibResult(isAfib = false, probability = 0.05f, latencyMs = 1L, isValid = true),
                invalidBeatCount = 2
            )
        )
        assertEquals("N", result.aamiClass)
        assertTrue(result.isNormal)
    }

    private fun cleanInputWithBpm(bpm: Int) = SessionDecisionInput(
        evaluatedCount = 30,
        classCounts = intArrayOf(30, 0, 0, 0, 0),
        probSums = floatArrayOf(29f, 0.3f, 0.3f, 0.2f, 0.2f),
        confidenceSum = 30 * 90f,
        totalLatencyMs = 30 * 7L,
        avgBpm = bpm,
        noiseRatio = 0.02f,
        sqiScore = 95,
        afibResult = AfibResult(isAfib = false, probability = 0.05f, latencyMs = 1L, isValid = true)
    )

    @Test
    fun testZeroBpmIsInconclusiveNotNormal() {
        val result = SessionDecisionEngine.evaluateSession(cleanInputWithBpm(0))
        assertEquals("I", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testBpmBelow30IsInconclusive() {
        val result = SessionDecisionEngine.evaluateSession(cleanInputWithBpm(25))
        assertEquals("I", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testBpm45StillBradycardia() {
        val result = SessionDecisionEngine.evaluateSession(cleanInputWithBpm(45))
        assertEquals("Nhịp tim chậm", result.label)
    }

    private fun inputWithCleanSignal(cleanSeconds: Float, pvc: Int = 0, isAfib: Boolean = false) = SessionDecisionInput(
        evaluatedCount = 30,
        classCounts = intArrayOf(30 - pvc, 0, pvc, 0, 0),
        probSums = floatArrayOf(30f - pvc, 0f, pvc.toFloat(), 0f, 0f),
        confidenceSum = 30 * 92f,
        totalLatencyMs = 30 * 8L,
        avgBpm = 72,
        noiseRatio = 0f,
        sqiScore = 95,
        afibResult = AfibResult(isAfib = isAfib, probability = if (isAfib) 0.9f else 0.02f, latencyMs = 1L, isValid = true),
        cleanSeconds = cleanSeconds
    )

    @Test
    fun confidenceIsHighFromTwentyFiveCleanSeconds() {
        val enough = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(25f))
        assertEquals("N", enough.aamiClass)
        assertFalse(enough.isLowConfidence)

        val tooShort = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(24f))
        assertEquals("Dưới 25 giây vẫn ra kết quả", "N", tooShort.aamiClass)
        assertTrue("nhưng độ tin cậy thấp", tooShort.isLowConfidence)
        assertTrue(tooShort.simpleDescription, tooShort.simpleDescription.contains("24 giây"))
        assertTrue(tooShort.simpleDescription, tooShort.simpleDescription.contains(SessionDecisionEngine.LOW_CONFIDENCE_NOTE))
    }

    @Test
    fun abnormalFindingFromTenCleanSecondsIsReportedWithLowConfidence() {
        val pvc = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(12f, pvc = 5))
        assertEquals("V", pvc.aamiClass)
        assertTrue(pvc.isLowConfidence)
        assertEquals("AF", SessionDecisionEngine.evaluateSession(inputWithCleanSignal(12f, isAfib = true)).aamiClass)
        assertEquals("I", SessionDecisionEngine.evaluateSession(inputWithCleanSignal(9f, pvc = 5)).aamiClass)
        assertEquals("I", SessionDecisionEngine.evaluateSession(inputWithCleanSignal(9f, isAfib = true)).aamiClass)
    }

    @Test
    fun tooLittleCleanSignalIsReportedAsPoorSignal() {
        val result = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(9f))
        assertEquals("I", result.aamiClass)
        assertTrue(result.isPoorSignal)
        assertFalse("Không có kết luận thì không gắn độ tin cậy", result.isLowConfidence)
        assertEquals("Tín hiệu kém", result.label)
        assertFalse(result.isNormal)
    }

    @Test
    fun poorSignalAdviceFollowsTheKindOfNoise() {
        val tremor = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(9f).copy(tremorSeconds = 14f))
        assertTrue(tremor.simpleDescription, tremor.simpleDescription.contains("run"))
        assertTrue(tremor.adviceText, tremor.adviceText.contains("Thả lỏng tay"))
        val drift = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(9f).copy(tremorSeconds = 2f))
        assertTrue(drift.simpleDescription, drift.simpleDescription.contains("ngón tay"))
    }

    @Test
    fun modelFailureIsInconclusiveButNotAPoorSignal() {
        val result = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(30f).copy(invalidBeatCount = 20))
        assertEquals("I", result.aamiClass)
        assertFalse("Đo lại không sửa được lỗi mô hình", result.isPoorSignal)
        assertEquals("Không thể kết luận", result.label)
    }

    @Test
    fun normalResultSaysWhichPartOfTheRecordingWasSkipped() {
        val extended = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(26f).copy(recordedSeconds = 44f))
        assertEquals("N", extended.aamiClass)
        assertTrue(extended.simpleDescription, extended.simpleDescription.contains("bỏ qua 18 giây"))
        val clean = SessionDecisionEngine.evaluateSession(inputWithCleanSignal(30f))
        assertFalse(clean.simpleDescription, clean.simpleDescription.contains("bỏ qua"))
    }
}
