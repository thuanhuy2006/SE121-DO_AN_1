package com.example.doan1.sensor

import com.example.doan1.ml.EcgClassificationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBeatAnalyzerTest {

    /** Nhịp có đỉnh R tại 90; [mark] nằm ở mẫu 0 để model giả nhận ra nhịp nào là nhịp nào */
    private fun beat(index: Int, mark: Float = 0.2f, peak: Float = 1f) =
        SessionBeat(FloatArray(200) { j -> if (j == 0) mark else if (j == 90) peak else 0.3f }, 300 * index + 300)

    private fun result(classId: Int) = EcgClassificationResult(
        classId = classId, isNormal = classId == 0, probabilities = FloatArray(5) { if (it == classId) 1f else 0f }
    )

    private val noContext: (Array<FloatArray>) -> List<EcgClassificationResult>? = { null }

    @Test
    fun beatsSkippedByTheLiveLoopAreStillClassifiedInTheRightPlace() {
        val beats = List(10) { beat(it, mark = if (it == 1) 0.9f else 0.2f) }
        // Luồng nền bỏ sót nhịp 1 và 2; các nhịp 0, 3, 4 đã có kết quả
        val live = listOf(0, 3, 4).map { AnalyzedBeat(beats[it], result(0)) }
        var classified = 0
        val analyzer = SessionBeatAnalyzer({ classified++; result(if (it[0] > 0.5f) 2 else 0) }, noContext)

        val analysis = analyzer.analyze(beats, live)

        assertEquals("Mỗi nhịp đúng một kết quả, theo thứ tự đo", beats, analysis.beats.map { it.beat })
        assertEquals("Nhịp 1 bị bỏ sót phải được phân loại", listOf(0, 2, 0, 0), analysis.beats.take(4).map { it.result.classId })
        assertEquals("Không chạy lại nhịp đã có kết quả", 7, classified)
    }

    @Test
    fun invertedSessionIsFlippedAsAWholeAndReclassified() {
        val beats = List(10) { beat(it, peak = 0f) }
        val seenPeaks = mutableListOf<Float>()
        val analyzer = SessionBeatAnalyzer({ seenPeaks += it[90]; result(0) }, noContext)

        val analysis = analyzer.analyze(beats, beats.map { AnalyzedBeat(it, result(2)) })

        assertTrue(analysis.isInverted)
        assertEquals("Kết quả tính trên nhịp ngược chiều phải bỏ, chạy lại hết", List(10) { 1f }, seenPeaks)
        assertTrue(analysis.beats.all { it.result.classId == 0 })
        assertEquals("Sóng lưu và hiển thị vẫn là sóng gốc", 0f, analysis.beats[0].beat.samples[90], 0f)
    }

    @Test
    fun aFewNegativeBeatsAreKeptNegative() {
        val beats = List(10) { beat(it, peak = if (it < 3) 0f else 1f) }
        val seenPeaks = mutableListOf<Float>()
        val analysis = SessionBeatAnalyzer({ seenPeaks += it[90]; result(0) }, noContext).analyze(beats, emptyList())
        assertFalse(analysis.isInverted)
        assertEquals(listOf(0f, 0f, 0f, 1f), seenPeaks.take(4))
    }

    @Test
    fun contextStageReplacesThePerBeatResult() {
        val beats = List(10) { beat(it) }
        val analyzer = SessionBeatAnalyzer({ result(0) }, { rows ->
            assertEquals(BeatContextFeatures.NUM_FEATURES, rows[0].size)
            rows.indices.map { result(if (it == 4) 1 else 0) }
        })
        assertEquals(1, analyzer.analyze(beats, emptyList()).beats[4].result.classId)
    }

    @Test
    fun contextStageIsSkippedWhenAnyBeatHasNoRealInference() {
        // Xác suất 0 của nhịp lỗi sẽ làm lệch nhịp nền; phiên này do SessionDecisionEngine xử lý là không kết luận
        val beats = List(10) { beat(it) }
        var contextCalls = 0
        val analyzer = SessionBeatAnalyzer({ EcgClassificationResult(isValid = false, isNormal = false) }, { contextCalls++; null })
        val analysis = analyzer.analyze(beats, emptyList())
        assertEquals(0, contextCalls)
        assertTrue(analysis.beats.none { it.result.isValid })
    }

    @Test
    fun emptySession() {
        assertTrue(SessionBeatAnalyzer({ result(0) }, noContext).analyze(emptyList(), emptyList()).beats.isEmpty())
    }
}
