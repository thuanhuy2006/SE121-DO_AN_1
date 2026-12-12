package com.example.mobile_app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class SessionAssessmentTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val sinus = EcgSessionRecord(aamiClass = "N", isNormal = true, afibValid = true, totalBeats = 36, avgBpm = 72)

    // --- Rung nhĩ ---

    @Test
    fun afibIsNotReportedAsLowRiskWhenItWasNeverAssessed() {
        assertEquals(AfibAssessment.NOT_ASSESSED, sinus.copy(afibValid = false, isAfib = false).afibAssessment())
    }

    @Test
    fun afibAssessmentFollowsTheWatchResult() {
        assertEquals(AfibAssessment.LOW, sinus.afibAssessment())
        assertEquals(AfibAssessment.SUSPECTED, sinus.copy(isAfib = true, afibProbability = 0.8f).afibAssessment())
    }

    @Test
    fun noisySessionHasNoAfibConclusion() {
        val noisy = sinus.copy(aamiClass = "I", isNormal = false, afibValid = true, isAfib = true)
        assertEquals(AfibAssessment.NOT_ASSESSED, noisy.afibAssessment())
    }

    @Test
    fun quickHeartRateHasNoAfibConclusion() {
        assertEquals(AfibAssessment.NOT_ASSESSED, sinus.copy(activeModelId = "quick_heart_rate").afibAssessment())
    }

    @Test
    fun afibValidityComesFromTheWatchPacketAndSurvivesStorage() {
        val packet = JSONObject().apply {
            put("id", "session_5")
            put("timestamp", 5_000_000L)
            put("aamiClass", "N")
            put("isNormal", true)
            put("isAfib", false)
            put("afibProbability", 0.0)
            put("afibValid", false)
        }
        val parsed = EcgStorageManager.parseWatchSessionPacket(packet)
        assertFalse(parsed.afibValid)

        EcgStorageManager(folder.root).upsertSession(parsed)
        assertFalse(EcgStorageManager(folder.root).loadSessions().single().afibValid)

        packet.put("afibValid", true).put("id", "session_6").put("timestamp", 6_000_000L)
        EcgStorageManager(folder.root).upsertSession(EcgStorageManager.parseWatchSessionPacket(packet))
        assertTrue(EcgStorageManager(folder.root).loadSessions().first { it.id == "session_6" }.afibValid)
    }

    // --- Nhóm lịch sử ---

    @Test
    fun normalQuickHeartRateIsCountedAsNormal() {
        val quick = EcgSessionRecord(aamiClass = "HR", isNormal = true, activeModelId = "quick_heart_rate", durationSeconds = 5)
        assertEquals(SessionOutcome.NORMAL, quick.outcome())
        assertEquals(SessionOutcome.ATTENTION, quick.copy(isNormal = false, diagnosisLabel = "Nhịp tim cao").outcome())
    }

    @Test
    fun outcomeSeparatesNormalAttentionAndInconclusive() {
        assertEquals(SessionOutcome.NORMAL, sinus.outcome())
        assertEquals(SessionOutcome.ATTENTION, sinus.copy(aamiClass = "V", isNormal = false).outcome())
        assertEquals(SessionOutcome.ATTENTION, sinus.copy(isAfib = true).outcome())
        assertEquals(SessionOutcome.INCONCLUSIVE, sinus.copy(aamiClass = "I", isNormal = false).outcome())
    }

    // --- Dòng kết luận dưới dải sóng ---

    @Test
    fun waveformIsOnlyCalledCleanForANormalSession() {
        assertEquals(WaveformNote.NO_ABNORMAL_BEAT, sinus.waveformNote())
        assertEquals(
            "Phiên không kết luận được thì không được ghi là bình thường",
            WaveformNote.INCONCLUSIVE, sinus.copy(aamiClass = "I", isNormal = false).waveformNote()
        )
        assertEquals(
            "Rung nhĩ không có nhịp ngoại tâm thu nhưng không phải nhịp đều",
            WaveformNote.SEE_RESULT, sinus.copy(aamiClass = "AF", isNormal = false, isAfib = true).waveformNote()
        )
        assertEquals(WaveformNote.SEE_RESULT, sinus.copy(isNormal = false, diagnosisLabel = "Nhịp tim nhanh").waveformNote())
        assertEquals(
            WaveformNote.ABNORMAL_BEATS,
            sinus.copy(abnormalBeats = listOf(AbnormalBeatMarker(aamiClass = "V"))).waveformNote()
        )
    }

    // --- Biên độ sóng ---

    @Test
    fun newPacketsCarryMillivoltsAndOldOnesAreConverted() {
        val packet = JSONObject().apply {
            put("id", "session_7")
            put("timestamp", 7_000_000L)
            put("fullWaveform", JSONArray(listOf(0.0, 1.5, -0.4)))
            put("waveformUnit", "mV")
        }
        val modern = EcgStorageManager.parseWatchSessionPacket(packet)
        assertEquals(listOf(0.0f, 1.5f, -0.4f), modern.waveformMillivolts())

        // Bản cũ lưu 0.5 + mV / 0.90
        packet.put("fullWaveform", JSONArray(listOf(0.5, 0.95, 0.05))).remove("waveformUnit")
        val legacy = EcgStorageManager.parseWatchSessionPacket(packet).waveformMillivolts()
        listOf(0.0f, 0.405f, -0.405f).zip(legacy).forEach { (want, got) -> assertEquals(want, got, 1e-3f) }
    }

    @Test
    fun waveformUnitSurvivesStorage() {
        val record = sinus.copy(id = "session_8", fullWaveform = listOf(0.0f, 1.5f, -0.4f), isWaveformInMillivolts = true)
        EcgStorageManager(folder.root).upsertSession(record)
        assertEquals(listOf(0.0f, 1.5f, -0.4f), EcgStorageManager(folder.root).loadSessions().single().waveformMillivolts())
    }

    private fun wave(rMv: Float, seconds: Int = 30): MutableList<Float> =
        MutableList(seconds * 120) { i -> if (i % 100 in 40..42) rMv else 0.02f }

    @Test
    fun displayRangeFitsTallRPeaks() {
        assertTrue(displayHalfRangeMv(wave(1.8f), 120) >= 1.8f)
        assertTrue("Sóng nhỏ phải được phóng to", displayHalfRangeMv(wave(0.3f), 120) <= 0.6f)
    }

    @Test
    fun displayRangeFitsASingleLargeVentricularBeat() {
        val wave = wave(0.6f)
        for (i in 1500..1515) wave[i] = -1.5f
        assertTrue(displayHalfRangeMv(wave, 120) >= 1.5f)
    }

    @Test
    fun displayRangeIsNotRuinedByOneContactSpike() {
        val wave = wave(0.4f)
        wave[10] = 2.5f
        assertTrue("Một cú nhiễu không được làm cả dải sóng bị bẹp", displayHalfRangeMv(wave, 120) <= 1.4f)
    }

    // --- Nhịp bất thường không kèm đoạn sóng ---

    @Test
    fun beatWithoutSnippetIsCutFromTheSessionWaveform() {
        val record = sinus.copy(fullWaveform = wave(1.0f), isWaveformInMillivolts = true, waveformSampleRateHz = 120)
        val snippet = record.snippetFor(AbnormalBeatMarker(peakSampleIndex = 1041))
        assertEquals("Cửa sổ [R-250 ms, R+305 ms) tại 120 Hz", 67, snippet.size)
        val peakAt = snippet.indices.maxByOrNull { snippet[it] } ?: -1
        assertTrue("Đỉnh phải nằm cách đầu đoạn khoảng 30 mẫu (thực tế $peakAt)", abs(peakAt - 30) <= 2)
        assertEquals(1.0f, snippet.max(), 1e-3f)
        assertEquals(0.0f, snippet.min(), 1e-3f)
    }

    @Test
    fun beatWithItsOwnSnippetIsUsedAsIs() {
        val own = List(200) { it / 200f }
        assertEquals(own, sinus.snippetFor(AbnormalBeatMarker(beatSnippet = own)))
    }

    // --- Tín hiệu kém ---

    @Test
    fun poorSignalSessionKeepsItsReasonThroughStorage() {
        val packet = JSONObject().apply {
            put("id", "session_6")
            put("timestamp", 6_000_000L)
            put("aamiClass", "I")
            put("diagnosisLabel", "Tín hiệu kém")
            put("isNormal", false)
            put("poorSignal", true)
            put("summary", "Chỉ có 12 giây sóng đủ rõ.")
            put("advice", "Thả lỏng tay.")
        }
        val parsed = EcgStorageManager.parseWatchSessionPacket(packet)
        assertTrue(parsed.isPoorSignal)
        assertEquals(SessionOutcome.INCONCLUSIVE, parsed.outcome())
        assertEquals("Chỉ có 12 giây sóng đủ rõ.", parsed.resultSummary)

        EcgStorageManager(folder.root).upsertSession(parsed)
        val stored = EcgStorageManager(folder.root).loadSessions().single()
        assertTrue(stored.isPoorSignal)
        assertEquals("Thả lỏng tay.", stored.resultAdvice)
    }

    @Test
    fun lowConfidenceResultKeepsItsFlagThroughStorage() {
        val packet = JSONObject().apply {
            put("id", "session_lc")
            put("timestamp", 7_000_000L)
            put("aamiClass", "N")
            put("diagnosisLabel", "Nhịp xoang bình thường")
            put("isNormal", true)
            put("lowConfidence", true)
        }
        val parsed = EcgStorageManager.parseWatchSessionPacket(packet)
        assertEquals("Thấp", parsed.confidenceLevel())

        EcgStorageManager(folder.root).upsertSession(parsed)
        val stored = EcgStorageManager(folder.root).loadSessions().single()
        assertTrue(stored.isLowConfidence)
        assertEquals("Thấp", stored.confidenceLevel())
        assertEquals("Phiên cũ không có trường này: độ tin cậy cao", "Cao", stored.copy(isLowConfidence = false).confidenceLevel())
        assertEquals("Không kết luận thì không có độ tin cậy", null, stored.copy(aamiClass = "I").confidenceLevel())
    }

    @Test
    fun noiseLevelsOfEverySecondAreKeptThroughStorage() {
        val packet = JSONObject().apply {
            put("id", "session_7")
            put("timestamp", 7_000_000L)
            put("aamiClass", "I")
            put("poorSignal", true)
            put("noise", JSONObject().apply {
                put("tremorLimit", 0.04)
                put("driftLimit", 0.31)
                put("settlingSeconds", 6)
                put("tremorPerSecond", org.json.JSONArray(listOf(0.052, 0.047, 0.031)))
                put("driftPerSecond", org.json.JSONArray(listOf(0.1, 0.12, 0.4)))
            })
        }
        val parsed = EcgStorageManager.parseWatchSessionPacket(packet)
        val noise = parsed.noise!!
        assertEquals(0.04f, noise.tremorLimit, 1e-6f)
        assertEquals(6, noise.settlingSeconds)
        assertEquals(listOf(0.052f, 0.047f, 0.031f), noise.tremorPerSecond)

        EcgStorageManager(folder.root).upsertSession(parsed)
        val stored = EcgStorageManager(folder.root).loadSessions().single().noise!!
        assertEquals(0.31f, stored.driftLimit, 1e-6f)
        assertEquals(listOf(0.1f, 0.12f, 0.4f), stored.driftPerSecond)
        assertEquals(listOf(0.052f, 0.047f, 0.031f), stored.tremorPerSecond)
    }

    @Test
    fun sessionFromAnOlderWatchHasNoNoiseLevels() {
        val packet = JSONObject().apply { put("id", "session_8"); put("timestamp", 8_000_000L); put("aamiClass", "N") }
        assertEquals(null, EcgStorageManager.parseWatchSessionPacket(packet).noise)
    }

    @Test
    fun poorSignalAndInconclusiveHaveDifferentTitles() {
        val (poorTitle, _) = getFriendlyDiagnosis("I", "Tín hiệu kém")
        assertTrue(poorTitle, poorTitle.contains("Tín hiệu kém"))
        val (otherTitle, _) = getFriendlyDiagnosis("I", "Không thể kết luận")
        assertTrue(otherTitle, otherTitle.contains("Không thể kết luận"))
    }
}
