package com.example.doan1.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandDeduplicatorTest {

    @Test
    fun sameCommandWithinWindowIsDuplicate() {
        val dedup = CommandDeduplicator(dedupWindowMs = 3_000L)
        assertFalse(dedup.isDuplicate("/restart_session", "{}", nowMs = 1_000L))
        assertTrue(dedup.isDuplicate("/restart_session", "{}", nowMs = 2_500L))
    }

    @Test
    fun sameCommandAfterWindowIsAccepted() {
        val dedup = CommandDeduplicator(dedupWindowMs = 3_000L)
        assertFalse(dedup.isDuplicate("/start_measurement", "{}", nowMs = 0L))
        assertFalse(dedup.isDuplicate("/start_measurement", "{}", nowMs = 3_500L))
    }

    @Test
    fun differentPayloadOrPathIsNotDuplicate() {
        val dedup = CommandDeduplicator()
        assertFalse(dedup.isDuplicate("/session_ack", "{\"sessionId\":\"a\"}", nowMs = 0L))
        assertFalse(dedup.isDuplicate("/session_ack", "{\"sessionId\":\"b\"}", nowMs = 10L))
        assertFalse(dedup.isDuplicate("/update_symptoms", "{\"sessionId\":\"a\"}", nowMs = 20L))
    }

    @Test
    fun staleDataItemDetection() {
        val dedup = CommandDeduplicator(staleDataItemMs = 15_000L)
        assertFalse(dedup.isStaleDataItem(sentAtMs = 100_000L, nowMs = 110_000L))
        assertTrue(dedup.isStaleDataItem(sentAtMs = 100_000L, nowMs = 120_000L))
        // Không có timestamp thì không chặn
        assertFalse(dedup.isStaleDataItem(sentAtMs = 0L, nowMs = 120_000L))
    }
}
