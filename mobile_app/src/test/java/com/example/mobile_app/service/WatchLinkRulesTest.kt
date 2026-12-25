package com.example.mobile_app.service

import com.example.mobile_app.data.LiveEcgPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLinkRulesTest {

    private val now = 1_000_000L

    @Test
    fun recentMessageFromTheWatchMeansConnected() {
        assertTrue(WatchLinkRules.isConnected(lastLiveAtMs = now - 9_000, nowMs = now, hasReachableNode = false))
    }

    @Test
    fun silentWatchWithoutReachableNodeIsDisconnected() {
        // Đồng hồ gửi /watch_status mỗi 4-8 giây khi app mở: im 25 giây là đã tắt hoặc ra khỏi tầm
        assertFalse(WatchLinkRules.isConnected(lastLiveAtMs = now - 25_001, nowMs = now, hasReachableNode = false))
        assertFalse("Chưa từng nhận gì từ đồng hồ", WatchLinkRules.isConnected(0L, now, hasReachableNode = false))
    }

    @Test
    fun pairedWatchWithAppClosedIsStillReachable() {
        assertTrue(WatchLinkRules.isConnected(lastLiveAtMs = 0L, nowMs = now, hasReachableNode = true))
    }

    @Test
    fun disconnectingLastsUntilTheUserConnectsAgain() {
        assertTrue(WatchLinkRules.mayConnect(isDisconnectedByUser = false, isUserRequest = false))
        assertFalse("App không được tự nối lại sau khi bấm Ngắt", WatchLinkRules.mayConnect(isDisconnectedByUser = true, isUserRequest = false))
        assertTrue(WatchLinkRules.mayConnect(isDisconnectedByUser = true, isUserRequest = true))
    }

    @Test
    fun losingTheWatchAlsoClearsTheMeasurementInProgress() {
        val packet = LiveEcgPacket(
            isWatchConnected = true, connectedDeviceName = "Galaxy Watch 7", isMeasuring = true, isSessionActive = true,
            sessionElapsedSeconds = 12, isEcgLeadContact = true, bpm = 71, activeModelId = "ecg_tiny_cnn"
        )
        val after = WatchLinkRules.disconnected(packet, "Mất kết nối")
        assertFalse(after.isWatchConnected)
        assertFalse("Không được hiện 'đang đo' mãi khi đồng hồ đã tắt", after.isMeasuring || after.isSessionActive || after.isEcgLeadContact)
        assertEquals(0, after.sessionElapsedSeconds)
        assertEquals("Mất kết nối", after.statusMessage)
        assertEquals("Kết quả đo gần nhất vẫn giữ", 71, after.bpm)
        assertEquals("ecg_tiny_cnn", after.activeModelId)
    }
}
