package com.example.doan1.sensor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Chạm phím mà không đeo đồng hồ: có tiếp xúc nhưng sóng chỉ có nhiễu, không có nhịp tim */
class HeartbeatPresenceTest {

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    private fun beat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * mv) + gauss(t, r, 0.011, mv) +
            gauss(t, r + 0.028, 0.009, -0.20 * mv) + gauss(t, r + 0.28, 0.038, 0.2 * mv)

    private fun heart(bpm: Int, mv: Double): (Double) -> Double {
        val times = generateSequence(0.4) { it + 60.0 / bpm }.takeWhile { it < 20.0 }.toList()
        return { t -> times.sumOf { beat(t, it, mv) } }
    }

    /** Nhiễu 3-40 Hz, độ lệch chuẩn [mv] */
    private fun noise(mv: Double, seed: Long): (Double) -> Double {
        val random = java.util.Random(seed)
        val tones = List(120) { (3.0 + 37.0 * random.nextDouble()) to 2 * PI * random.nextDouble() }
        return { t -> mv / sqrt(60.0) * tones.sumOf { (f, p) -> sin(2 * PI * f * t + p) } }
    }

    private fun window(signal: (Double) -> Double) =
        FloatArray(HeartbeatPresence.WINDOW_SAMPLES) { signal(it / 360.0).toFloat() }

    @Test
    fun heartbeatIsSeenAtEveryUsualRate() {
        for (bpm in listOf(45, 60, 72, 100, 150)) {
            val signal = heart(bpm, mv = 0.5)
            val shake = noise(0.02, seed = bpm.toLong())
            assertTrue("$bpm nhịp/phút", HeartbeatPresence.isVisible(window { signal(it) + shake(it) }))
        }
    }

    @Test
    fun weakHeartbeatIsStillSeen() {
        val signal = heart(75, mv = 0.25)
        val shake = noise(0.015, seed = 3)
        assertTrue(HeartbeatPresence.isVisible(window { signal(it) + shake(it) }))
    }

    @Test
    fun invertedHeartbeatIsSeenToo() {
        val signal = heart(75, mv = -0.5)
        assertTrue(HeartbeatPresence.isVisible(window(signal)))
    }

    @Test
    fun noiseAloneIsNotAHeartbeat() {
        for (seed in 1L..10L) {
            assertFalse("Nhiễu $seed", HeartbeatPresence.isVisible(window(noise(0.03, seed))))
            assertFalse("Nhiễu mạnh $seed", HeartbeatPresence.isVisible(window(noise(0.5, seed))))
        }
    }

    @Test
    fun flatSignalIsNotAHeartbeat() {
        assertFalse(HeartbeatPresence.isVisible(window { 0.0 }))
    }

    // ---- Khi nào mới coi là chưa đeo ----

    private fun WearCheck.pass(seconds: Int, isHeartbeatMissing: Boolean) = apply { repeat(seconds) { secondPassed(isHeartbeatMissing) } }

    @Test
    fun missingHeartbeatIsReportedOnlyAfterItLasts() {
        val check = WearCheck()
        assertFalse("7 giây đầu điện thế còn lắng và chưa đủ sóng, 2 giây sau chưa đủ lâu", check.pass(9, true).seemsNotWorn)
        assertTrue(check.pass(1, true).seemsNotWorn)
        assertFalse("Đeo vào và thấy nhịp tim là thôi nhắc", check.pass(1, false).seemsNotWorn)
    }

    @Test
    fun noiseAfterASeenHeartbeatIsNotBlamedOnTheWatch() {
        val worn = WearCheck().pass(10, false)
        assertFalse("Đã thấy nhịp tim thì chắc chắn đang đeo", worn.pass(20, true).seemsNotWorn)
        worn.contactLost()
        assertTrue("Chạm lại là xét lại từ đầu, có thể vừa tháo đồng hồ", worn.pass(10, true).seemsNotWorn)
    }

    @Test
    fun oneLuckyNoiseSpikeIsNotAHeartbeat() {
        assertTrue(WearCheck().pass(8, true).pass(1, false).pass(3, true).seemsNotWorn)
    }

    @Test
    fun answerIsKeptWhenTheFingerLeaves() {
        val check = WearCheck().pass(12, true)
        check.contactLost()
        assertTrue("Lý do dừng phiên cần biết trước đó có thấy nhịp tim không", check.seemsNotWorn)
        assertFalse("Vừa chạm lại thì chưa nhắc", check.pass(1, true).seemsNotWorn)
    }

    /** Đi qua cả bộ lọc của đồng hồ, có điện áp nền và điện lưới như cảm biến thật */
    private fun processed(seconds: Int, signal: (Double) -> Double) = EcgSignalProcessor().apply {
        for (i in 0 until seconds * 500) {
            val t = i / 500.0
            processSample((150.0 + 0.05 * sin(2 * PI * 50.1 * t) + signal(t)).toFloat())
        }
    }

    @Test
    fun processorReportsAMissingHeartbeatOnlyWhenItHasEnoughSignal() {
        val shake = noise(0.03, seed = 2)
        assertFalse("Chưa đủ 6 giây sóng thì chưa kết luận", processed(5, shake).isHeartbeatMissing())
        assertTrue(processed(10, shake).isHeartbeatMissing())
        val signal = heart(70, mv = 0.5)
        assertFalse(processed(10) { signal(it) + shake(it) }.isHeartbeatMissing())
    }
}
