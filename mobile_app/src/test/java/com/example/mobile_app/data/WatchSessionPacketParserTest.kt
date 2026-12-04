package com.example.mobile_app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kiểm thử định dạng gói phiên đo Watch -> Phone (P3-1).
 * Cần org.json thật trên classpath test (testImplementation(libs.org.json)).
 */
class WatchSessionPacketParserTest {

    private fun ecgPacket() = JSONObject().apply {
        put("id", "session_1700000000000")
        put("timestamp", 1_700_000_000_000L)
        put("durationSeconds", 30)
        put("totalBeats", 34)
        put("avgBpm", 72)
        put("diagnosisLabel", "Ngoại tâm thu thất")
        put("aamiClass", "V")
        put("confidence", 88.5)
        put("isNormal", false)
        put("activeModelId", "ecg_1d_cnn")
        put("probabilities", JSONArray(listOf(0.1, 0.05, 0.8, 0.03, 0.02)))
        put("classDistribution", JSONObject().apply {
            put("N", 30); put("S", 0); put("V", 4); put("F", 0); put("Q", 0)
        })
        put("abnormalBeats", JSONArray().apply {
            put(JSONObject().apply {
                put("peakIndex", 360)
                put("classId", 2)
                put("aamiClass", "V")
                put("confidence", 91.0)
                put("beatSnippet", JSONArray(listOf(0.1, 0.5, 0.9)))
            })
        })
        put("symptoms", JSONArray(listOf("Hồi hộp", "")))
    }

    @Test
    fun parsesEcgSessionFields() {
        val record = EcgStorageManager.parseWatchSessionPacket(ecgPacket())
        assertEquals("session_1700000000000", record.id)
        assertEquals(72, record.avgBpm)
        assertEquals("V", record.aamiClass)
        assertEquals(4, record.classDistribution["V"])
        assertEquals(1, record.abnormalBeats.size)
        assertEquals(360, record.abnormalBeats[0].peakSampleIndex)
        assertEquals(3, record.abnormalBeats[0].beatSnippet.size)
        // Triệu chứng rỗng bị bỏ
        assertEquals(listOf("Hồi hộp"), record.symptoms)
    }

    @Test
    fun quickHeartRatePacketHasNoAamiCounts() {
        val packet = JSONObject().apply {
            put("timestamp", 1_700_000_100_000L)
            put("durationSeconds", 5)
            put("avgBpm", 64)
            put("aamiClass", "HR")
            put("classDistribution", JSONObject().apply {
                put("N", 0); put("S", 0); put("V", 0); put("F", 0); put("Q", 0)
            })
        }
        val record = EcgStorageManager.parseWatchSessionPacket(packet)
        // Không có activeModelId: suy ra từ thời lượng 5s
        assertEquals("quick_heart_rate", record.activeModelId)
        assertEquals("session_1700000100000", record.id)
        assertTrue(record.classDistribution.values.all { it == 0 })
    }

    @Test
    fun legacySimulatedSessionIsRecognised() {
        assertTrue(EcgStorageManager.isLegacySimulatedSession(ecgPacket().apply { put("isSimulated", true) }))
        // Bản watch hiện tại không còn gửi trường này
        assertFalse(EcgStorageManager.isLegacySimulatedSession(ecgPacket()))
        assertFalse(EcgStorageManager.isLegacySimulatedSession(ecgPacket().apply { put("isSimulated", false) }))
    }

    @Test
    fun quickHeartRateIgnoresDrawnWaveformFromOldWatch() {
        val packet = JSONObject().apply {
            put("timestamp", 1_700_000_200_000L)
            put("durationSeconds", 5)
            put("activeModelId", "quick_heart_rate")
            put("sampleSnippet", JSONArray(List(200) { 0.5 }))
        }
        assertTrue(EcgStorageManager.parseWatchSessionPacket(packet).sampleWaveformSnippet.isEmpty())
    }

    @Test
    fun missingFieldsAreNotReplacedByInventedResults() {
        val record = EcgStorageManager.parseWatchSessionPacket(
            JSONObject().apply { put("timestamp", 1_700_000_300_000L) }
        )
        assertFalse(record.isNormal)
        assertEquals("I", record.aamiClass)
        assertEquals(0, record.avgBpm)
        assertEquals(0, record.sqiScore)
        assertTrue(record.probabilities.isEmpty())
        assertTrue(record.sampleWaveformSnippet.isEmpty())
    }
}
