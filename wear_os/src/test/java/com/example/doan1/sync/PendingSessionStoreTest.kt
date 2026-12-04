package com.example.doan1.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingSessionStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun session(n: Int) = """{"id":"session_${1000 + n}","timestamp":${1000 + n},"avgBpm":70}"""

    @Test
    fun manyOfflineSessionsAreAllKept() {
        val store = PendingSessionStore(folder.root)
        for (i in 1..60) assertTrue("Phiên $i phải được lưu", store.save(session(i)))
        assertEquals("Chưa đồng bộ thì không được xóa phiên nào", 60, store.count())
        assertEquals((1..60).map { session(it) }, PendingSessionStore(folder.root).nextBatch(limit = 100))
    }

    @Test
    fun fullStoreRefusesNewSessionInsteadOfDeletingAnOldOne() {
        val store = PendingSessionStore(folder.root, maxSessions = 3)
        for (i in 1..3) assertTrue(store.save(session(i)))
        assertFalse("Hết chỗ phải báo lỗi để hiện cho người dùng", store.save(session(4)))
        assertEquals((1..3).map { session(it) }, store.nextBatch(limit = 10))
    }

    @Test
    fun savingTheSameSessionAgainDoesNotDuplicateIt() {
        val store = PendingSessionStore(folder.root, maxSessions = 1)
        assertTrue(store.save(session(1)))
        assertTrue("Ghi lại phiên đã có không tính là hết chỗ", store.save(session(1)))
        assertEquals(1, store.count())
    }

    @Test
    fun acknowledgedSessionIsRemovedByIdOrTimestamp() {
        val store = PendingSessionStore(folder.root)
        for (i in 1..3) store.save(session(i))
        assertTrue(store.remove("session_1001"))
        assertTrue(store.remove("1002"))
        assertFalse(store.remove("session_9999"))
        assertEquals(listOf(session(3)), store.nextBatch(limit = 10))
    }

    @Test
    fun sessionsSavedByOlderVersionsAreSentSmallEnoughWithoutLosingData() {
        // Bản cũ ghi float qua double nên 0.123 thành 0.12300000339746094: một phiên thật nặng tới 152 KB, vượt giới hạn ~100 KB
        val waveform = List(6000) { (it % 997) / 1000f * (if (it % 2 == 0) 1 else -1) }
        val old = JSONObject().apply {
            put("id", "session_5000")
            put("timestamp", 5000L)
            put("simpleDescription", "Độ tin cậy 88.1%")
            put("fullWaveform", JSONArray().apply { waveform.forEach { put(it.toDouble()) } })
        }.toString()
        assertTrue("Dữ liệu mẫu phải giống phiên cũ (${old.length} ký tự)", old.length > 100_000)
        val store = PendingSessionStore(folder.root)
        store.save(old)

        val sent = store.nextBatch(limit = 1).single()
        assertTrue("Gói gửi đi còn ${sent.length} ký tự", sent.toByteArray().size < 60_000)
        val parsed = JSONObject(sent)
        assertEquals("Độ tin cậy 88.1%", parsed.getString("simpleDescription"))
        assertEquals(5000L, parsed.getLong("timestamp"))
        assertEquals("Từng mẫu sóng phải giữ nguyên", waveform, parsed.getJSONArray("fullWaveform").let { a -> List(a.length()) { a.getDouble(it).toFloat() } })
    }

    @Test
    fun batchesRotateSoAStuckSessionDoesNotBlockTheRest() {
        val store = PendingSessionStore(folder.root)
        for (i in 1..5) store.save(session(i))
        assertEquals(listOf(session(1), session(2)), store.nextBatch(limit = 2))
        assertEquals(listOf(session(3), session(4)), store.nextBatch(limit = 2))
        assertEquals("Hết lượt thì quay lại phiên cũ nhất", listOf(session(5), session(1)), store.nextBatch(limit = 2))
    }

    @Test
    fun batchNeverRepeatsASession() {
        val store = PendingSessionStore(folder.root)
        for (i in 1..3) store.save(session(i))
        store.nextBatch(limit = 2)
        assertEquals(3, store.nextBatch(limit = 10).distinct().size)
    }

    @Test
    fun sessionWithoutIdentityIsRejected() {
        val store = PendingSessionStore(folder.root)
        assertFalse(store.save("""{"avgBpm":70}"""))
        assertFalse(store.save("không phải json"))
        assertEquals(0, store.count())
    }
}
