package com.example.doan1.sensor

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class EcgSignalProcessorTest {

    @Test
    fun testWaveformBufferRecordingAndDownsampling() {
        val processor = EcgSignalProcessor()

        processor.startSessionWaveformRecording()

        // Gửi 500 mẫu tại 500 Hz (tương đương 360 mẫu tại 360 Hz)
        for (i in 0 until 500) {
            val t = i / 500.0
            val signal = (0.5 + 0.3 * sin(2.0 * Math.PI * 1.2 * t)).toFloat()
            processor.processSample(signal)
        }

        processor.stopSessionWaveformRecording()

        val downsampled = processor.getSessionWaveformDownsampled(step = 2)

        // Tại step=2, số lượng mẫu downsampled phải xấp xỉ 360 / 2 = 180 (dung sai +/- 15 mẫu do bộ chia fractional resampler)
        assertTrue(
            "Số lượng mẫu downsampled phải trong khoảng 160-200 (thực tế: ${downsampled.size})",
            downsampled.size in 160..200
        )

        // Các giá trị phải nằm trong khoảng biên độ hợp lệ [0.0, 1.0]
        for (v in downsampled) {
            assertTrue("Giá trị mẫu $v phải nằm trong [0.0, 1.0]", v in 0.0f..1.0f)
        }
    }

    @Test
    fun testBufferReset() {
        val processor = EcgSignalProcessor()

        processor.startSessionWaveformRecording()
        for (i in 0 until 100) {
            processor.processSample(0.5f)
        }
        processor.stopSessionWaveformRecording()
        assertTrue(processor.getSessionWaveformDownsampled(step = 2).isNotEmpty())

        // Bắt đầu phiên mới -> reset lại buffer
        processor.startSessionWaveformRecording()
        val emptyList = processor.getSessionWaveformDownsampled(step = 2)
        assertEquals(0, emptyList.size)
    }

    @Test
    fun testPanTompkinsFlatlineNoCrash() {
        val beats = mutableListOf<FloatArray>()
        val processor = EcgSignalProcessor()
        processor.onBeatSegmented = { beats.add(it) }

        // Đưa vào tín hiệu phẳng (phẳng lì 0.0f) trong 3000 mẫu
        for (i in 0 until 3000) {
            processor.processSample(0.0f)
        }

        // Tín hiệu phẳng không được kích hoạt nhận diện R-peak giả
        assertEquals(0, beats.size)
    }
}
