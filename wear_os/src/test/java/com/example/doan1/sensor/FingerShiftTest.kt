package com.example.doan1.sensor

import com.example.doan1.ml.EcgClassificationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Ngón tay xê dịch sinh gai cao hơn nhịp tim và bị gọi là nhịp thất: phải loại, nhưng không được loại nhịp thất thật */
class FingerShiftTest {

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    private fun beat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * mv) + gauss(t, r, 0.011, mv) +
            gauss(t, r + 0.028, 0.009, -0.20 * mv) + gauss(t, r + 0.28, 0.038, 0.2 * mv)

    private fun wideBeat(t: Double, r: Double, mv: Double): Double = gauss(t, r, 0.04, mv) + gauss(t, r + 0.30, 0.06, -0.35 * mv)

    private fun noise(mv: Double, seed: Long): (Double) -> Double {
        val random = java.util.Random(seed)
        val tones = List(40) { (5.0 + 15.0 * random.nextDouble()) to 2 * PI * random.nextDouble() }
        return { t -> mv / sqrt(20.0) * tones.sumOf { (f, p) -> sin(2 * PI * f * t + p) } }
    }

    private val shake = noise(0.01, seed = 3)
    private val steady = List(36) { 0.6 + 0.8 * it }

    private fun wave(signal: (Double) -> Double) = FloatArray(30 * 360) { (signal(it / 360.0) + shake(it / 360.0)).toFloat() }

    private fun analyzed(seconds: Double, classId: Int) = AnalyzedBeat(
        SessionBeat(FloatArray(200), (seconds * 360).toInt()),
        EcgClassificationResult(classId = classId, isValid = true)
    )

    /** Nhịp đều 0,5 mV, các nhịp ở [wideAt] thay bằng nhịp thất cao [mv] đến sớm 0,2 giây */
    private fun withWideBeats(wideAt: Set<Int>, mv: Double): Pair<FloatArray, List<AnalyzedBeat>> {
        val times = steady.mapIndexed { i, r -> if (i in wideAt) r - 0.2 else r }
        val signal = wave { t -> times.withIndex().sumOf { (i, r) -> if (i in wideAt) wideBeat(t, r, mv) else beat(t, r, 0.5) } }
        return signal to times.mapIndexed { i, r -> analyzed(r, if (i in wideAt) 2 else 0) }
    }

    /** Gai do ngón tay xê dịch: mỗi gai một hình, cao gấp 2-4 lần nhịp thường */
    private val spikes: List<Pair<Double, (Double) -> Double>> = listOf(
        11.05 to { t -> gauss(t, 11.05, 0.02, -1.4) + gauss(t, 11.12, 0.05, 0.6) },
        11.45 to { t -> gauss(t, 11.45, 0.05, 1.1) + gauss(t, 11.38, 0.012, -0.8) },
        11.9 to { t -> gauss(t, 11.9, 0.015, -1.7) + gauss(t, 11.96, 0.02, 1.0) + gauss(t, 12.05, 0.06, -0.5) }
    )

    @Test
    fun spikesTallerThanTheHeartbeatAreAFingerShift() {
        val signal = wave { t -> steady.sumOf { beat(t, it, 0.5) } + spikes.sumOf { (_, shape) -> shape(t) } }
        val beats = steady.filterNot { it in 10.9..12.2 }.map { analyzed(it, 0) } + spikes.map { (r, _) -> analyzed(r, 2) }
        assertEquals(spikes.map { (it.first * 360).toInt() }, FingerShift.find(signal, beats.sortedBy { it.beat.peakSampleIndex }))
    }

    @Test
    fun ventricularBeatsThatRepeatAreKeptHoweverTall() {
        for (mv in listOf(0.4, 0.8, 2.0)) {
            val (signal, beats) = withWideBeats(setOf(4, 13, 22), mv)
            assertEquals("Nhịp thất cao $mv mV", emptyList<Int>(), FingerShift.find(signal, beats))
        }
    }

    @Test
    fun singleVentricularBeatOfOrdinaryHeightIsKept() {
        val (signal, beats) = withWideBeats(setOf(13), 0.6)
        assertEquals(emptyList<Int>(), FingerShift.find(signal, beats))
    }

    @Test
    fun onlyBeatsCalledVentricularAreJudged() {
        val signal = wave { t -> steady.sumOf { beat(t, it, 0.5) } + spikes.sumOf { (_, shape) -> shape(t) } }
        val beats = (steady.filterNot { it in 10.9..12.2 } + spikes.map { it.first }).sorted().map { analyzed(it, 0) }
        assertEquals(emptyList<Int>(), FingerShift.find(signal, beats))
    }

    @Test
    fun nothingToJudgeInAnEmptySession() {
        assertEquals(emptyList<Int>(), FingerShift.find(FloatArray(0), emptyList()))
    }

    @Test
    fun watchSessionDropsTheShiftAndEverythingMeasuredThere() {
        // Như phiên 25/12 13:23: gai cao gấp 2-4 lần nhịp tim trong khoảng 1 giây, bản đồ nhiễu coi là sóng sạch vì đã tính chính gai là nhịp
        val heartbeats = List(42) { 0.6 + 0.8 * (it - 4) }
        val processor = EcgSignalProcessor()
        val live = mutableListOf<SessionBeat>()
        processor.onBeatSegmentedWithIndex = { samples, peak -> live.add(SessionBeat(samples, peak)) }
        for (i in 0 until 33 * 500) {
            if (i == 3 * 500) {
                live.clear()
                processor.startSessionWaveformRecording()
            }
            val t = i / 500.0 - 3
            processor.processSample((heartbeats.sumOf { beat(t, it, 0.5) } + spikes.sumOf { (_, shape) -> shape(t) } + shake(t)).toFloat())
        }
        val before = processor.excludeNoisyStretches(live.map { it.peakSampleIndex })
        val beats = processor.beatsOnCleanWaveform(before).map { beat ->
            val isReal = heartbeats.any { abs(it * 360 - beat.peakSampleIndex) <= 25 } && beat.peakSampleIndex !in 3900..4400
            AnalyzedBeat(beat, EcgClassificationResult(classId = if (isReal) 0 else 2, isValid = true))
        }
        val falseBeats = beats.filter { it.result.classId == 2 }
        assertTrue("Dữ liệu thử phải có gai bị đếm là nhịp", falseBeats.size >= 2)

        val after = processor.excludeFingerShifts(before, beats)
        assertEquals("Gai còn sót", emptyList<Int>(), falseBeats.map { it.beat.peakSampleIndex }.filterNot(after::isNoisyAt))
        assertTrue("Còn ${after.cleanSeconds} giây sạch", after.cleanSeconds in before.cleanSeconds - 4f..before.cleanSeconds - 1f)
        assertTrue(processor.getSessionRr().all { after.isCleanBetween(it.fromPeak, it.toPeak) })
        assertTrue("Phần còn lại phải giữ nguyên", beats.count { it.result.classId == 0 && !after.isNoisyAt(it.beat.peakSampleIndex) } >= 28)
    }
}
