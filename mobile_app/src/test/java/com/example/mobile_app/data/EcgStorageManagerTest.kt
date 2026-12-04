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
    fun editedSymptomsArePersisted() {
        val storage = EcgStorageManager(folder.root)
        storage.upsertSession(record("session_1", 1_000_000L))
        storage.updateSymptoms("session_1", listOf("Hồi hộp"))
        assertEquals(listOf("Hồi hộp"), EcgStorageManager(folder.root).loadSessions().single().symptoms)
    }

    @Test
    fun noTemporaryFilesAreLeftBehind() {
        EcgStorageManager(folder.root).upsertSession(record("session_1", 1_000_000L))
        val leftovers = folder.root.walkTopDown().filter { it.name.endsWith(".tmp") }.toList()
        assertTrue("Còn sót file tạm: $leftovers", leftovers.isEmpty())
    }
}
