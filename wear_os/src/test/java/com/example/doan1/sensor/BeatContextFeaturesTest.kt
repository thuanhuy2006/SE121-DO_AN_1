package com.example.doan1.sensor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.sin

/**
 * Giá trị vàng lấy từ ai_pipeline/beat_context_features.py; test_filter.py (TestBeatContextGolden) kiểm tra cùng
 * các con số này ở phía Python. Lệch ở đây nghĩa là model tầng 2 nhận đầu vào khác lúc huấn luyện.
 */
class BeatContextFeaturesTest {

    private val goldenPeaks = intArrayOf(400, 700, 1004, 1302, 1604, 1794, 2204, 2504, 2724, 3104, 4004, 4305, 4604)

    private fun goldenBeats() = List(13) { k ->
        val width = if (k == 8) 14.0 else 4.0
        val pWave = if (k == 5) 0.0 else 0.12
        FloatArray(200) { j ->
            val d = j - 90.0
            (0.15 + 0.6 * exp(-d * d / (2 * width * width)) + pWave * exp(-(d + 45) * (d + 45) / 72.0) +
                0.2 * exp(-(d - 62) * (d - 62) / 392.0) + 0.01 * sin(0.1 * j * (k + 1))).toFloat()
        }
    }

    private fun goldenProbs() = List(13) { k ->
        val v = if (k == 8) 0.7 else 0.05 + 0.002 * k
        val s = if (k == 5) 0.3 else 0.04
        floatArrayOf((0.94 - v - s).toFloat(), s.toFloat(), v.toFloat(), 0.005f, 0.015f)
    }

    @Test
    fun matchesPythonReference() {
        val features = BeatContextFeatures.extract(goldenPeaks, goldenBeats(), goldenProbs())
        assertNotNull(features)
        assertEquals(13, features!!.size)
        assertArrayEquals(
            "Nhịp đến sớm, mất sóng P",
            floatArrayOf(
                0.633333f, 1.366667f, 0.633333f, 1.366667f, 2.157895f, 0.265f, 0.972673f, 0.998959f, 0.004045f,
                0.007146f, 0.036677f, 0.006395f, 0.361111f, 1.083333f, 0.833333f,
                0.58f, 0.3f, 0.06f, 0.005f, 0.015f, -0.256f, 0.26f, -0.002f, 0f, 0f
            ),
            features[5], 1e-4f
        )
        assertArrayEquals(
            "Nhịp QRS giãn rộng",
            floatArrayOf(
                0.733333f, 1.266667f, 0.732113f, 1.264559f, 1.727273f, 0.265f, 0.631921f, 0.725916f, 0.301896f,
                0.25317f, 0.046972f, 0.010453f, 1.055556f, 3.166667f, 0.833333f,
                0.2f, 0.04f, 0.7f, 0.005f, 0.015f, -0.636f, 0f, 0.638f, 0f, 0f
            ),
            features[8], 1e-4f
        )
        assertArrayEquals(
            "Nhịp ngay sau khoảng hở 2,5 s: khoảng R-R trước không biết nên lấy trung vị",
            floatArrayOf(
                1.0f, 1.003333f, 0.998336f, 1.001664f, 1.003333f, 0.265f, 0.997107f, 0.998918f, 0.978691f,
                0.007615f, 0.007543f, 0.007457f, 0.305556f, 0.916667f, 0.833333f,
                0.83f, 0.04f, 0.07f, 0.005f, 0.015f, -0.006f, 0f, 0.008f, 0f, 0f
            ),
            features[10], 1e-4f
        )
    }

    @Test
    fun tooFewBeatsHaveNoBaselineToCompareWith() {
        assertNull(BeatContextFeatures.extract(goldenPeaks.copyOf(7), goldenBeats().take(7), goldenProbs().take(7)))
    }

    @Test
    fun polarityIsDecidedByTheWholeSession() {
        val upright = goldenBeats()
        assertFalse(BeatContextFeatures.isSessionInverted(upright))
        // 4/13 nhịp âm là ngoại tâm thu, không phải điện cực đảo chiều
        assertFalse(BeatContextFeatures.isSessionInverted(upright.mapIndexed { i, b -> if (i < 4) flip(b) else b }))
        assertTrue(BeatContextFeatures.isSessionInverted(upright.map(::flip)))
        assertFalse(BeatContextFeatures.isSessionInverted(emptyList()))
    }

    private fun flip(beat: FloatArray) = FloatArray(beat.size) { 1f - beat[it] }
}
