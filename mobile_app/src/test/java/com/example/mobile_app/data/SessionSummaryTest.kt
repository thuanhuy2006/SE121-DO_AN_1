package com.example.mobile_app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSummaryTest {

    private val normal = EcgSessionRecord(
        aamiClass = "N", diagnosisLabel = "Nhịp xoang bình thường", isNormal = true, afibValid = true,
        totalBeats = 36, avgBpm = 72, classDistribution = mapOf("N" to 36)
    )
    private val poor = normal.copy(
        aamiClass = "I", diagnosisLabel = "Tín hiệu kém", isNormal = false, isPoorSignal = true, resultAdvice = "Thả lỏng tay."
    )

    @Test
    fun normalSessionHasNothingToHighlight() {
        val summary = normal.summary()
        assertEquals("Nhịp tim bình thường", summary.title)
        assertEquals(SummaryTone.GOOD, summary.tone)
        assertEquals(72, summary.bpm)
        assertTrue(summary.highlights.isEmpty())
    }

    @Test
    fun abnormalConclusionsAreNamedInPlainWords() {
        val afib = normal.copy(aamiClass = "AF", diagnosisLabel = "Nghi ngờ Rung nhĩ", isNormal = false, isAfib = true).summary()
        assertEquals("Nghi ngờ rung nhĩ", afib.title)
        assertEquals(SummaryTone.ALERT, afib.tone)
        val pvc = normal.copy(aamiClass = "V", isNormal = false, classDistribution = mapOf("N" to 30, "V" to 5)).summary()
        assertEquals("Ngoại tâm thu thất", pvc.title)
        assertEquals(listOf("5 nhịp thất"), pvc.highlights)
        assertEquals("Nhịp tim chậm", normal.copy(diagnosisLabel = "Nhịp tim chậm", isNormal = false, avgBpm = 45).summary().title)
        assertEquals("Nhịp tim nhanh", normal.copy(diagnosisLabel = "Nhịp tim nhanh", isNormal = false, avgBpm = 120).summary().title)
    }

    @Test
    fun suspectedAfibIsNeverHiddenBehindANormalLabel() {
        val summary = normal.copy(isAfib = true).summary()
        assertEquals("Nghi ngờ rung nhĩ", summary.title)
        assertEquals(SummaryTone.ALERT, summary.tone)
    }

    @Test
    fun unassessedAfibIsSaidOnlyWhenTheSessionHasAConclusion() {
        assertEquals(listOf("Chưa đánh giá được rung nhĩ"), normal.copy(afibValid = false).summary().highlights)
        assertTrue(poor.copy(afibValid = false).summary().highlights.isEmpty())
    }

    @Test
    fun isolatedVentricularBeatsAreHighlighted() {
        val summary = normal.copy(
            diagnosisLabel = "Nhịp xoang (Vài nhịp phụ đơn lẻ)", classDistribution = mapOf("N" to 34, "V" to 2)
        ).summary()
        assertEquals("Nhịp tim bình thường", summary.title)
        assertEquals(listOf("2 nhịp thất"), summary.highlights)
        assertFalse("Có nhịp thất thì không được nói không thấy gì", summary.message.contains("Không thấy"))
    }

    @Test
    fun supraventricularBeatsAreNotHighlighted() {
        assertTrue(normal.copy(classDistribution = mapOf("N" to 30, "S" to 5, "F" to 2)).summary().highlights.isEmpty())
    }

    @Test
    fun lowConfidenceAndSkippedNoiseAreKept() {
        val summary = normal.copy(
            isLowConfidence = true,
            resultSummary = "Sóng ổn định. Đã bỏ qua 8 giây sóng nhiễu; nhịp bất thường nếu có trong đoạn đó không được xét."
        ).summary()
        assertEquals(listOf("Độ tin cậy thấp, nên đo lại", "8 giây sóng nhiễu không được xét"), summary.highlights)
    }

    @Test
    fun poorSignalHidesTheRateAndTellsHowToMeasureAgain() {
        val summary = poor.summary()
        assertEquals("Tín hiệu kém, cần đo lại", summary.title)
        assertEquals(SummaryTone.CAUTION, summary.tone)
        assertEquals(null, summary.bpm)
        assertEquals("Thả lỏng tay.", summary.message)
        assertTrue("Bản đồng hồ cũ không gửi lời khuyên", poor.copy(resultAdvice = "").summary().message.contains("đo lại"))
        val failed = poor.copy(diagnosisLabel = "Không thể kết luận", isPoorSignal = false).summary()
        assertEquals("Không thể kết luận", failed.title)
    }

    @Test
    fun quickHeartRateIsJudgedByTheRateOnly() {
        val quick = EcgSessionRecord(activeModelId = "quick_heart_rate", aamiClass = "HR", isNormal = true, avgBpm = 72)
        assertEquals("Nhịp tim bình thường", quick.summary().title)
        assertTrue(quick.summary().highlights.isEmpty())
        assertEquals(SummaryTone.CAUTION, quick.copy(avgBpm = 52).summary().tone)
        assertEquals("Nhịp tim nhanh", quick.copy(avgBpm = 120).summary().title)
        assertEquals("Không đo được nhịp tim", quick.copy(avgBpm = 0).summary().title)
    }

    @Test
    fun messagesStayShort() {
        listOf(
            normal, normal.copy(aamiClass = "AF", isAfib = true, isNormal = false), normal.copy(aamiClass = "V", isNormal = false),
            normal.copy(diagnosisLabel = "Nhịp tim chậm", isNormal = false), normal.copy(diagnosisLabel = "Nhịp tim nhanh", isNormal = false)
        ).forEach { assertTrue(it.summary().message, it.summary().message.length <= 70) }
    }
}
