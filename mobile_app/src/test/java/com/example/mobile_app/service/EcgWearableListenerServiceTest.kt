package com.example.mobile_app.service

import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.EcgStorageManager
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EcgWearableListenerServiceTest {

    @Test
    fun testBuildNotificationContent_normalSession() {
        val session = EcgSessionRecord(
            avgBpm = 75,
            diagnosisLabel = "Nhịp xoang ổn định (Tham khảo)",
            aamiClass = "N",
            confidence = 98.5f,
            isNormal = true,
            isAfib = false
        )

        val content = EcgWearableListenerNotificationHelper.formatNotificationText(session)
        assertTrue(content.contains("75 bpm"))
        assertTrue(content.contains("Nhịp xoang ổn định"))
        assertFalse(content.contains("Rung nhĩ"))
    }

    @Test
    fun testBuildNotificationContent_afibSession() {
        val session = EcgSessionRecord(
            avgBpm = 110,
            diagnosisLabel = "Gợi ý nhịp tim nhanh (Tham khảo)",
            aamiClass = "N",
            confidence = 88.0f,
            isNormal = true,
            isAfib = true,
            afibValid = true,
            afibProbability = 0.85f
        )

        val content = EcgWearableListenerNotificationHelper.formatNotificationText(session)
        assertTrue(content.contains("110 bpm"))
        assertTrue(content.contains("Nghi ngờ Rung nhĩ"))
    }

    @Test
    fun testBuildNotificationContent_abnormalVentricularSession() {
        val session = EcgSessionRecord(
            avgBpm = 82,
            diagnosisLabel = "Gợi ý nhịp sớm thất (Nhóm V - Tham khảo)",
            aamiClass = "V",
            confidence = 91.2f,
            isNormal = false
        )

        val content = EcgWearableListenerNotificationHelper.formatNotificationText(session)
        assertTrue(content.contains("82 bpm"))
        assertTrue(content.contains("Gợi ý nhịp sớm thất"))
    }
}
