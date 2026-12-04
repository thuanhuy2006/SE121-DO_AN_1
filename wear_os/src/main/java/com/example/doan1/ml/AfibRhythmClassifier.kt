package com.example.doan1.ml

import android.content.Context
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class AfibResult(
    val isAfib: Boolean = false,
    val probability: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isValid: Boolean = false,
    val diagnosisText: String = "Nhịp xoang"
)

/**
 * Bộ suy luận TFLite phát hiện Rung nhĩ (AFib) mức nhịp điệu từ 12 đặc trưng R-R.
 * Input: [1, 12] Float32 (tính từ AfibFeatureExtractor)
 * Output: [1, 2] Float32 (Softmax: [Non-AFib, AFib])
 */
class AfibRhythmClassifier(
    private val context: Context,
    private val modelAsset: String = "afib_rr.tflite"
) {
    companion object {
        private const val TAG = "AfibClassifier"
        const val NUM_FEATURES = 12
        // Ngưỡng quyết định khớp afib_rr_meta.json (hiệu chỉnh 5-fold OOF đạt Specificity ≥ 95% trên validation)
        const val DEFAULT_THRESHOLD = 0.35f
    }

    private var interpreter: Interpreter? = null
    private val inputBuffer: ByteBuffer = ByteBuffer.allocateDirect(NUM_FEATURES * 4).apply {
        order(ByteOrder.nativeOrder())
    }
    private val outputBuffer: ByteBuffer = ByteBuffer.allocateDirect(2 * 4).apply {
        order(ByteOrder.nativeOrder())
    }
    var decisionThreshold: Float = DEFAULT_THRESHOLD

    init {
        initInterpreter()
    }

    private fun initInterpreter() {
        val customFile = File(context.filesDir, "models/$modelAsset")
        if (customFile.exists() && customFile.length() > 0) {
            val custom = tryCreateInterpreter("file ${customFile.name}") { loadModelFile(customFile) }
            if (custom != null) {
                interpreter = custom
                return
            }
            Log.w(TAG, "Model AFib tùy biến không hợp lệ, quay về model mặc định trong assets")
        }
        interpreter = tryCreateInterpreter("asset $modelAsset") { loadModelAsset(modelAsset) }
    }

    /** P2-1: chỉ nhận model có đúng contract [1,12] -> [1,2], tránh đọc sai bộ nhớ đệm khi model lạ. */
    private fun tryCreateInterpreter(source: String, loadBuffer: () -> ByteBuffer): Interpreter? {
        return try {
            val options = Interpreter.Options().apply {
                setNumThreads(2) // Tối ưu cho Exynos W1000
            }
            val candidate = Interpreter(loadBuffer(), options)
            val inShape = candidate.getInputTensor(0).shape()
            val outShape = candidate.getOutputTensor(0).shape()
            val valid = inShape.contentEquals(intArrayOf(1, NUM_FEATURES)) && outShape.contentEquals(intArrayOf(1, 2))
            if (!valid) {
                Log.w(TAG, "Model AFib ($source) sai contract tensor: ${inShape.contentToString()} -> ${outShape.contentToString()}")
                candidate.close()
                null
            } else {
                Log.i(TAG, "Đã khởi tạo thành công model AFib ($source)")
                candidate
            }
        } catch (e: Exception) {
            Log.w(TAG, "Chưa nạp được model AFib ($source): ${e.message}")
            null
        }
    }

    private fun loadModelAsset(assetName: String): ByteBuffer {
        context.assets.openFd(assetName).use { fileDescriptor ->
            FileInputStream(fileDescriptor.fileDescriptor).use { inputStream ->
                val fileChannel = inputStream.channel
                val startOffset = fileDescriptor.startOffset
                val declaredLength = fileDescriptor.declaredLength
                return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
            }
        }
    }

    private fun loadModelFile(file: File): ByteBuffer {
        FileInputStream(file).use { inputStream ->
            val fileChannel = inputStream.channel
            return fileChannel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
        }
    }

    /**
     * Phân loại AFib từ 12 đặc trưng R-R.
     * @param features mảng FloatArray kích thước 12
     */
    @Synchronized
    fun classify(features: FloatArray?): AfibResult {
        if (features == null || features.size != NUM_FEATURES) {
            return AfibResult(isValid = false)
        }
        val currentInterpreter = interpreter ?: run {
            initInterpreter()
            interpreter ?: return AfibResult(isValid = false)
        }

        return try {
            val startTime = System.nanoTime()

            // Input: [1, 12] Float32 (48 bytes) - tái sử dụng buffer
            inputBuffer.rewind()
            for (f in features) {
                inputBuffer.putFloat(f)
            }
            inputBuffer.rewind()
            outputBuffer.rewind()

            currentInterpreter.run(inputBuffer, outputBuffer)
            val latencyMs = (System.nanoTime() - startTime) / 1_000_000L

            outputBuffer.rewind()
            outputBuffer.float // probNonAfib
            val probAfib = outputBuffer.float

            val isAfib = probAfib >= decisionThreshold
            val diagnosis = if (isAfib) {
                "Dấu hiệu nghi rung nhĩ"
            } else {
                "Nhịp xoang"
            }

            AfibResult(
                isAfib = isAfib,
                probability = probAfib,
                latencyMs = latencyMs,
                isValid = true,
                diagnosisText = diagnosis
            )
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi suy luận AFib: ${e.message}", e)
            AfibResult(isValid = false)
        }
    }

    @Synchronized
    fun close() {
        try {
            interpreter?.close()
            interpreter = null
        } catch (_: Exception) {}
    }
}
