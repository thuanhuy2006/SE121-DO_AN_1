package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfibFeatureExtractorTest {

    private val goldenRrMs = listOf(
        820L, 790L, 845L, 810L, 780L, 860L, 805L, 830L, 795L,
        850L, 815L, 785L, 840L, 800L, 825L, 810L, 795L, 835L
    )

    private val expectedFeatures = floatArrayOf(
        816.11108398f,
        22.88592148f,
        41.85057449f,
        0.02804266f,
        0.05128049f,
        0.29411766f,
        29.58624649f,
        13.12192249f,
        2.25471902f,
        0.0f,
        0.8125f,
        0.98692572f
    )

    @Test
    fun testExactParityWithPythonAfibFeatures() {
        val actual = AfibFeatureExtractor.extractFeatures(goldenRrMs)
        assertNotNull(actual)
        assertEquals(AfibFeatureExtractor.NUM_FEATURES, actual!!.size)
        for (i in expectedFeatures.indices) {
            assertEquals("Mismatch tại feature index $i", expectedFeatures[i], actual[i], 1e-3f)
        }
    }

    @Test
    fun testPhysiologicalBoundsAndMinimumRrCount() {
        val withOutliers = listOf(220L, 329L) + goldenRrMs + listOf(2001L, 2800L)
        val filtered = AfibFeatureExtractor.extractFeatures(withOutliers)
        assertNotNull(filtered)
        for (i in expectedFeatures.indices) {
            assertEquals(expectedFeatures[i], filtered!![i], 1e-3f)
        }

        assertNull(AfibFeatureExtractor.extractFeatures(goldenRrMs.take(14)))
    }

    /** Dựng các khoảng R-R và nhãn từng nhịp (theo vị trí đỉnh) từ danh sách (khoảng cách tới nhịp trước, lớp AAMI) */
    private fun rhythm(beats: List<Pair<Int, Int>>): Pair<List<RrInterval>, Map<Int, Int>> {
        var position = 0
        val peaks = beats.map { (ms, _) -> position += ms * 360 / 1000; position }
        val intervals = (1 until beats.size).map { RrInterval(peaks[it - 1], peaks[it], beats[it].first.toLong()) }
        return intervals to peaks.zip(beats.map { it.second }).toMap()
    }

    @Test
    fun prematureBeatsDoNotMakeASteadyRhythmLookIrregular() {
        // Nhịp nền đều 800 ms, thỉnh thoảng có một nhịp thất hoặc nhịp trên thất đến sớm rồi nghỉ bù
        val (intervals, classes) = rhythm(List(35) { i ->
            when (i % 8) {
                5 -> 500 to (if (i < 16) 2 else 1)
                6 -> 1100 to 0
                else -> 800 to 0
            }
        })
        val allIntervals = AfibFeatureExtractor.extractFeatures(intervals.map { it.ms })!!
        val steadyOnly = AfibFeatureExtractor.extractFeaturesWithoutEctopy(intervals, classes)!!
        assertTrue("Tính cả nhịp sớm thì R-R dao động mạnh: ${allIntervals[1]}", allIntervals[1] > 100f)
        assertEquals("Bỏ khoảng kề nhịp sớm thì nhịp nền đều tuyệt đối", 0f, steadyOnly[1], 1e-3f)
        assertEquals(800f, steadyOnly[0], 1e-3f)
    }

    @Test
    fun beatLabelsAreFoundEvenWhenThePeaksWereMovedSlightly() {
        // Nhịp được gán lớp theo đỉnh dò lúc đo, còn khoảng R-R lấy từ đỉnh dò lại trên sóng sạch nên lệch vài mẫu
        val (intervals, classes) = rhythm(List(35) { i -> if (i % 8 == 5) 500 to 2 else if (i % 8 == 6) 1100 to 0 else 800 to 0 })
        val moved = classes.mapKeys { it.key + 7 }
        val steadyOnly = AfibFeatureExtractor.extractFeaturesWithoutEctopy(intervals, moved)!!
        assertEquals("Nhịp thất phải được nhận ra dù đỉnh lệch 7 mẫu", 0f, steadyOnly[1], 1e-3f)
    }

    @Test
    fun bigeminyHasNoCleanIntervalToJudge() {
        val (intervals, classes) = rhythm(List(40) { if (it % 2 == 0) 1000 to 0 else 500 to 2 })
        assertNull(AfibFeatureExtractor.extractFeaturesWithoutEctopy(intervals, classes))
    }

    @Test
    fun manySupraventricularLabelsDoNotHideAFib() {
        // Khi rung nhĩ, nhịp đến sớm hay bị gán nhầm là S; bỏ hết thì không còn gì để xét nên chỉ bỏ nhịp thất
        val (intervals, classes) = rhythm(List(40) { i -> (500 + (i * 137) % 600) to (if (i == 20) 2 else if (i % 2 == 0) 1 else 0) })
        val expected = AfibFeatureExtractor.extractFeatures(intervals.filterIndexed { i, _ -> i != 19 && i != 20 }.map { it.ms })!!
        val actual = AfibFeatureExtractor.extractFeaturesWithoutEctopy(intervals, classes)!!
        for (i in expected.indices) assertEquals(expected[i], actual[i], 1e-3f)
    }
}
