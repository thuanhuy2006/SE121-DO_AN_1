package com.example.mobile_app.service

import java.io.Closeable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Giữ đúng một đường nối tới đồng hồ. App có nhiều chỗ cùng gọi kết nối (mở app, quét, tự nối lại), mà đồng hồ chỉ nhận
 * một đường: các lần nối phải xếp hàng, và lần tới sau dùng lại đường đang mở thay vì mở thêm rồi làm hỏng nó.
 */
class LinkSlot<S : Closeable>(private val isOpen: (S) -> Boolean) {
    @Volatile
    var current: S? = null
        private set

    private var currentDeviceId: String? = null
    private val connecting = Mutex()

    /** @return true nếu vừa mở đường nối mới, false nếu dùng lại đường đang mở. Lỗi của [open] được ném ra ngoài. */
    suspend fun connect(deviceId: String, open: suspend () -> S): Boolean = connecting.withLock {
        val existing = current
        if (existing != null && currentDeviceId == deviceId && isOpen(existing)) return@withLock false
        close()
        current = open()
        currentDeviceId = deviceId
        true
    }

    fun close() {
        try { current?.close() } catch (_: Exception) {}
        current = null
    }

    /** Luồng đọc của đường nối cũ kết thúc muộn thì không được đóng đường nối mới */
    fun closeIfCurrent(link: S): Boolean {
        if (current !== link) return false
        close()
        return true
    }
}
