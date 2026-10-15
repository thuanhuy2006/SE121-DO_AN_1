package com.example.doan1.ml

import android.content.Context
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class EcgClassificationResult(
    val classId: Int = 0,
    val aamiClass: String = "N",
    val label: String = "Nhịp xoang (Sinus Rhythm)",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = true,
    val probabilities: FloatArray = floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f),
    val simpleDescription: String = "Không phát hiện dấu hiệu rung nhĩ. Nhịp tim đều đặn.",
    val adviceText: String = "Biểu hiện nhịp tim bình thường trong suốt phiên đo."
)

class TfliteEcgClassifier(private val context: Context, private val defaultModelAsset: String = "ecg_1d_cnn.tflite") {

    private val modelLock = Any()
    private var interpreter: Interpreter? = null

    var activeModelId: String = "ecg_1d_cnn"
        private set

    var activeModelName: String = "ECG 1D-CNN (Chẩn đoán loạn nhịp)"
        private set

    init {
        // Kiểm tra xem có model tùy chỉnh được cài từ điện thoại không
        val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
        val savedModelId = prefs.getString("active_model_id", null)
        val savedModelName = prefs.getString("active_model_name", null)
        val customModelFile = File(context.filesDir, "models/active_model.tflite")

        if (savedModelId != null && customModelFile.exists() && customModelFile.length() > 0) {
            val success = loadFromFileInternal(customModelFile, savedModelId, savedModelName ?: savedModelId)
            if (!success) {
                loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Chẩn đoán loạn nhịp)")
            }
        } else {
            loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Chẩn đoán loạn nhịp)")
        }
    }

    private fun loadFromAssetInternal(assetName: String, modelId: String, modelName: String): Boolean {
        synchronized(modelLock) {
            return try {
                val assetFileDescriptor = context.assets.openFd(assetName)
                val inputStream = FileInputStream(assetFileDescriptor.fileDescriptor)
                val fileChannel = inputStream.channel
                val startOffset = assetFileDescriptor.startOffset
                val declaredLength = assetFileDescriptor.declaredLength
                val modelByteBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)

                val options = Interpreter.Options().apply {
                    setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
                }
                interpreter?.close()
                interpreter = Interpreter(modelByteBuffer, options)
                activeModelId = modelId
                activeModelName = modelName
                resetConsensus()
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }

    private fun loadFromFileInternal(file: File, modelId: String, modelName: String): Boolean {
        synchronized(modelLock) {
            return try {
                val inputStream = FileInputStream(file)
                val fileChannel = inputStream.channel
                val modelByteBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())

                val options = Interpreter.Options().apply {
                    setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
                }
                interpreter?.close()
                interpreter = Interpreter(modelByteBuffer, options)
                activeModelId = modelId
                activeModelName = modelName
                resetConsensus()
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }

    /**
     * Chuyển đổi mô hình động từ file mới nhận qua Bluetooth / Wearable Data Layer
     */
    fun switchModelFromFile(file: File, modelId: String, modelName: String): Boolean {
        return loadFromFileInternal(file, modelId, modelName)
    }

    /**
     * Gỡ bỏ model tùy biến và khôi phục về model gốc mặc định
     */
    fun resetToDefaultAssetModel(): Boolean {
        val customModelFile = File(context.filesDir, "models/active_model.tflite")
        if (customModelFile.exists()) {
            customModelFile.delete()
        }
        val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        return loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Chẩn đoán loạn nhịp)")
    }

    private val ecgClassLabels = arrayOf(
        "Bình thường (Normal)",
        "Ngoại tâm thu trên thất (SVEB)",
        "Ngoại tâm thu thất (PVC)",
        "Nhịp kết hợp (Fusion)",
        "Không phân loại (Unknown)"
    )

    private val hrClassLabels = arrayOf(
        "Nhịp xoang chuẩn (Normal)",
        "Nhịp tim chậm (Bradycardia)",
        "Nhịp tim nhanh (Tachycardia)",
        "Xung nhịp không đều",
        "Nhiễu cử động / Mất ổn định"
    )

    private val aamiClasses = arrayOf("N", "S", "V", "F", "Q")

    // Bộ đệm lịch sử các nhịp gần nhất để lọc đồng thuận (Temporal Consensus Filter)
    private val beatHistory = ArrayDeque<Int>(8)
    private val confidenceHistory = ArrayDeque<Float>(8)
    private var consecutiveAbnormalCount = 0

    fun resetConsensus() {
        synchronized(modelLock) {
            beatHistory.clear()
            confidenceHistory.clear()
            consecutiveAbnormalCount = 0
        }
    }

    fun classify(signalPoints: FloatArray): EcgClassificationResult {
        synchronized(modelLock) {
            val tflite = interpreter ?: return EcgClassificationResult(
                classId = 0,
                aamiClass = "N",
                label = "Mô hình đang khởi tạo...",
                confidence = 0f,
                latencyMs = 0L,
                isNormal = true,
                probabilities = floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f)
            )

            // Chuẩn bị tensor đầu vào shape [1, 200, 1] dạng FLOAT32
            val inputBuffer = ByteBuffer.allocateDirect(1 * 200 * 1 * 4).apply {
                order(ByteOrder.nativeOrder())
                rewind()
                for (i in 0 until 200) {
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

            val normalProb = probabilities[0]
            var rawIdx = 0
            var rawProb = probabilities[0]
            for (i in 1 until 5) {
                if (probabilities[i] > rawProb) {
                    rawProb = probabilities[i]
                    rawIdx = i
                }
            }

            // 1. Áp dụng ngưỡng tin cậy phân loại (Confidence Margin)
            val effectiveIdx = when {
                rawIdx == 4 && (rawProb < 0.85f || normalProb >= 0.10f) -> 0
                rawIdx != 0 && (rawProb < 0.70f || normalProb >= 0.25f) -> 0
                else -> rawIdx
            }

            // 2. Thêm vào bộ đệm trượt 8 nhịp gần nhất
            if (beatHistory.size >= 8) beatHistory.removeFirst()
            beatHistory.addLast(effectiveIdx)
            if (confidenceHistory.size >= 8) confidenceHistory.removeFirst()
            confidenceHistory.addLast(rawProb)

            if (effectiveIdx != 0) {
                consecutiveAbnormalCount++
            } else {
                consecutiveAbnormalCount = 0
            }

            // 3. Đánh giá đồng thuận (Consensus Decision)
            val abnormalBeats = beatHistory.filter { it != 0 }
            val abnormalCount = abnormalBeats.size
            val hasConsensus = consecutiveAbnormalCount >= 2 || (beatHistory.size >= 5 && abnormalCount >= 3)

            val currentClassLabels = if (activeModelId == "heart_rate_cnn") hrClassLabels else ecgClassLabels

            val finalClassId: Int
            val finalLabel: String
            val isNormalBeat: Boolean

            if (hasConsensus && abnormalBeats.isNotEmpty()) {
                val dominantAbnormal = abnormalBeats.groupBy { it }.maxByOrNull { it.value.size }?.key ?: 2
                finalClassId = dominantAbnormal
                finalLabel = currentClassLabels.getOrElse(dominantAbnormal) { "Bất thường" }
                isNormalBeat = false
            } else {
                finalClassId = 0
                isNormalBeat = true
                finalLabel = if (rawIdx == 2 && rawProb >= 0.70f) {
                    if (activeModelId == "heart_rate_cnn") "Nhịp xoang (Có dao động nhịp phụ)"
                    else "Nhịp xoang (Có 1 ngoại tâm thu đơn lẻ)"
                } else {
                    currentClassLabels[0]
                }
            }

            val avgConfidence = if (confidenceHistory.isNotEmpty()) {
                confidenceHistory.average().toFloat() * 100f
            } else {
                rawProb * 100f
            }

            return EcgClassificationResult(
                classId = finalClassId,
                aamiClass = aamiClasses.getOrElse(finalClassId) { "N" },
                label = finalLabel,
                confidence = avgConfidence.coerceIn(50f, 99.9f),
                latencyMs = latencyMs,
                isNormal = isNormalBeat,
                probabilities = probabilities.clone()
            )
        }
    }

    fun close() {
        synchronized(modelLock) {
            interpreter?.close()
            interpreter = null
        }
    }
}
