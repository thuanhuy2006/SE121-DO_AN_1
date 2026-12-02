package com.example.mobile_app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EcgDataModelsTest {
    @Test
    fun testAbnormalBeatMarkerCreationAndFields() {
        val marker = AbnormalBeatMarker(
            peakSampleIndex = 360,
            timestampMs = 1700000000000L,
            classId = 2,
            aamiClass = "V",
            confidence = 0.88f,
            label = "Ngoại tâm thu thất (PVC)",
            beatSnippet = List(200) { 0.5f }
        )

        assertEquals(360, marker.peakSampleIndex)
        assertEquals("V", marker.aamiClass)
        assertEquals(2, marker.classId)
        assertEquals(0.88f, marker.confidence, 0.001f)
        assertEquals(200, marker.beatSnippet.size)
    }

    @Test
    fun testEcgSessionRecordWithFullWaveformAndAbnormalBeats() {
        val abnormal = AbnormalBeatMarker(
            peakSampleIndex = 720,
            timestampMs = 1700000002000L,
            classId = 1,
            aamiClass = "S",
            confidence = 0.79f,
            label = "Ngoại tâm thu trên thất (SVEB)"
        )

        val fullWave = List(5400) { 0.5f }
        val record = EcgSessionRecord(
            id = "test-session-1",
            fullWaveform = fullWave,
            abnormalBeats = listOf(abnormal),
            totalBeats = 35,
            avgBpm = 75,
            isNormal = false
        )

        assertEquals("test-session-1", record.id)
        assertEquals(5400, record.fullWaveform.size)
        assertEquals(1, record.abnormalBeats.size)
        assertEquals("S", record.abnormalBeats[0].aamiClass)
    }

    @Test
    fun testSymptomsDefaultEmptyAndExplicitValues() {
        val defaultRecord = EcgSessionRecord()
        assertTrue(defaultRecord.symptoms.isEmpty())

        val recordWithSymptoms = EcgSessionRecord(
            symptoms = listOf("Đánh trống ngực", "Mệt mỏi")
        )
        assertEquals(2, recordWithSymptoms.symptoms.size)
        assertTrue(recordWithSymptoms.symptoms.contains("Đánh trống ngực"))
        assertTrue(recordWithSymptoms.symptoms.contains("Mệt mỏi"))
    }

    @Test
    fun testFriendlyDiagnosisAfibAndHeartRateBounds() {
        val (afTitle, afDesc) = getFriendlyDiagnosis("AF", "Nghi ngờ Rung nhĩ")
        assertTrue(afTitle.contains("Rung nhĩ"))
        assertTrue(afDesc.contains("tham khảo"))

        val (slowTitle, _) = getFriendlyDiagnosis("N", "Nhịp tim chậm")
        assertTrue(slowTitle.contains("chậm"))

        val (fastTitle, _) = getFriendlyDiagnosis("N", "Nhịp tim nhanh")
        assertTrue(fastTitle.contains("nhanh"))

        val (normalTitle, _) = getFriendlyDiagnosis("N", "Nhịp xoang bình thường")
        assertTrue(normalTitle.contains("Nhịp xoang"))
    }
}
