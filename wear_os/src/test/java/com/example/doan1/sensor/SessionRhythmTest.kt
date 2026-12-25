package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Dò lại nhịp trên sóng đã làm sạch: không đếm gai nhiễu thành nhịp, cũng không bỏ sót nhịp thất rộng */
class SessionRhythmTest {

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    private fun beat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * mv) + gauss(t, r, 0.011, mv) +
            gauss(t, r + 0.028, 0.009, -0.20 * mv) + gauss(t, r + 0.28, 0.038, 0.2 * mv)

    /** Nhịp thất: rộng, dốc thoai thoải nên ít năng lượng ở dải QRS 6-20 Hz dù sóng cao, sóng T ngược chiều */
    private fun wideBeat(t: Double, r: Double, mv: Double, sigma: Double): Double =
        gauss(t, r, sigma, mv) + gauss(t, r + 0.30, 0.06, -0.35 * mv)

    /** Nhịp đều, mỗi 9 nhịp có một nhịp thất đến sớm 0,25 giây */
    private fun withWideBeats(mv: Double, sigma: Double): Pair<List<Double>, (Double) -> Double> {
        val isWide = { i: Int -> i % 9 == 4 }
        val times = steady.mapIndexed { i, r -> if (isWide(i)) r - 0.25 else r }
        return times to { t -> times.withIndex().sumOf { (i, r) -> if (isWide(i)) wideBeat(t, r, mv, sigma) else beat(t, r, 0.5) } }
    }

    private fun wave(seconds: Int, signal: (Double) -> Double) = FloatArray(seconds * 360) { signal(it / 360.0).toFloat() }

    private val steady = List(36) { 0.6 + 0.8 * it }

    /** Như rung nhĩ: khoảng cách giữa hai nhịp từ 0,45 tới 1,1 giây, không theo quy luật */
    private val irregular = java.util.Random(4).let { random ->
        generateSequence(0.6) { it + 0.45 + 0.65 * random.nextDouble() }.takeWhile { it < 29.4 }.toList()
    }

    /** Nhiễu 5-20 Hz, cùng dải tần với QRS nên không bộ lọc nào bỏ được. 0,035 mV = 7% đỉnh R, ngay dưới mức bị loại (MAX_REST_RATIO) */
    private fun noise(mv: Double, seed: Long): (Double) -> Double {
        val random = java.util.Random(seed)
        val tones = List(40) { (5.0 + 15.0 * random.nextDouble()) to 2 * PI * random.nextDouble() }
        return { t -> mv / sqrt(20.0) * tones.sumOf { (f, p) -> sin(2 * PI * f * t + p) } }
    }

    private fun assertFound(expected: List<Double>, found: List<Int>, tolerance: Int) {
        assertEquals("Số nhịp", expected.size, found.size)
        for ((r, peak) in expected.zip(found)) {
            assertTrue("Đỉnh lệch ${peak - r * 360} mẫu", abs(peak - r * 360) <= tolerance)
        }
    }

    @Test
    fun steadyRhythmStaysSteadyInNoise() {
        val shake = noise(0.035, seed = 1)
        val found = SessionRhythm.findPeaks(wave(30) { t -> steady.sumOf { beat(t, it, 0.5) } + shake(t) }) { false }
        assertFound(steady, found, tolerance = 5)
    }

    @Test
    fun smallWideBeatsAreFoundOnACleanSignal() {
        val (times, signal) = withWideBeats(mv = 0.4, sigma = 0.03)
        assertFound(times, SessionRhythm.findPeaks(wave(30, signal), includeWideBeats = true) { false }, tolerance = 5)
    }

    @Test
    fun tallWideBeatsAreFoundInNoise() {
        val (times, signal) = withWideBeats(mv = 0.8, sigma = 0.045)
        val shake = noise(0.035, seed = 5)
        assertFound(times, SessionRhythm.findPeaks(wave(30) { t -> signal(t) + shake(t) }, includeWideBeats = true) { false }, tolerance = 9)
    }

    @Test
    fun bumpsSmallerThanABeatAreNotCounted() {
        // Gai nhiễu giữa hai nhịp, cao bằng 40% đỉnh R, trên nền nhiễu như sóng đồng hồ: đếm vào thì nhịp đều hóa thành không đều
        val bumps = steady.filterIndexed { i, _ -> i % 4 == 1 }.map { it + 0.45 }
        val shake = noise(0.02, seed = 6)
        val signal = wave(30) { t -> steady.sumOf { beat(t, it, 0.5) } + bumps.sumOf { gauss(t, it, 0.012, 0.20) } + shake(t) }
        assertFound(steady, SessionRhythm.findPeaks(signal) { false }, tolerance = 5)
        assertFound(steady, SessionRhythm.findPeaks(signal, includeWideBeats = true) { false }, tolerance = 5)
    }

    @Test
    fun irregularRhythmIsKeptAsItIs() {
        val shake = noise(0.035, seed = 2)
        val found = SessionRhythm.findPeaks(wave(30) { t -> irregular.sumOf { beat(t, it, 0.5) } + shake(t) }) { false }
        assertFound(irregular, found, tolerance = 5)
    }

    @Test
    fun aFewTallBeatsDoNotHideTheOthers() {
        val found = SessionRhythm.findPeaks(wave(30) { t -> steady.withIndex().sumOf { (i, r) -> beat(t, r, if (i % 9 == 4) 1.5 else 0.5) } }) { false }
        assertFound(steady, found, tolerance = 2)
    }

    @Test
    fun invertedWaveformGivesTheSamePeaks() {
        val found = SessionRhythm.findPeaks(wave(30) { t -> -steady.sumOf { beat(t, it, 0.5) } }) { false }
        assertFound(steady, found, tolerance = 2)
    }

    @Test
    fun loudNoiseElsewhereDoesNotHideQuietBeats() {
        // 6 giây đầu ngón tay cử động mạnh; phần sau yên thì nhịp vẫn phải đủ
        val shake = noise(0.6, seed = 3)
        val found = SessionRhythm.findPeaks(wave(30) { t -> steady.sumOf { beat(t, it, 0.5) } + if (t < 6) shake(t) else 0.0 }) { it < 6 * 360 }
        assertFound(steady.filter { it > 13 }, found.filter { it > 13 * 360 - 100 }, tolerance = 2)
    }

    @Test
    fun nothingToFindInAShortOrFlatWaveform() {
        assertTrue(SessionRhythm.findPeaks(FloatArray(0)) { false }.isEmpty())
        assertTrue(SessionRhythm.findPeaks(FloatArray(500)) { false }.isEmpty())
        assertTrue(SessionRhythm.findPeaks(FloatArray(10800)) { false }.isEmpty())
    }

    @Test
    fun weakerSignalAfterTheFingerMovesAddsNoFalseBeats() {
        // Như phiên 23/12 09:41: giữa phiên ngón tay xê dịch, QRS yếu còn 0,6 lần trong khi gai nhiễu giữ nguyên. Bộ dò lúc đo đếm
        // cả gai nhiễu, nên nhịp thật ngay sau gai trông như đến sớm và bị gọi là nhịp thất.
        val beatTimes = List(38) { 0.6 + 0.8 * it }
        val bumps = beatTimes.filterIndexed { i, _ -> i % 4 == 1 }.map { it + 0.42 }
        val shake = noise(0.02, seed = 8)
        val processor = EcgSignalProcessor()
        val live = mutableListOf<SessionBeat>()
        processor.onBeatSegmentedWithIndex = { samples, peak -> live.add(SessionBeat(samples, peak)) }
        for (i in 0 until 33 * 500) {
            if (i == 3 * 500) {
                live.clear()
                processor.startSessionWaveformRecording()
            }
            val t = i / 500.0 - 3
            val strength = if (t < 14) 0.55 else 0.33
            val heart = (-4..37).sumOf { beat(t, 0.6 + 0.8 * it, strength) }
            processor.processSample((heart + bumps.sumOf { gauss(t, it, 0.012, 0.17) } + shake(t)).toFloat())
        }
        val noise = processor.excludeNoisyStretches(live.map { it.peakSampleIndex })
        fun falseBeats(beats: List<SessionBeat>) = beats.count { beat -> beatTimes.none { abs(it * 360 - beat.peakSampleIndex) <= 25 } }
        assertTrue("Dữ liệu thử phải làm bộ dò lúc đo đếm nhầm", falseBeats(live) >= 2)

        val beats = processor.beatsOnCleanWaveform(noise)
        assertEquals("Gai nhiễu bị đếm thành nhịp", 0, falseBeats(beats))
        assertTrue("Chỉ còn ${beats.size} nhịp", beats.size >= 25)
        assertTrue(beats.all { beat -> beat.samples.size == 200 && beat.samples[90] > 0.9f && !noise.isNoisyAt(beat.peakSampleIndex) })
    }

    @Test
    fun watchSessionGivesSteadyIntervalsOnlyFromCleanStretches() {
        // Gai nhiễu cao bằng nửa đỉnh R giữa hai nhịp: bộ dò lúc đo đếm cả gai này nên nhịp đều hóa thành không đều
        val bump = { t: Double -> (-1..9).sumOf { gauss(t, 0.6 + 0.8 * (4 * it + 1) + 0.45, 0.012, 0.25) } }
        val slide = { t: Double -> if (t in 12.0..15.0) 3.0 * sin(PI * (t - 12.0) / 3.0) else 0.0 }
        val shake = noise(0.02, seed = 7)
        val processor = EcgSignalProcessor()
        val beats = mutableListOf<SessionBeat>()
        processor.onBeatSegmentedWithIndex = { samples, peak -> beats.add(SessionBeat(samples, peak)) }
        for (i in 0 until 33 * 500) {
            if (i == 3 * 500) {
                beats.clear()
                processor.startSessionWaveformRecording()
            }
            val t = i / 500.0 - 3
            processor.processSample(((-4..40).sumOf { beat(t, 0.6 + 0.8 * it, 0.5) } + bump(t) + slide(t) + shake(t)).toFloat())
        }
        val noise = processor.excludeNoisyStretches(beats.map { it.peakSampleIndex })
        assertTrue("Dữ liệu thử phải làm bộ dò lúc đo đếm sai", processor.getSessionRr().any { abs(it.ms - 800) > 100 })
        val intervals = processor.getRhythmIntervals(noise)
        assertTrue("Chỉ còn ${intervals.size} khoảng", intervals.size >= 20)
        assertTrue(intervals.all { noise.isCleanBetween(it.fromPeak, it.toPeak) })
        val worst = intervals.maxOf { abs(it.ms - 800) }
        assertTrue("Có khoảng lệch $worst ms so với nhịp đều 800 ms", worst <= 25)
    }

    @Test
    fun noiseSpikesDoNotRaiseTheReportedHeartRate() {
        // Gai nhiễu sau hai phần ba số nhịp: bộ dò lúc đo đếm thành nhịp nên báo nhịp tim cao hơn thật
        val shake = noise(0.02, seed = 8)
        val processor = EcgSignalProcessor()
        val beats = mutableListOf<SessionBeat>()
        processor.onBeatSegmentedWithIndex = { samples, peak -> beats.add(SessionBeat(samples, peak)) }
        for (i in 0 until 33 * 500) {
            if (i == 3 * 500) {
                beats.clear()
                processor.startSessionWaveformRecording()
            }
            val t = i / 500.0 - 3
            val spikes = (-4..40).filter { it % 3 != 0 }.sumOf { gauss(t, 0.6 + 0.8 * it + 0.45, 0.012, 0.25) }
            processor.processSample(((-4..40).sumOf { beat(t, 0.6 + 0.8 * it, 0.5) } + spikes + shake(t)).toFloat())
        }
        val rhythm = processor.getRhythmIntervals(processor.excludeNoisyStretches(beats.map { it.peakSampleIndex }))
        assertTrue("Dữ liệu thử phải làm bộ dò lúc đo tính sai", processor.getSessionAverageBpm() !in 70..80)
        assertEquals(75.0, processor.getSessionAverageBpm(rhythm).toDouble(), 1.0)
        val rmssd = processor.getHrvResult(rhythm).rmssdMs
        assertTrue("Nhịp đều mà RMSSD $rmssd ms", rmssd <= 25)
    }

    @Test
    fun tooFewCleanIntervalsFallBackToTheLiveHeartRate() {
        val processor = EcgSignalProcessor()
        processor.startSessionWaveformRecording()
        for (i in 0 until 20 * 500) processor.processSample((-4..40).sumOf { beat(i / 500.0, 0.6 + 0.8 * it, 0.5) }.toFloat())
        val live = processor.getSessionAverageBpm()
        assertEquals(75.0, live.toDouble(), 1.0)
        assertEquals(live, processor.getSessionAverageBpm(List(4) { RrInterval(it * 180, it * 180 + 180, 500L) }))
    }
}
