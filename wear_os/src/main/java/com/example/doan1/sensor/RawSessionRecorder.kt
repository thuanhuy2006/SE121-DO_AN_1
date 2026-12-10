package com.example.doan1.sensor

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Sóng thô của một phiên: mẫu 500 Hz từ lúc chạm, NaN ở mẫu mất tiếp xúc */
class RawSessionSnapshot(
    val samples: FloatArray,
    /** Vị trí mẫu bắt đầu đếm 30 giây; -1 nếu phiên chưa qua bước chờ ổn định */
    val recordingStartSample: Int,
    val truncated: Boolean
)

/**
 * Chỉ dùng ở bản debug: giữ sóng thô từ cảm biến (500 Hz, mV, chưa lọc) của từng phiên trong bộ nhớ riêng của app, để phát
 * lại đúng luồng xử lý của đồng hồ khi hiệu chỉnh ngưỡng nhiễu. Sóng 120 Hz gửi sang điện thoại đã lọc và lấy 1/3 mẫu nên
 * không đo lại được nhiễu trên 60 Hz. Không gửi đi đâu; lấy ra bằng adb (run-as).
 */
class RawSessionRecorder(private val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES) {

    companion object {
        const val SAMPLE_RATE_HZ = 500
        /** Chờ ổn định tối đa 10 giây + đo tối đa 60 giây, dư cho lần nhấc tay giữa chừng */
        const val DEFAULT_CAPACITY_SAMPLES = 90 * SAMPLE_RATE_HZ
        const val DIRECTORY_NAME = "debug_raw"
        const val MAX_SESSIONS = 30

        /** Ghi session_<timestamp>.f32 (float32 little-endian) và session_<timestamp>.json, rồi xóa bớt phiên cũ */
        fun save(directory: File, sessionTimestamp: Long, snapshot: RawSessionSnapshot): Boolean = try {
            if (!directory.exists()) directory.mkdirs()
            val bytes = ByteBuffer.allocate(snapshot.samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            snapshot.samples.forEach { bytes.putFloat(it) }
            File(directory, "session_$sessionTimestamp.f32").writeBytes(bytes.array())
            File(directory, "session_$sessionTimestamp.json").writeText(JSONObject().apply {
                put("sampleRateHz", SAMPLE_RATE_HZ)
                put("unit", "mV")
                put("leadOff", "NaN")
                put("recordingStartSample", snapshot.recordingStartSample)
                put("sampleCount", snapshot.samples.size)
                put("truncated", snapshot.truncated)
            }.toString())
            prune(directory)
            true
        } catch (e: Exception) {
            false
        }

        private fun prune(directory: File) {
            val sessions = directory.listFiles { file -> file.name.endsWith(".f32") }.orEmpty()
                .sortedByDescending { it.name.removePrefix("session_").removeSuffix(".f32").toLongOrNull() ?: 0L }
            for (old in sessions.drop(MAX_SESSIONS)) {
                old.delete()
                File(directory, old.name.removeSuffix(".f32") + ".json").delete()
            }
        }
    }

    private val samples = FloatArray(capacitySamples)
    private var size = 0
    private var recordingStart = -1
    private var truncated = false

    @Synchronized
    fun start() {
        size = 0
        recordingStart = -1
        truncated = false
    }

    @Synchronized
    fun add(sample: Float) {
        if (size < capacitySamples) samples[size++] = sample else truncated = true
    }

    fun addLeadOff() = add(Float.NaN)

    @Synchronized
    fun markRecordingStart() {
        recordingStart = size
    }

    @Synchronized
    fun snapshot(): RawSessionSnapshot = RawSessionSnapshot(samples.copyOf(size), recordingStart, truncated)
}
