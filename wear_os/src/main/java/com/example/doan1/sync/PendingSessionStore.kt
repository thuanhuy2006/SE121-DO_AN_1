package com.example.doan1.sync

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Hàng đợi phiên đo chưa được điện thoại xác nhận, mỗi phiên một file JSON.
 * Nguyên tắc: một phiên chỉ bị xóa khi điện thoại đã ACK. Hết chỗ thì từ chối phiên mới và báo ra ngoài,
 * không bao giờ âm thầm xóa phiên cũ.
 */
class PendingSessionStore(
    private val dir: File,
    /** ~40-90 KB mỗi phiên, nên 500 phiên chiếm khoảng 20-45 MB */
    private val maxSessions: Int = 500
) {
    private companion object {
        val LONG_DECIMAL = Regex("-?[0-9]+[.][0-9]{6,}(E-?[0-9]+)?")
    }

    private var lastSentName = ""

    /** Trả false nếu phiên thiếu id, hết chỗ hoặc ghi lỗi. */
    @Synchronized
    fun save(sessionJson: String): Boolean {
        val name = fileNameFor(sessionJson) ?: return false
        val target = File(dir, name)
        if (!target.exists() && files().size >= maxSessions) return false
        val tmp = File(dir, "$name.tmp")
        return try {
            dir.mkdirs()
            // Ghi ra file tạm rồi đổi tên để không để lại file dở dang khi hết pin giữa chừng
            FileOutputStream(tmp).use { out ->
                out.write(sessionJson.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) tmp.copyTo(target, overwrite = true)
            true
        } catch (_: Exception) {
            false
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    @Synchronized
    fun count(): Int = files().size

    /**
     * Lấy tối đa [limit] phiên để gửi, cũ trước, xoay vòng qua các lần gọi để một phiên
     * điện thoại không nhận được không chặn các phiên còn lại.
     */
    @Synchronized
    fun nextBatch(limit: Int): List<String> {
        val all = files()
        val start = all.indexOfFirst { it.name > lastSentName }.coerceAtLeast(0)
        val batch = (all.drop(start) + all.take(start)).take(limit)
        batch.lastOrNull()?.let { lastSentName = it.name }
        return batch.mapNotNull { file ->
            try { shortenFloats(file.readText(Charsets.UTF_8)) } catch (_: Exception) { null }
        }
    }

    /**
     * Bản app cũ ghi float qua double nên 0.123 thành 0.12300000339746094, làm phiên nặng tới ~150 KB trong khi Data Layer
     * chỉ nhận ~100 KB. Viết lại bằng dạng ngắn nhất của chính số float đó nên không đổi giá trị nào.
     */
    private fun shortenFloats(sessionJson: String): String =
        LONG_DECIMAL.replace(sessionJson) { it.value.toFloat().toString() }

    /** Xóa phiên đã được ACK. [sessionId] có thể là id, timestamp hoặc "session_<timestamp>". */
    @Synchronized
    fun remove(sessionId: String): Boolean {
        var removed = false
        for (file in files()) {
            val matches = try {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val timestamp = obj.optLong("timestamp").toString()
                obj.optString("id") == sessionId || timestamp == sessionId || "session_$timestamp" == sessionId
            } catch (_: Exception) {
                false
            }
            if (matches && file.delete()) removed = true
        }
        return removed
    }

    /** Tên file chứa timestamp nên sắp theo tên cũng là sắp theo thời gian đo. */
    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()

    private fun fileNameFor(sessionJson: String): String? = try {
        val obj = JSONObject(sessionJson)
        val timestamp = obj.optLong("timestamp", 0L)
        val id = obj.optString("id", "").ifBlank { if (timestamp > 0L) "session_$timestamp" else "" }
        if (id.isBlank()) null else id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
    } catch (_: Exception) {
        null
    }
}
