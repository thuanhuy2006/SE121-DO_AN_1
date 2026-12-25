package com.example.mobile_app.service

import com.example.mobile_app.data.LiveEcgPacket

/**
 * Khi nào được coi là đang kết nối với đồng hồ. DataItem (/watch_status, /ecg_session_report) là bản lưu trên
 * điện thoại, có thể từ hôm trước, nên KHÔNG phải bằng chứng là đồng hồ đang bật.
 */
object WatchLinkRules {
    /** Đồng hồ gửi /watch_status mỗi 4-8 giây khi app mở; im lặng quá 3 lần là mất kết nối */
    const val LIVE_TIMEOUT_MS = 25_000L

    fun isConnected(lastLiveAtMs: Long, nowMs: Long, hasReachableNode: Boolean): Boolean =
        hasReachableNode || (lastLiveAtMs > 0L && nowMs - lastLiveAtMs <= LIVE_TIMEOUT_MS)

    /**
     * Người dùng đã bấm "Ngắt" thì chỉ kết nối lại khi chính họ yêu cầu, không tự nối lại. Phiên đo xong vẫn được nhận
     * và lưu như thường vì đi theo đường riêng (DataItem và EcgWearableListenerService).
     */
    fun mayConnect(isDisconnectedByUser: Boolean, isUserRequest: Boolean): Boolean = isUserRequest || !isDisconnectedByUser

    fun disconnected(packet: LiveEcgPacket, message: String): LiveEcgPacket = packet.copy(
        isWatchConnected = false,
        connectedDeviceName = null,
        isMeasuring = false,
        isSessionActive = false,
        isEcgLeadContact = false,
        sessionElapsedSeconds = 0,
        statusMessage = message
    )
}
