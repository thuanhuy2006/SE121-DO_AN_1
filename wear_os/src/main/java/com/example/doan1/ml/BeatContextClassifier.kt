package com.example.doan1.ml

import android.content.Context
import android.util.Log
import com.example.doan1.sensor.BeatContextFeatures
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Tầng 2: phân loại lại từng nhịp trong bối cảnh cả phiên đo bằng cây tăng cường gradient
 * (beat_context.bin, định dạng mô tả trong ai_pipeline/train_beat_context.py).
 */
class BeatContextClassifier private constructor(private val model: Model?) {

    private class Tree(
        val label: Int,
        val feature: ShortArray,
        val left: ShortArray,
        val right: ShortArray,
        /** Ngưỡng của nút trong hoặc giá trị của lá */
        val value: FloatArray
    ) {
        fun score(features: FloatArray): Float {
            var at = 0
            while (feature[at] >= 0) {
                at = (if (features[feature[at].toInt()] <= value[at]) left[at] else right[at]).toInt()
            }
            return value[at]
        }
    }

    private class Model(val baseline: FloatArray, val trees: List<Tree>)

    /** Trả null khi model không dùng được; khi đó phiên đo giữ kết quả của 1D-CNN. */
    fun classify(rows: Array<FloatArray>): List<EcgClassificationResult>? {
        val model = model ?: return null
        return rows.map { features ->
            val scores = DoubleArray(model.baseline.size) { model.baseline[it].toDouble() }
            for (tree in model.trees) scores[tree.label] += tree.score(features).toDouble()
            val highest = scores.max()
            val exps = DoubleArray(scores.size) { exp(scores[it] - highest) }
            val total = exps.sum()
            BeatDecisionRules.fromSessionContext(FloatArray(scores.size) { (exps[it] / total).toFloat() })
        }
    }

    companion object {
        private const val TAG = "BeatContext"
        const val ASSET_NAME = "beat_context.bin"
        private const val MAGIC = "BCT1"
        private const val NUM_CLASSES = 5

        fun fromAssets(context: Context): BeatContextClassifier = try {
            context.assets.open(ASSET_NAME).use { read(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Không mở được $ASSET_NAME: ${e.message}")
            read(null)
        }

        fun read(stream: InputStream?): BeatContextClassifier = BeatContextClassifier(
            try {
                stream?.let { parse(it.readBytes()) }
            } catch (e: Exception) {
                Log.e(TAG, "Model tầng 2 không hợp lệ: ${e.message}")
                null
            }
        )

        private fun parse(bytes: ByteArray): Model {
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(MAGIC.length).also { data.get(it) }
            require(String(magic, Charsets.US_ASCII) == MAGIC) { "sai định dạng" }
            require(data.getInt() == BeatContextFeatures.NUM_FEATURES) { "sai số đặc trưng" }
            require(data.getInt() == NUM_CLASSES) { "sai số lớp" }
            val baseline = FloatArray(NUM_CLASSES) { data.getFloat() }
            val trees = List(data.getInt()) {
                val label = data.getInt()
                require(label in 0 until NUM_CLASSES) { "sai lớp" }
                val size = data.getInt()
                val feature = ShortArray(size)
                val left = ShortArray(size)
                val right = ShortArray(size)
                val value = FloatArray(size)
                for (i in 0 until size) {
                    feature[i] = data.getShort()
                    left[i] = data.getShort()
                    right[i] = data.getShort()
                    value[i] = data.getFloat()
                    // Con luôn đứng sau cha nên duyệt cây chắc chắn kết thúc
                    require(feature[i] < 0 || (left[i] in (i + 1) until size && right[i] in (i + 1) until size)) { "cây hỏng" }
                    require(feature[i] < BeatContextFeatures.NUM_FEATURES) { "sai đặc trưng" }
                }
                Tree(label, feature, left, right, value)
            }
            require(!data.hasRemaining()) { "thừa dữ liệu" }
            return Model(baseline, trees)
        }
    }
}
