package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp

/** Nhận ra đoạn đường nền trôi do tiếp xúc chưa vững, mà không nhầm với nhịp thất rộng. */
class SignalStabilityTest {

    private val fs = 500.0

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    private fun sinusBeat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * mv) + gauss(t, r, 0.011, mv) +
            gauss(t, r + 0.028, 0.009, -0.20 * mv) + gauss(t, r + 0.28, 0.038, 0.2 * mv)

    private fun wideBeat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r, 0.028, -mv) + gauss(t, r + 0.30, 0.055, 0.35 * mv)

    /** Điện thế điện cực nhảy rồi hồi dần, như lúc vừa đặt ngón tay */
    private fun contactShift(t: Double, at: Double, mv: Double): Double =
        if (t < at) 0.0 else mv * (1 - exp(-(t - at) / 0.1)) * exp(-(t - at) / 0.6)

    private val rs = generateSequence(0.5) { it + 0.8 }.takeWhile { it < 39.5 }.toList()

    private class Session(val processor: EcgSignalProcessor, val peaks: MutableList<Int>)

    private fun record(seconds: Double, startAt: Double = 0.0, signal: (Double) -> Double): Session {
        val session = Session(EcgSignalProcessor(), mutableListOf())
        session.processor.onBeatSegmentedWithIndex = { _, peak -> session.peaks.add(peak) }
        val startSample = (startAt * fs).toInt()
        for (i in 0 until (seconds * fs).toInt()) {
            if (i == startSample) {
                session.peaks.clear()
                session.processor.startSessionWaveformRecording()
            }
            session.processor.processSample(signal(i / fs).toFloat())
        }
        return session
    }

    @Test
    fun steadySignalIsEntirelyClean() {
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        assertEquals(30f, noise.cleanSeconds, 0.2f)
        assertTrue(s.peaks.none { noise.isNoisyAt(it) })
    }

    @Test
    fun driftingStretchIsMarkedAndTheRestIsKept() {
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + contactShift(t, 18.0, 2.5) }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        // Nhiễu bắt đầu ở giây 15 của phiên
        assertTrue("Nhịp ngay trong nhiễu phải bị bỏ", s.peaks.filter { it in 5430..6000 }.all { noise.isNoisyAt(it) })
        assertTrue("Nhịp xa nhiễu phải được giữ", s.peaks.filter { it < 4700 || it > 7200 }.none { noise.isNoisyAt(it) })
        assertTrue("Còn ${noise.cleanSeconds} giây sạch", noise.cleanSeconds in 23f..28f)
    }

    @Test
    fun wideVentricularBeatsAreNotMistakenForNoise() {
        val s = record(33.0, startAt = 3.0) { t ->
            rs.withIndex().sumOf { (i, r) -> if (i % 4 == 3) wideBeat(t, r, 1.2) else sinusBeat(t, r, 0.8) }
        }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        assertTrue("Nhịp thất bị coi là nhiễu: còn ${noise.cleanSeconds} giây sạch", noise.cleanSeconds > 29f)
    }

    @Test
    fun ventricularBeatsMuchTallerThanNormalOnesAreKept() {
        // Nhịp thường chỉ 0,3 mV, nhịp thất 1,6 mV rộng 160 ms, sóng T ngược chiều rộng 240 ms
        val s = record(33.0, startAt = 3.0) { t ->
            rs.withIndex().sumOf { (i, r) ->
                if (i % 5 == 4) gauss(t, r, 0.04, 1.6) + gauss(t, r + 0.32, 0.06, -0.6) else sinusBeat(t, r, 0.3)
            }
        }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        assertTrue("Nhịp thất bị coi là nhiễu: còn ${noise.cleanSeconds} giây sạch", noise.cleanSeconds > 28f)
    }

    @Test
    fun rrIntervalsTouchingNoiseAreRemoved() {
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + contactShift(t, 18.0, 2.5) }
        val before = s.processor.getSessionRr().size
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        val kept = s.processor.getSessionRr()
        assertTrue("Phải bỏ bớt R-R trong nhiễu ($before -> ${kept.size})", kept.size < before && kept.size >= 25)
        assertTrue(kept.none { rr -> (rr.fromPeak..rr.toPeak).any { noise.isNoisyAt(it) } })
    }

    @Test
    fun qualityScoreIsTheShareOfCleanSignal() {
        assertEquals(50, NoiseMap(BooleanArray(300) { it < 150 }).cleanPercent)
        assertEquals(100, NoiseMap(BooleanArray(300)).cleanPercent)
        assertEquals(0, NoiseMap(BooleanArray(0)).cleanPercent)
    }

    @Test
    fun emptyRecordingHasNoCleanSignal() {
        val processor = EcgSignalProcessor()
        processor.startSessionWaveformRecording()
        assertEquals(0f, processor.excludeNoisyStretches(emptyList()).cleanSeconds, 0f)
    }

    @Test
    fun baselineIsCalmOnlyAfterTheContactShiftHasPassed() {
        val processor = EcgSignalProcessor()
        val calmAt = mutableListOf<Double>()
        for (i in 0 until (9.0 * fs).toInt()) {
            val t = i / fs
            processor.processSample((rs.sumOf { sinusBeat(t, it, 0.6) } + contactShift(t, 1.5, 2.0)).toFloat())
            if (i > 0 && i % 250 == 0 && processor.isBaselineCalm()) calmAt.add(t)
        }
        assertFalse("Đang trôi mà báo ổn định: $calmAt", calmAt.any { it < 3.5 })
        assertTrue("Tín hiệu đã yên mà vẫn chưa báo ổn định: $calmAt", calmAt.count { it >= 7.0 } >= 3)
    }

    @Test
    fun sessionStartedAfterSettlingForgetsTheContactArtifact() {
        // Cú chạm 2 mV trước khi phiên bắt đầu ở giây thứ 6
        val s = record(36.0, startAt = 6.0) { t ->
            val touch = if (t in 0.6..1.4) 2.4 * kotlin.math.sin(2 * Math.PI * 9.0 * t) else 0.0
            rs.sumOf { sinusBeat(t, it, 0.5) } + touch
        }
        val expected = rs.filter { it in 6.3..35.3 }.map { ((it - 6.0) * 360).toInt() }
        for (r in expected) {
            assertTrue("Sót nhịp ở ${r / 360f} giây sau khi phiên bắt đầu", s.peaks.any { abs(it - r) < 12 })
        }
        assertTrue("R-R phải đều: ${s.processor.getSessionRrIntervals()}", s.processor.getSessionRrIntervals().all { it in 790L..810L })
        assertTrue("Không có R-R nào từ trước phiên", s.processor.getSessionRr().size <= s.peaks.size)
    }

    /** Run cơ dải 10-45 Hz, độ lệch chuẩn [rmsMv], chỉ có trong khoảng [from, to) giây */
    private fun tremor(seed: Long, rmsMv: Double, from: Double, to: Double): (Double) -> Double {
        val random = java.util.Random(seed)
        val tones = List(60) { (10.0 + 35.0 * random.nextDouble()) to 2 * Math.PI * random.nextDouble() }
        val scale = rmsMv / kotlin.math.sqrt(tones.size / 2.0)
        return { t -> if (t < from || t >= to) 0.0 else scale * tones.sumOf { (f, p) -> kotlin.math.sin(2 * Math.PI * f * t + p) } }
    }

    @Test
    fun muscleTremorStretchIsMarkedAndTheRestIsKept() {
        // QRS 0,35 mV như các phiên đo thật bị nhiễu; run tay từ giây 13 tới 23 của phiên
        val noise = tremor(3, rmsMv = 0.085, from = 16.0, to = 26.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.35) } + noise(t) }
        val map = s.processor.excludeNoisyStretches(s.peaks)
        assertTrue("Còn ${map.cleanSeconds} giây sạch", map.cleanSeconds in 17f..22f)
        assertTrue("Giữa đoạn run tay phải là nhiễu", map.isNoisyAt(18 * 360))
        assertTrue("Xa đoạn run tay phải sạch", !map.isNoisyAt(5 * 360) && !map.isNoisyAt(28 * 360))
        assertTrue(map.isTremorAt(18 * 360))
    }

    @Test
    fun lightTremorLikeAGoodRecordingIsKept() {
        // Mức nhiễu của các phiên đo tốt ngày 07/12: khoảng 1/40 biên độ QRS
        val noise = tremor(4, rmsMv = 0.6 / 40, from = 0.0, to = 99.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + noise(t) }
        assertEquals(30f, s.processor.excludeNoisyStretches(s.peaks).cleanSeconds, 0.2f)
    }

    /** Mức run cơ đo được của từng giây trong phiên, sau khi bỏ 2 giây đầu và cuối */
    private fun measuredTremor(s: Session): Float =
        s.processor.sessionNoiseMap(s.peaks).tremorPerSecond().drop(2).dropLast(2).sorted().let { it[it.size / 2] }

    @Test
    fun moderateTremorIsKeptNowThatTheModelKnowsWatchNoise() {
        // Run cơ 10-45 Hz còn khoảng một phần ba sau khi lọc 40 Hz và trừ trung bình 25 ms. Mức này trên DS1 không gây báo nhầm
        val noise = tremor(16, rmsMv = 0.06, from = 0.0, to = 99.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + noise(t) }
        assertTrue("Mức run cơ đo được ${measuredTremor(s)}", measuredTremor(s) in 0.028f..0.04f)
        val clean = s.processor.excludeNoisyStretches(s.peaks).cleanSeconds
        assertTrue("Còn $clean giây sạch", clean > 27f)
    }

    @Test
    fun tremorFoundBetweenBeatsIsStillReportedAsTremor() {
        val noise = tremor(16, rmsMv = 0.1, from = 0.0, to = 99.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + noise(t) }
        assertEquals(SignalProblem.TREMOR, s.processor.recentSignalProblem(s.peaks))
    }

    @Test
    fun tremorAboveTheLimitIsStillMarked() {
        // DS1 ghép run tay: phiên bình thường gần như không bị báo nhầm tới 0,06, rồi 5% ở 0,06-0,07 và 14% ở 0,07-0,08: vẫn phải loại
        val noise = tremor(17, rmsMv = 0.14, from = 0.0, to = 99.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + noise(t) }
        assertTrue("Mức run cơ đo được ${measuredTremor(s)}", measuredTremor(s) > 0.06f)
        assertTrue(s.processor.excludeNoisyStretches(s.peaks).cleanSeconds < 5f)
    }

    @Test
    fun recentProblemTellsTremorFromDrift() {
        val quiet = record(13.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } }
        assertEquals(SignalProblem.NONE, quiet.processor.recentSignalProblem(quiet.peaks))
        val shaky = tremor(5, rmsMv = 0.13, from = 9.0, to = 99.0)
        val tremorSession = record(13.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.4) } + shaky(t) }
        assertEquals(SignalProblem.TREMOR, tremorSession.processor.recentSignalProblem(tremorSession.peaks))
        val drifting = record(13.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + contactShift(t, 11.0, 2.5) }
        assertEquals(SignalProblem.DRIFT, drifting.processor.recentSignalProblem(drifting.peaks))
    }

    // --- Mức nhiễu từng giây (để hiệu chỉnh ngưỡng trên đồng hồ thật) và kiểm tra lúc chờ ổn định ---

    @Test
    fun noiseLevelOfEverySecondIsKept() {
        val noise = tremor(6, rmsMv = 0.085, from = 16.0, to = 26.0)
        val s = record(33.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.35) } + noise(t) }
        val map = s.processor.excludeNoisyStretches(s.peaks)
        val tremorLevels = map.tremorPerSecond()
        val driftLevels = map.driftPerSecond()
        assertEquals(30, tremorLevels.size)
        assertEquals(30, driftLevels.size)
        assertTrue("Giây 15-20 phải vượt ngưỡng run cơ: ${tremorLevels.toList()}",
            (15..20).all { tremorLevels[it] > SignalStability.MAX_TREMOR_RATIO })
        assertTrue("Giây 2-10 phải dưới ngưỡng: ${tremorLevels.toList()}",
            (2..10).all { tremorLevels[it] < SignalStability.MAX_TREMOR_RATIO / 2 })
        assertTrue(driftLevels.all { it < SignalStability.MAX_DRIFT_RATIO })
    }

    @Test
    fun recentNoiseLevelIsAboveOneOnlyWhileNoisy() {
        val quiet = record(13.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } }
        assertTrue(quiet.processor.sessionNoiseMap(quiet.peaks).recentLevel() < 0.5f)
        val shaky = tremor(7, rmsMv = 0.08, from = 9.0, to = 99.0)
        val noisy = record(13.0, startAt = 3.0) { t -> rs.sumOf { sinusBeat(t, it, 0.4) } + shaky(t) }
        assertTrue(noisy.processor.sessionNoiseMap(noisy.peaks).recentLevel() > 1f)
    }

    private fun settlingCheckAfter(seconds: Double, signal: (Double) -> Double): SignalCheck? {
        val processor = EcgSignalProcessor()
        for (i in 0 until (seconds * fs).toInt()) processor.processSample(signal(i / fs).toFloat())
        return processor.settlingSignalCheck()
    }

    @Test
    fun settlingCheckNeedsTwoSecondsOfSignal() {
        assertEquals(null, settlingCheckAfter(1.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } })
    }

    @Test
    fun settlingCheckPassesAQuietSignal() {
        val check = settlingCheckAfter(6.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } }!!
        assertEquals(SignalProblem.NONE, check.problem)
        assertTrue("Mức nhiễu ${check.level}", check.level < 0.5f)
    }

    @Test
    fun settlingCheckWaitsForTremorToStop() {
        val shaky = tremor(8, rmsMv = 0.085, from = 0.0, to = 99.0)
        val check = settlingCheckAfter(6.0) { t -> rs.sumOf { sinusBeat(t, it, 0.35) } + shaky(t) }!!
        assertEquals(SignalProblem.TREMOR, check.problem)
        assertTrue("Mức nhiễu ${check.level}", check.level > 1f)
    }

    @Test
    fun settlingCheckKeepsALightTremorLikeAGoodRecording() {
        val light = tremor(9, rmsMv = 0.6 / 40, from = 0.0, to = 99.0)
        assertEquals(SignalProblem.NONE, settlingCheckAfter(6.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + light(t) }!!.problem)
    }

    @Test
    fun settlingCheckReportsADriftingContact() {
        val check = settlingCheckAfter(4.0) { t -> rs.sumOf { sinusBeat(t, it, 0.6) } + contactShift(t, 2.5, 2.0) }!!
        assertEquals(SignalProblem.DRIFT, check.problem)
    }

    @Test
    fun settlingCheckJudgesTremorLikeTheEndOfSessionNoiseMap() {
        // Phiên đo thật sáng 09/12: QRS nhỏ (0,3-0,4 mV), bản đồ nhiễu cuối phiên thấy run tay suốt phiên, mà bước chờ lại cho
        // bắt đầu ngay vì lấy biên độ cả đoạn (gồm cả đỉnh nhiễu) làm biên độ QRS. So hai cách đo tại cùng thời điểm.
        // Nhiễu trắng dải rộng tới 250 Hz như cảm biến thật, không chỉ dải 10-45 Hz
        for ((seed, rms) in listOf(11L to 0.012, 12L to 0.016, 13L to 0.02)) {
            val random = java.util.Random(seed)
            val white = DoubleArray((14.0 * fs).toInt()) { rms * random.nextGaussian() }
            val shaky = { t: Double -> white[(t * fs).toInt().coerceIn(white.indices)] }
            val processor = EcgSignalProcessor()
            val peaks = mutableListOf<Int>()
            processor.onBeatSegmentedWithIndex = { _, peak -> peaks.add(peak) }
            val gaps = mutableListOf<Float>()
            for (i in 0 until (14.0 * fs).toInt()) {
                if (i == (3.0 * fs).toInt()) processor.startSessionWaveformRecording()
                processor.processSample((rs.sumOf { sinusBeat(i / fs, it, 0.32) } + shaky(i / fs)).toFloat())
                if (i >= 8 * fs && i % 500 == 499) {
                    val map = processor.sessionNoiseMap(peaks).recentLevel(seconds = 2)
                    gaps.add(abs(processor.settlingSignalCheck()!!.level - map) / map)
                }
            }
            assertTrue("Nhiễu $rms mV: lệch giữa lúc chờ và cuối phiên $gaps", gaps.average() < 0.12)
        }
    }

    @Test
    fun settlingCheckIsNotFooledByASingleSpike() {
        // Gai nhiễu ngắn (chạm, cọ dây đeo) cao gấp 3 QRS: lấy biên độ cả đoạn làm biên độ QRS thì run tay trông nhỏ đi 3 lần
        val shaky = tremor(14, rmsMv = 0.09, from = 0.0, to = 99.0)
        val check = settlingCheckAfter(8.0) { t ->
            val spike = if ((t % 2.0) in 1.20..1.23) 1.2 else 0.0
            rs.sumOf { sinusBeat(t, it, 0.35) } + shaky(t) + spike
        }!!
        assertEquals("Mức nhiễu ${check.level}", SignalProblem.TREMOR, check.problem)
    }

    @Test
    fun settlingCheckDoesNotPassBeforeAnyBeatIsFound() {
        // Giây thứ 3: bộ dò nhịp còn đang học nên chưa có nhịp nào để lấy biên độ QRS; không được cho bắt đầu đếm chỉ vì
        // biên độ cả đoạn (có gai nhiễu) làm run tay trông nhỏ
        val shaky = tremor(15, rmsMv = 0.1, from = 0.0, to = 99.0)
        val signal = { t: Double -> rs.sumOf { sinusBeat(t, it, 0.35) } + shaky(t) + if ((t % 2.0) in 1.20..1.23) 1.2 else 0.0 }
        for (seconds in listOf(2.7, 3.0, 3.3)) {
            val check = settlingCheckAfter(seconds, signal)
            assertTrue("Ở giây $seconds mức ${check?.level}", check?.problem != SignalProblem.NONE)
        }
    }

    @Test
    fun leadOffStretchIsNotCleanAndIncludesSettlingAfterContactReturns() {
        // 10 giây sóng phẳng (không run cơ, không trôi nền), ngón tay hở đúng 1 giây ở giây thứ 4
        val waveform = FloatArray(360 * 10)
        val leadOff = BooleanArray(waveform.size) { it in 360 * 4 until 360 * 5 }
        assertEquals(10f, SignalStability.noiseMap(waveform, emptyList()).cleanSeconds, 0.01f)
        // 1 giây hở + 0,5 giây lắng sau khi chạm lại = 1,5 giây không sạch, được bù ở phần đo thêm
        assertEquals(8.5f, SignalStability.noiseMap(waveform, emptyList(), leadOff).cleanSeconds, 0.01f)
    }
}
