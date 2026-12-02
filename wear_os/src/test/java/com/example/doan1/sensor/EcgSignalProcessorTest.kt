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

        // Đưa vào tín hiệu phẳng (phẳng lì 0.0f) trong 3000 mẫu (500 Hz -> ~2160 mẫu @ 360 Hz > 80 + 1080)
        for (i in 0 until 3000) {
            processor.processSample(0.0f)
        }

        // Tín hiệu phẳng không được kích hoạt nhận diện R-peak giả và phải kích hoạt cờ flatline sau 3 giây
        assertEquals(0, beats.size)
        assertTrue("Flatline phải được kích hoạt sau > 3 giây tín hiệu phẳng", processor.isFlatlineDetected())
    }

    @Test
    fun testDisplayPointsAlwaysReturns360Points() {
        val processor = EcgSignalProcessor()
        assertEquals(360, processor.getDisplayPoints().size)

        for (i in 0 until 200) {
            processor.processSample(0.5f)
        }
        val pointsHalf = processor.getDisplayPoints()
        assertEquals(360, pointsHalf.size)

        for (i in 0 until 2000) {
            processor.processSample(0.5f)
        }
        val pointsFull = processor.getDisplayPoints()
        assertEquals(360, pointsFull.size)
        for (p in pointsFull) {
            assertTrue("Điểm hiển thị phải trong [0.0, 1.0]", p in 0.0f..1.0f)
        }
    }

    @Test
    fun testBpmRestingHeartRateAccurateNoDoubleCount() {
        val processor = EcgSignalProcessor()
        processor.startSessionWaveformRecording()

        // Tạo chu kỳ tim 75 BPM chuẩn (chu kỳ 800 ms = 400 mẫu tại 500 Hz)
        val cycleSamples = 400
        val totalCycles = 16 // ~12.8 giây

        for (cycle in 0 until totalCycles) {
            for (idx in 0 until cycleSamples) {
                val mv = when (idx) {
                    in 10..25 -> 0.08f * kotlin.math.sin((idx - 10) / 15.0 * Math.PI).toFloat() // P-wave
                    in 45..49 -> -0.06f // Q-wave
                    in 50..62 -> { // Sharp R-peak (+0.75 mV)
                        val frac = (idx - 50) / 12.0
                        (0.75 * kotlin.math.sin(frac * Math.PI)).toFloat()
                    }
                    in 63..72 -> -0.20f * kotlin.math.sin((idx - 63) / 9.0 * Math.PI).toFloat() // S-wave
                    in 150..220 -> { // Prominent T-wave (biên độ cao 0.22 mV, cách đỉnh R ~200-300 ms)
                        val frac = (idx - 150) / 70.0
                        (0.22 * kotlin.math.sin(frac * Math.PI)).toFloat()
                    }
                    else -> 0.0f // Đoạn đẳng điện
                }
                processor.processSample(mv)
            }
        }

        val estimatedBpm = processor.getEstimatedBpm()
        val averageBpm = processor.getSessionAverageBpm()

        // Nhịp tim đo được phải nằm ở dải sinh lý 70-80 BPM, tuyệt đối không bị nhân đôi > 120 BPM do sóng T!
        assertTrue("BPM tức thời phải trong 70..80 BPM (thực tế: $estimatedBpm)", estimatedBpm in 68..82)
        assertTrue("BPM trung bình phải trong 70..80 BPM (thực tế: $averageBpm)", averageBpm in 68..82)
    }

    @Test
    fun testEmgNoiseAndMotionArtifactRejection() {
        val processor = EcgSignalProcessor()
        processor.startSessionWaveformRecording()

        // 75 BPM chuẩn (chu kỳ 800 ms = 400 mẫu tại 500 Hz), kèm nhiễu run ngón tay tần số 30 Hz (biên độ 0.14 mV)
        val cycleSamples = 400
        val totalCycles = 20

        for (cycle in 0 until totalCycles) {
            for (idx in 0 until cycleSamples) {
                // Nhiễu run cơ tay 30 Hz đặc trưng trên nút Home
                val emgNoise = 0.14f * kotlin.math.sin(2.0 * Math.PI * 30.0 * idx / 500.0).toFloat()
                val mv = when (idx) {
                    in 10..30 -> 0.10f * kotlin.math.sin((idx - 10) / 20.0 * Math.PI).toFloat() // Sóng P
                    in 45..49 -> -0.06f
                    in 50..62 -> {
                        val frac = (idx - 50) / 12.0
                        (0.75 * kotlin.math.sin(frac * Math.PI)).toFloat() // Đỉnh R
                    }
                    in 63..72 -> -0.20f * kotlin.math.sin((idx - 63) / 9.0 * Math.PI).toFloat()
                    in 150..220 -> {
                        val frac = (idx - 150) / 70.0
                        (0.18 * kotlin.math.sin(frac * Math.PI)).toFloat() // Sóng T
                    }
                    else -> 0.0f
                } + emgNoise
                processor.processSample(mv)
            }
        }

        val intervals = processor.getSessionRrIntervals()
        val features = processor.getRrFeatures()
        println("EMG TEST INTERVALS: $intervals")
        println("EMG TEST FEATURES: ${features?.contentToString()}")

        // Các khoảng R-R không được bị chẻ thành các khoảng ngắn bất thường < 600ms do nhiễu run tay
        assertTrue("Số khoảng R-R phải >= 15 (thực tế: ${intervals.size})", intervals.size >= 15)
        for (rr in intervals) {
            assertTrue("Khoảng R-R không được bị chẻ nhỏ bởi nhiễu 30Hz: $rr", rr in 450..950)
        }
        assertNotNull(features)
        // SDNN của nhịp 75 BPM có nhiễu run tay phải < 50 ms (không bị vỡ thành AFib > 100 ms)
        val sdnn = features!![1]
        assertTrue("SDNN phải nhỏ hơn 50ms khi chỉ có nhiễu cơ tay (thực tế: $sdnn)", sdnn < 50.0f)
    }

    private fun feedSyntheticCycle500Hz(processor: EcgSignalProcessor, cycleSamples: Int, rPeakStart: Int = 35) {
        val rEnd = rPeakStart + 12
        val sStart = rEnd + 1
        val sEnd = sStart + 8
        val tStart = (cycleSamples * 0.38).toInt().coerceAtLeast(sEnd + 15)
        val tEnd = (tStart + (cycleSamples * 0.16).toInt()).coerceAtMost(cycleSamples - 5)

        for (idx in 0 until cycleSamples) {
            val mv = when {
                idx in 10 until rPeakStart.coerceAtMost(24) ->
                    0.08f * kotlin.math.sin((idx - 10).toDouble() / 14.0 * Math.PI).toFloat()
                idx in rPeakStart..rEnd ->
                    0.78f * kotlin.math.sin((idx - rPeakStart).toDouble() / 12.0 * Math.PI).toFloat()
                idx in sStart..sEnd ->
                    -0.20f * kotlin.math.sin((idx - sStart).toDouble() / 8.0 * Math.PI).toFloat()
                idx in tStart..tEnd ->
                    0.16f * kotlin.math.sin((idx - tStart).toDouble() / (tEnd - tStart).coerceAtLeast(1) * Math.PI).toFloat()
                else -> 0.0f
            }
            processor.processSample(mv)
        }
    }

    @Test
    fun testTachycardia165BpmNotFilteredOut() {
        val processor = EcgSignalProcessor()
        // 165 BPM ~ 364 ms RR = 182 mẫu ở 500 Hz
        repeat(24) {
            feedSyntheticCycle500Hz(processor, cycleSamples = 182, rPeakStart = 25)
        }
        val intervals = processor.getSessionRrIntervals()
        val avgBpm = processor.getSessionAverageBpm()
        assertTrue("Số R-R ở 165 BPM phải >= 15 (thực tế: ${intervals.size})", intervals.size >= 15)
        assertTrue("BPM trung bình phải trong 155..175 BPM (thực tế: $avgBpm)", avgBpm in 155..175)
    }

    @Test
    fun testBradycardia45BpmAcceptedWithinBounds() {
        val processor = EcgSignalProcessor()
        // 45 BPM ~ 1334 ms RR = 667 mẫu ở 500 Hz
        repeat(18) {
            feedSyntheticCycle500Hz(processor, cycleSamples = 667, rPeakStart = 50)
        }
        val intervals = processor.getSessionRrIntervals()
        val avgBpm = processor.getSessionAverageBpm()
        assertTrue("Số R-R ở 45 BPM phải >= 14 (thực tế: ${intervals.size})", intervals.size >= 14)
        assertTrue("BPM trung bình phải trong 42..48 BPM (thực tế: $avgBpm)", avgBpm in 42..48)
    }

    @Test
    fun testPrematurePvcShortRrNotDroppedAndPeakCenteredAt90() {
        val processor = EcgSignalProcessor()
        val segmentedBeats = mutableListOf<FloatArray>()
        processor.onBeatSegmented = { segmentedBeats.add(it) }

        // 10 nhịp xoang ổn định 75 BPM (800 ms = 400 mẫu @ 500 Hz)
        repeat(10) {
            feedSyntheticCycle500Hz(processor, cycleSamples = 400, rPeakStart = 50)
        }
        // Nhịp ngoại tâm thu thất (PVC) đến sớm sau 360 ms (180 mẫu @ 500 Hz, < 0.6 * 800 ms) + khoảng nghỉ bù 620 mẫu
        feedSyntheticCycle500Hz(processor, cycleSamples = 180, rPeakStart = 25)
        feedSyntheticCycle500Hz(processor, cycleSamples = 620, rPeakStart = 50)
        // Tiếp thêm vài nhịp ổn định để pending peak kịp đủ POST_R_SAMPLES = 110
        repeat(4) {
            feedSyntheticCycle500Hz(processor, cycleSamples = 400, rPeakStart = 50)
        }

        val intervals = processor.getSessionRrIntervals()
        assertTrue(
            "Khoảng R-R sớm (330..430 ms) của PVC không được phép bị drop! RRs=$intervals",
            intervals.any { it in 330L..430L }
        )

        assertTrue("Phải cắt được ít nhất 8 nhịp 200 điểm", segmentedBeats.size >= 8)
        for (beat in segmentedBeats.drop(1)) {
            assertEquals(200, beat.size)
            val maxIdx = beat.indices.maxByOrNull { beat[it] } ?: -1
            assertTrue("Đỉnh R của cửa sổ 200 điểm phải nằm gần index 90 (thực tế: $maxIdx)", maxIdx in 86..94)
        }
    }
}
