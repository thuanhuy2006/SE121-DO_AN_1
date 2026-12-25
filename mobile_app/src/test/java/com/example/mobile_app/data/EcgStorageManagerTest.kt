package com.example.mobile_app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EcgStorageManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun record(id: String, timestamp: Long) = EcgSessionRecord(
        id = id,
        timestamp = timestamp,
        totalBeats = 36,
        avgBpm = 72,
        diagnosisLabel = "Nhịp xoang bình thường",
        aamiClass = "N",
        isNormal = true,
        fullWaveform = List(3600) { i -> (i % 120) / 100f - 0.4f },
        waveformSampleRateHz = 120
    )

    @Test
    fun savedSessionIsReadBackByANewInstance() {
        val result = EcgStorageManager(folder.root).upsertSession(record("session_1", 1_000_000L))
        assertEquals("Lưu phiên đo phải thành công", EcgStorageManager.UpsertStatus.INSERTED, result.status)

        val loaded = EcgStorageManager(folder.root).loadSessions()
        assertEquals(1, loaded.size)
        assertEquals("session_1", loaded[0].id)
        assertEquals(72, loaded[0].avgBpm)
        assertEquals(record("session_1", 1_000_000L).fullWaveform, loaded[0].fullWaveform)
    }

    @Test
    fun savingMoreSessionsKeepsTheOldOnes() {
        val storage = EcgStorageManager(folder.root)
        for (i in 1..5) storage.upsertSession(record("session_$i", i * 60_000L))
        assertEquals(
            listOf("session_5", "session_4", "session_3", "session_2", "session_1"),
            EcgStorageManager(folder.root).loadSessions().map { it.id }
        )
    }

    @Test
    fun recentSessionsAreReadWithoutReadingTheWholeHistory() {
        val storage = EcgStorageManager(folder.root)
        for (i in 1..5) storage.upsertSession(record("session_$i", i * 60_000L))
        // Cắt cụt phần cuối file: nếu phải đọc hết mới trả kết quả thì sẽ không đọc được gì
        val file = java.io.File(folder.root, "ecg_sessions.json")
        file.writeText(file.readText().dropLast(200))

        val recent = storage.loadRecentSessions(2)

        assertEquals(listOf("session_5", "session_4"), recent.map { it.id })
        assertEquals(record("session_5", 1L).fullWaveform, recent.first().fullWaveform)
        assertTrue("Không được đụng vào file lịch sử", file.exists())
    }

    @Test
    fun recentSessionsOfAShortOrMissingHistory() {
        val storage = EcgStorageManager(folder.root)
        assertTrue(storage.loadRecentSessions(4).isEmpty())
        storage.upsertSession(record("session_1", 60_000L))
        assertEquals(listOf("session_1"), storage.loadRecentSessions(4).map { it.id })
        storage.saveSessions(emptyList())
        assertTrue(storage.loadRecentSessions(4).isEmpty())
    }

    // --- Phiên cũ còn chờ trên đồng hồ: điện thoại báo INSERTED là đồng hồ xóa bản gốc ---

    private fun smallRecord(i: Int) = record("session_$i", i * 60_000L).copy(fullWaveform = emptyList())

    @Test
    fun olderSessionFromTheWatchIsKeptWhenThePhoneAlreadyHasAHundredNewerOnes() {
        val storage = EcgStorageManager(folder.root)
        assertTrue(storage.saveSessions((200 downTo 101).map { smallRecord(it) }))

        val result = storage.upsertSession(record("session_1", 60_000L))

        assertEquals(EcgStorageManager.UpsertStatus.INSERTED, result.status)
        val loaded = EcgStorageManager(folder.root).loadSessions()
        assertEquals(101, loaded.size)
        assertEquals(record("session_1", 60_000L).fullWaveform, loaded.last().fullWaveform)
    }

    @Test
    fun sessionThatDoesNotFitIsRefusedInsteadOfReportedAsStored() {
        val storage = EcgStorageManager(folder.root)
        assertTrue(storage.saveSessions((3000 downTo 1001).map { smallRecord(it) }))
        val before = storage.loadSessions().map { it.id }

        val result = storage.upsertSession(smallRecord(1))

        assertEquals("Không giữ được thì không được ACK", EcgStorageManager.UpsertStatus.FAILED, result.status)
        assertEquals(before, storage.loadSessions().map { it.id })
    }

    @Test
    fun noTemporaryFilesAreLeftBehind() {
        EcgStorageManager(folder.root).upsertSession(record("session_1", 1_000_000L))
        val leftovers = folder.root.walkTopDown().filter { it.name.endsWith(".tmp") }.toList()
        assertTrue("Còn sót file tạm: $leftovers", leftovers.isEmpty())
    }
}
