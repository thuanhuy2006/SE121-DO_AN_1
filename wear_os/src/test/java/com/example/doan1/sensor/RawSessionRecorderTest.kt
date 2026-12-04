package com.example.doan1.sensor

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Bản debug giữ sóng thô 500 Hz của từng phiên trên đồng hồ, để phát lại đúng luồng xử lý khi hiệu chỉnh ngưỡng */
class RawSessionRecorderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun floats(file: File): FloatArray {
        val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buffer.remaining()) { buffer.get(it) }
    }

    @Test
    fun savesSamplesLeadOffAndWhereRecordingStarted() {
        val recorder = RawSessionRecorder(capacitySamples = 100)
        recorder.start()
        recorder.add(0.1f)
        recorder.add(-0.2f)
        recorder.addLeadOff()
        recorder.markRecordingStart()
        recorder.add(0.3f)
        assertTrue(RawSessionRecorder.save(folder.root, 1_700_000_000_000L, recorder.snapshot()))

        val samples = floats(File(folder.root, "session_1700000000000.f32"))
        assertEquals(4, samples.size)
        assertEquals(0.1f, samples[0], 0f)
        assertEquals(-0.2f, samples[1], 0f)
        assertTrue("Mất tiếp xúc ghi là NaN", samples[2].isNaN())
        assertEquals(0.3f, samples[3], 0f)
        val info = JSONObject(File(folder.root, "session_1700000000000.json").readText())
        assertEquals(500, info.getInt("sampleRateHz"))
        assertEquals("mV", info.getString("unit"))
        assertEquals(3, info.getInt("recordingStartSample"))
        assertEquals(4, info.getInt("sampleCount"))
        assertFalse(info.getBoolean("truncated"))
    }

    @Test
    fun newSessionForgetsThePreviousOne() {
        val recorder = RawSessionRecorder(capacitySamples = 100)
        recorder.start()
        recorder.markRecordingStart()
        repeat(5) { recorder.add(1f) }
        recorder.start()
        recorder.add(2f)
        val snapshot = recorder.snapshot()
        assertEquals(1, snapshot.samples.size)
        assertEquals(-1, snapshot.recordingStartSample)
    }

    @Test
    fun stopsAtCapacityAndSaysSo() {
        val recorder = RawSessionRecorder(capacitySamples = 3)
        recorder.start()
        repeat(5) { recorder.add(it.toFloat()) }
        val snapshot = recorder.snapshot()
        assertEquals(3, snapshot.samples.size)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun keepsOnlyTheNewestSessions() {
        val recorder = RawSessionRecorder(capacitySamples = 10)
        recorder.start()
        recorder.add(1f)
        val snapshot = recorder.snapshot()
        for (t in 1L..(RawSessionRecorder.MAX_SESSIONS + 3)) RawSessionRecorder.save(folder.root, 1_000L + t, snapshot)
        val kept = folder.root.listFiles()!!.filter { it.name.endsWith(".f32") }.map { it.name }.sorted()
        assertEquals(RawSessionRecorder.MAX_SESSIONS, kept.size)
        assertFalse("Phiên cũ nhất phải bị xóa", File(folder.root, "session_1001.f32").exists())
        assertFalse(File(folder.root, "session_1001.json").exists())
        assertTrue(File(folder.root, "session_${1_000L + RawSessionRecorder.MAX_SESSIONS + 3}.f32").exists())
    }
}
