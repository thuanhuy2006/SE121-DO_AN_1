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
    val label: String = "Nhịp xoang (Tham khảo)",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = true,
    val probabilities: FloatArray = floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f),
    val simpleDescription: String = "Hình thái nhịp Q-R-S-T ổn định theo phân nhóm AAMI (Tham khảo kỹ thuật).",
    val adviceText: String = "Kết quả mang tính chất tham khảo sàng lọc, không thay thế chẩn đoán lâm sàng của bác sĩ."
)

class TfliteEcgClassifier(private val context: Context, private val defaultModelAsset: String = "ecg_1d_cnn.tflite") {

    private val modelLock = Any()
    private var interpreter: Interpreter? = null
    private val inputBuffer: ByteBuffer = ByteBuffer.allocateDirect(1 * 200 * 1 * 4).apply {
        order(ByteOrder.nativeOrder())
    }
    private var outputBuffer: ByteBuffer = ByteBuffer.allocateDirect(1 * 5 * 4).apply {
        order(ByteOrder.nativeOrder())
    }
    private var outputBufferClasses: Int = 5

    var activeModelId: String = "ecg_1d_cnn"
        private set

    var activeModelName: String = "ECG 1D-CNN (Mặc định)"
        private set

    init {
        val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
        val savedModelId = prefs.getString("active_model_id", null)
        val savedModelName = prefs.getString("active_model_name", null)
        val savedModelFile = prefs.getString("active_model_file", "") ?: ""

        val restored = if (!savedModelId.isNullOrBlank()) {
            switchModel(savedModelId, savedModelName ?: savedModelId, savedModelFile)
        } else {
            false
        }
        if (!restored) {
            loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Mặc định)")
        }
    }

    private fun validateInterpreterContract(candidate: Interpreter): Boolean {
        return try {
            if (candidate.inputTensorCount < 1 || candidate.outputTensorCount < 1) return false
            val inShape = candidate.getInputTensor(0).shape() // kỳ vọng [1, 200, 1]
            val outShape = candidate.getOutputTensor(0).shape() // kỳ vọng [1, 5] (AAMI), [1, 3] (Quick HR), hoặc [1, 2] (SQI)
            val validIn = inShape.size == 3 && inShape[0] == 1 && inShape[1] == 200 && inShape[2] == 1
            val validOut = outShape.size == 2 && outShape[0] == 1 && (outShape[1] == 5 || outShape[1] == 3 || outShape[1] == 2)
            validIn && validOut
        } catch (_: Exception) {
            false
        }
    }

    private fun applyMappedModelBuffer(
        modelByteBuffer: ByteBuffer,
        modelId: String,
        modelName: String,
        sourceLabel: String
    ): Boolean {
        synchronized(modelLock) {
            val options = Interpreter.Options().apply {
                setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
            }
            val newInterpreter = Interpreter(modelByteBuffer, options)
            if (!validateInterpreterContract(newInterpreter)) {
                newInterpreter.close()
                throw IllegalArgumentException("Model $sourceLabel không khớp chuẩn tensor [1,200,1] -> [1,5/3/2]")
            }
            val classes = try {
                newInterpreter.getOutputTensor(0).shape()[1].coerceAtLeast(2)
            } catch (_: Exception) {
                5
            }
            if (classes != outputBufferClasses) {
                outputBuffer = ByteBuffer.allocateDirect(1 * classes * 4).apply {
                    order(ByteOrder.nativeOrder())
                }
                outputBufferClasses = classes
            }
            interpreter?.close()
            interpreter = newInterpreter
            activeModelId = modelId
            activeModelName = modelName
            resetConsensus()
            return true
        }
    }

    private fun loadFromAssetInternal(assetName: String, modelId: String, modelName: String): Boolean {
        return try {
            context.assets.openFd(assetName).use { afd ->
                FileInputStream(afd.fileDescriptor).use { inputStream ->
                    val mapped = inputStream.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                    applyMappedModelBuffer(mapped, modelId, modelName, assetName)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun loadFromFileInternal(file: File, modelId: String, modelName: String): Boolean {
        return try {
            if (!file.exists() || file.length() <= 0L || file.length() > 2 * 1024 * 1024L) {
                return false
            }
            FileInputStream(file).use { inputStream ->
                val mapped = inputStream.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                applyMappedModelBuffer(mapped, modelId, modelName, file.name)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Kiểm tra tính hợp lệ của file .tflite trước khi ghi đè model đang chạy
     */
    fun validateModelFile(file: File): Boolean {
        return try {
            if (!file.exists() || file.length() <= 0L || file.length() > 2 * 1024 * 1024L) return false
            FileInputStream(file).use { inputStream ->
                val modelByteBuffer = inputStream.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                val tempInterpreter = Interpreter(modelByteBuffer, Interpreter.Options().apply { setNumThreads(1) })
                val valid = validateInterpreterContract(tempInterpreter)
                tempInterpreter.close()
                valid
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Chuyển đổi mô hình động từ file mới nhận qua Bluetooth / Wearable Data Layer
     */
    fun switchModelFromFile(file: File, modelId: String, modelName: String): Boolean {
        return loadFromFileInternal(file, modelId, modelName)
    }

    /**
     * Chuyển đổi mô hình tức thì nếu model đã có sẵn trong assets hoặc bộ nhớ nội bộ.
     */
    fun switchModel(modelId: String, modelName: String, fileName: String): Boolean {
        val customModelFile = File(context.filesDir, "models/active_model.tflite")
        val cleanFileName = fileName.substringAfterLast("/")

        val assetPath = when {
            cleanFileName.isNotBlank() && assetExists(cleanFileName) -> cleanFileName
            cleanFileName.isNotBlank() && assetExists("models/$cleanFileName") -> "models/$cleanFileName"
            cleanFileName == "ecg_1d_cnn.tflite" || modelId == "ecg_1d_cnn" -> "ecg_1d_cnn.tflite"
            cleanFileName == "ecg_tiny_cnn.tflite" || modelId == "ecg_tiny_cnn" -> "ecg_tiny_cnn.tflite"
            cleanFileName == "quick_heart_rate.tflite" || modelId == "quick_heart_rate" -> "quick_heart_rate.tflite"
            else -> null
        }

        if (assetPath != null) {
            if (customModelFile.exists()) {
                customModelFile.delete()
            }
            return loadFromAssetInternal(assetPath, modelId, modelName)
        } else if (customModelFile.exists()) {
            return loadFromFileInternal(customModelFile, modelId, modelName)
        }
        return false
    }

    private fun assetExists(path: String): Boolean {
        return try {
            context.assets.open(path).close()
            true
        } catch (_: Exception) {
            false
        }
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
        return loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Mặc định)")
    }

    private val ecgClassLabels = arrayOf(
        "Nhịp bình thường (N - Tham khảo)",
        "Nghi ngờ nhịp sớm trên thất (SVEB)",
        "Nghi ngờ ngoại tâm thu thất (PVC)",
        "Nghi ngờ nhịp hợp nhất (Fusion)",
        "Nhịp chưa xác định (Unknown)"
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

    private fun uninitializedResult() = EcgClassificationResult(
        classId = 0,
        aamiClass = "N",
        label = "Mô hình đang khởi tạo...",
        confidence = 0f,
        latencyMs = 0L,
        isNormal = true,
        probabilities = floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f)
    )

    /** Chạy suy luận trực tiếp trên buffer tái sử dụng (phải gọi trong khối synchronized(modelLock)). */
    private fun executeInferenceLocked(tflite: Interpreter, signalPoints: FloatArray): Pair<Int, Long> {
        inputBuffer.rewind()
        for (i in 0 until 200) {
            inputBuffer.putFloat(if (i < signalPoints.size) signalPoints[i] else 0.0f)
        }
        inputBuffer.rewind()
        outputBuffer.rewind()

        val startTime = SystemClock.elapsedRealtimeNanos()
        tflite.run(inputBuffer, outputBuffer)
        val latencyMs = (SystemClock.elapsedRealtimeNanos() - startTime) / 1_000_000
        outputBuffer.rewind()
        return outputBufferClasses to latencyMs
    }

    private fun decodeAuxiliaryClassResultLocked(numClasses: Int, latencyMs: Long): EcgClassificationResult? {
        if (numClasses == 2) {
            val badProb = outputBuffer.float
            val goodProb = outputBuffer.float
            val isClean = goodProb >= 0.5f
            val confidence = (if (isClean) goodProb else badProb) * 100f
            return EcgClassificationResult(
                classId = if (isClean) 0 else 4,
                aamiClass = if (isClean) "N" else "Q",
                label = if (isClean) "Tín hiệu tốt (SQI ${"%.0f".format(goodProb * 100)}%)" else "Nhiễu rung / Tiếp xúc kém",
                confidence = confidence.coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = isClean,
                probabilities = floatArrayOf(goodProb, 0f, 0f, 0f, badProb)
            )
        }
        if (numClasses == 3) {
            val lowProb = outputBuffer.float
            val normalProb = outputBuffer.float
            val highProb = outputBuffer.float
            val maxProb = maxOf(lowProb, maxOf(normalProb, highProb))
            val classId = when (maxProb) {
                lowProb -> 0
                normalProb -> 1
                else -> 2
            }
            val label = when (classId) {
                0 -> "Nhịp tim thấp"
                1 -> "Nhịp tim vừa (Bình thường)"
                else -> "Nhịp tim cao (Vận động)"
            }
            return EcgClassificationResult(
                classId = classId,
                aamiClass = when (classId) { 0 -> "S"; 1 -> "N"; else -> "V" },
                label = label,
                confidence = (maxProb * 100f).coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = classId == 1,
                probabilities = floatArrayOf(normalProb, lowProb, highProb, 0f, 0f),
                simpleDescription = "Đo nhịp tim nhanh: $label.",
                adviceText = if (classId == 2) "Nghỉ ngơi thả lỏng, hít thở sâu." else "Nhịp tim ổn định."
            )
        }
        return null
    }

    private fun readFiveClassArgmaxLocked(): Triple<FloatArray, Int, Float> {
        val probabilities = FloatArray(5)
        for (i in 0 until 5) {
            probabilities[i] = outputBuffer.float
        }
        var rawIdx = 0
        var rawProb = probabilities[0]
        for (i in 1 until 5) {
            if (probabilities[i] > rawProb) {
                rawProb = probabilities[i]
                rawIdx = i
            }
        }
        return Triple(probabilities, rawIdx, rawProb)
    }

    fun classify(signalPoints: FloatArray): EcgClassificationResult {
        synchronized(modelLock) {
            val tflite = interpreter ?: return uninitializedResult()
            val (numClasses, latencyMs) = executeInferenceLocked(tflite, signalPoints)
            decodeAuxiliaryClassResultLocked(numClasses, latencyMs)?.let { return it }

            val (probabilities, rawIdx, rawProb) = readFiveClassArgmaxLocked()
            val normalProb = probabilities[0]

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

            if (effectiveIdx != 0) consecutiveAbnormalCount++ else consecutiveAbnormalCount = 0

            // 3. Đánh giá đồng thuận (Consensus Decision)
            val abnormalBeats = beatHistory.filter { it != 0 }
            val hasConsensus = consecutiveAbnormalCount >= 2 || (beatHistory.size >= 5 && abnormalBeats.size >= 3)

            val finalClassId: Int
            val finalLabel: String
            val isNormalBeat: Boolean

            if (hasConsensus && abnormalBeats.isNotEmpty()) {
                val dominantAbnormal = abnormalBeats.groupBy { it }.maxByOrNull { it.value.size }?.key ?: 2
                finalClassId = dominantAbnormal
                finalLabel = ecgClassLabels.getOrElse(dominantAbnormal) { "Bất thường" }
                isNormalBeat = false
            } else {
                finalClassId = 0
                isNormalBeat = true
                finalLabel = if (rawIdx == 2 && rawProb >= 0.70f) {
                    "Nhịp xoang (Có 1 ngoại tâm thu đơn lẻ)"
                } else {
                    ecgClassLabels[0]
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
                confidence = avgConfidence.coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = isNormalBeat,
                probabilities = probabilities
            )
        }
    }

    /**
     * Phân loại độc lập từng nhịp (Single-Beat Stateless Inference) dùng cho tổng hợp cuối phiên 30s,
     * đảm bảo không làm méo thống kê số lượng nhịp PVC/SVEB bởi bộ lọc trượt 8 nhịp.
     */
    fun classifySingleBeat(signalPoints: FloatArray): EcgClassificationResult {
        synchronized(modelLock) {
            val tflite = interpreter ?: return uninitializedResult()
            val (numClasses, latencyMs) = executeInferenceLocked(tflite, signalPoints)
            decodeAuxiliaryClassResultLocked(numClasses, latencyMs)?.let { return it }

            val (probabilities, rawIdx, rawProb) = readFiveClassArgmaxLocked()
            val normalProb = probabilities[0]

            val effectiveIdx = when {
                rawIdx == 4 && (rawProb < 0.80f || normalProb >= 0.15f) -> 0
                rawIdx != 0 && (rawProb < 0.60f || normalProb >= 0.30f) -> 0
                else -> rawIdx
            }

            return EcgClassificationResult(
                classId = effectiveIdx,
                aamiClass = aamiClasses.getOrElse(effectiveIdx) { "N" },
                label = ecgClassLabels.getOrElse(effectiveIdx) { ecgClassLabels[0] },
                confidence = (rawProb * 100f).coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = effectiveIdx == 0,
                probabilities = probabilities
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
