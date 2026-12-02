package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
