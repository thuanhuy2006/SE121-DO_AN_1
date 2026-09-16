package com.example.doan1.ml

import android.content.Context
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class EcgClassificationResult(
    val classId: Int = 0,
    val label: String = "Bình thường (Normal)",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = true
)

class TfliteEcgClassifier(private val context: Context, modelFileName: String = "ecg_1d_cnn.tflite") {

    private var interpreter: Interpreter? = null

    init {
        try {
            val assetFileDescriptor = context.assets.openFd(modelFileName)
            val inputStream = FileInputStream(assetFileDescriptor.fileDescriptor)
            val fileChannel = inputStream.channel
            val startOffset = assetFileDescriptor.startOffset
            val declaredLength = assetFileDescriptor.declaredLength
            val modelByteBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)

            val options = Interpreter.Options().apply {
                setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
            }
            interpreter = Interpreter(modelByteBuffer, options)
        } catch (e: Exception) {
            e.printStackTrace()
            interpreter = null
        }
    }

    private val classLabels = arrayOf(
        "Bình thường (Normal)",
        "Ngoại tâm thu trên thất (SVEB)",
        "Ngoại tâm thu thất (PVC)",
        "Nhịp kết hợp (Fusion)",
        "Không phân loại (Unknown)"
    )

    fun classify(signalPoints: FloatArray): EcgClassificationResult {
        val tflite = interpreter ?: return EcgClassificationResult(
            classId = 0,
            label = "Mô hình đang khởi tạo...",
            confidence = 0f,
            latencyMs = 0L,
            isNormal = true
        )

        // Chuẩn bị tensor đầu vào shape [1, 187, 1] dạng FLOAT32
        val inputBuffer = ByteBuffer.allocateDirect(1 * 187 * 1 * 4).apply {
            order(ByteOrder.nativeOrder())
            rewind()
            for (i in 0 until 187) {
                val value = if (i < signalPoints.size) signalPoints[i] else 0.0f
                putFloat(value)
            }
        }

        // Chuẩn bị tensor đầu ra shape [1, 5] dạng FLOAT32
        val outputBuffer = ByteBuffer.allocateDirect(1 * 5 * 4).apply {
            order(ByteOrder.nativeOrder())
            rewind()
        }

        val startTime = SystemClock.elapsedRealtimeNanos()
        tflite.run(inputBuffer, outputBuffer)
        val endTime = SystemClock.elapsedRealtimeNanos()
        val latencyMs = (endTime - startTime) / 1_000_000

        outputBuffer.rewind()
        val probabilities = FloatArray(5)
        for (i in 0 until 5) {
            probabilities[i] = outputBuffer.float
        }

        var maxIdx = 0
        var maxProb = probabilities[0]
        for (i in 1 until 5) {
            if (probabilities[i] > maxProb) {
                maxProb = probabilities[i]
                maxIdx = i
            }
        }

        return EcgClassificationResult(
            classId = maxIdx,
            label = classLabels.getOrElse(maxIdx) { "Không xác định" },
            confidence = maxProb * 100f,
            latencyMs = latencyMs,
            isNormal = maxIdx == 0
        )
    }

    fun close() {
        interpreter?.close()
        interpreter = null
    }
}
