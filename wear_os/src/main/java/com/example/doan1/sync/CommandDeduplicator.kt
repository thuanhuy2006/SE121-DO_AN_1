package com.example.doan1.sync

/**
 * Bộ lọc lệnh từ điện thoại (P1-5, tách riêng ở P3-1 để kiểm thử được trên JVM).
 *
 * Điện thoại gửi cùng một lệnh qua MessageClient, DataItem `/mobile_command` và cầu nối Bluetooth.
 * Lớp này bỏ lệnh trùng (cùng path + payload) trong cửa sổ ngắn, và cho biết DataItem nào đã quá cũ
 * (DataItem có thể đến muộn nhiều phút khi đồng hồ kết nối lại).
 */
class CommandDeduplicator(
    private val dedupWindowMs: Long = 3_000L,
    private val staleDataItemMs: Long = 15_000L
) {
    private val recentCommands = LinkedHashMap<String, Long>()
    private val lock = Any()

    /** true nếu lệnh này đã được nhận trong cửa sổ [dedupWindowMs] và nên bỏ qua. */
    fun isDuplicate(path: String, payload: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val key = path + "|" + payload.hashCode() + "|" + payload.length
        synchronized(lock) {
            val iter = recentCommands.entries.iterator()
            while (iter.hasNext()) {
                if (nowMs - iter.next().value > dedupWindowMs) iter.remove()
            }
            val seen = recentCommands.containsKey(key)
            recentCommands[key] = nowMs
            return seen
        }
    }

    /** true nếu lệnh DataItem gửi lúc [sentAtMs] đã cũ hơn [staleDataItemMs]. sentAtMs <= 0 coi là không rõ, không chặn. */
    fun isStaleDataItem(sentAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (sentAtMs <= 0L) return false
        return kotlin.math.abs(nowMs - sentAtMs) > staleDataItemMs
    }
}
