package com.example.doan1.ml

import com.example.doan1.sensor.BeatContextFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

class BeatContextClassifierTest {

    /** Một cây duy nhất: đặc trưng 0 (R-R trước / trung vị) <= 0.8 thì cộng 3 điểm cho lớp S, ngược lại trừ 3 */
    private fun prematureBeatModel(numFeatures: Int = BeatContextFeatures.NUM_FEATURES): ByteArray =
        ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("BCT1".toByteArray())
            putInt(numFeatures).putInt(5)
            floatArrayOf(1f, 0f, -2f, -2f, -2f).forEach { putFloat(it) }
            putInt(1)
            putInt(1).putInt(3)
            putShort(0).putShort(1).putShort(2).putFloat(0.8f)
            putShort(-1).putShort(0).putShort(0).putFloat(3f)
            putShort(-1).putShort(0).putShort(0).putFloat(-3f)
        }.let { it.array().copyOf(it.position()) }

    private fun row(rrPre: Float) = FloatArray(BeatContextFeatures.NUM_FEATURES).also { it[0] = rrPre }

    @Test
    fun treeScoresBecomeSoftmaxProbabilities() {
        val classifier = BeatContextClassifier.read(ByteArrayInputStream(prematureBeatModel()))
        val results = classifier.classify(arrayOf(row(0.7f), row(1.0f), row(0.8f)))!!
        assertEquals(listOf(1, 0, 1), results.map { it.classId })
        assertEquals("S", results[0].aamiClass)
        val expected = exp(3.0) / (exp(1.0) + exp(3.0) + 3 * exp(-2.0))
        assertEquals(expected.toFloat(), results[0].probabilities[1], 1e-5f)
    }

    /** File mẫu do ai_pipeline/train_beat_context.py ghi cùng lúc với mô hình: 25 đặc trưng rồi 5 xác suất mỗi dòng */
    @Test
    fun shippedModelGivesTheSameProbabilitiesAsPython() {
        val golden = File("src/test/resources/beat_context_golden.csv").readLines().map { line -> line.split(",").map { it.toFloat() } }
        val classifier = File("src/main/assets/beat_context.bin").inputStream().use { BeatContextClassifier.read(it) }
        val results = classifier.classify(golden.map { it.take(25).toFloatArray() }.toTypedArray())!!
        for ((expected, actual) in golden.zip(results)) {
            for (i in 0 until 5) assertEquals(expected[25 + i], actual.probabilities[i], 1e-5f)
        }
        assertEquals("Mẫu phải có đủ nhịp N, S và V", true, results.map { it.classId }.containsAll(listOf(0, 1, 2)))
    }

    @Test
    fun brokenOrMissingModelDisablesTheStageInsteadOfGuessing() {
        val rows = arrayOf(row(0.7f))
        assertNull(BeatContextClassifier.read(null).classify(rows))
        assertNull(BeatContextClassifier.read(ByteArrayInputStream("không phải model".toByteArray())).classify(rows))
        val cut = prematureBeatModel().let { it.copyOf(it.size - 5) }
        assertNull(BeatContextClassifier.read(ByteArrayInputStream(cut)).classify(rows))
        assertNull("Model dùng bộ đặc trưng khác", BeatContextClassifier.read(ByteArrayInputStream(prematureBeatModel(12))).classify(rows))
    }
}
