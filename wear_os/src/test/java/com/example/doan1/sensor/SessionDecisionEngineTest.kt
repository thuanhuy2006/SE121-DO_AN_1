package com.example.doan1.sensor

import com.example.doan1.ml.AfibResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDecisionEngineTest {

    @Test
    fun testNarrowQrsAfibDetectedWhenEctopicRatioLow() {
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
    fun testBigeminyPvcNotMisclassifiedAsAfib() {
        // Bigeminy: 50% nhịp là PVC (ectopicRatio >= 0.30) dù R-R luân phiên ngắn-dài làm afibResult=true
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
                afibResult = AfibResult(isAfib = true, probability = 0.82f, latencyMs = 1L, isValid = true)
            )
        )
        assertEquals("V", result.aamiClass)
        assertFalse(result.isNormal)
    }

    @Test
    fun testLowSqiAndFewBeatsReturnInconclusiveI() {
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
        assertEquals("I", lowSqi.aamiClass)
        assertFalse(lowSqi.isNormal)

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
}
