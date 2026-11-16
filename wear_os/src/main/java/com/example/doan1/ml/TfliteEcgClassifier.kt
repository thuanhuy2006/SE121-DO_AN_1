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

    var activeModelId: String = "ecg_1d_cnn"
        private set

    var activeModelName: String = "ECG 1D-CNN (Sàng lọc nhịp AAMI)"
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
                loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Sàng lọc nhịp AAMI)")
            }
        } else {
            loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Sàng lọc nhịp AAMI)")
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

    private fun loadFromAssetInternal(assetName: String, modelId: String, modelName: String): Boolean {
        synchronized(modelLock) {
            return try {
                context.assets.openFd(assetName).use { assetFileDescriptor ->
                    FileInputStream(assetFileDescriptor.fileDescriptor).use { inputStream ->
                        val fileChannel = inputStream.channel
                        val startOffset = assetFileDescriptor.startOffset
                        val declaredLength = assetFileDescriptor.declaredLength
                        val modelByteBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)

                        val options = Interpreter.Options().apply {
                            setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
                        }
                        val newInterpreter = Interpreter(modelByteBuffer, options)
                        if (!validateInterpreterContract(newInterpreter)) {
                            newInterpreter.close()
                            throw IllegalArgumentException("Model $assetName không khớp chuẩn tensor [1,200,1] -> [1,5]")
                        }
                        interpreter?.close()
                        interpreter = newInterpreter
                        activeModelId = modelId
                        activeModelName = modelName
                        resetConsensus()
                        true
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }

    private fun loadFromFileInternal(file: File, modelId: String, modelName: String): Boolean {
        synchronized(modelLock) {
            return try {
                if (!file.exists() || file.length() <= 0L || file.length() > 2 * 1024 * 1024L) {
                    return false
                }
                FileInputStream(file).use { inputStream ->
                    val fileChannel = inputStream.channel
                    val modelByteBuffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())

                    val options = Interpreter.Options().apply {
                        setNumThreads(2) // Tối ưu cho vi xử lý Exynos W1000
                    }
                    val newInterpreter = Interpreter(modelByteBuffer, options)
                    if (!validateInterpreterContract(newInterpreter)) {
                        newInterpreter.close()
                        throw IllegalArgumentException("File model ${file.name} không khớp chuẩn tensor [1,200,1] -> [1,5]")
                    }
                    interpreter?.close()
                    interpreter = newInterpreter
                    activeModelId = modelId
                    activeModelName = modelName
                    resetConsensus()
                    true
                }
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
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
     * Tránh việc truyền file OTA lặp lại không cần thiết qua Bluetooth.
     */
    fun switchModel(modelId: String, modelName: String, fileName: String): Boolean {
        val customModelFile = File(context.filesDir, "models/active_model.tflite")
        val cleanFileName = fileName.substringAfterLast("/")

        // Kiểm tra xem model có sẵn trong thư mục assets hay không
        val assetPath = when {
            try { context.assets.open(cleanFileName).close(); true } catch (_: Exception) { false } -> cleanFileName
            try { context.assets.open("models/$cleanFileName").close(); true } catch (_: Exception) { false } -> "models/$cleanFileName"
            cleanFileName == "ecg_1d_cnn.tflite" || modelId == "ecg_1d_cnn" -> "ecg_1d_cnn.tflite"
            cleanFileName == "ecg_tiny_cnn.tflite" || modelId == "ecg_tiny_cnn" -> "ecg_tiny_cnn.tflite"
            cleanFileName == "quick_heart_rate.tflite" || modelId == "quick_heart_rate" -> "quick_heart_rate.tflite"
            else -> null
        }

        if (assetPath != null) {
            // Khi nạp model có sẵn từ assets, xóa bỏ hoàn toàn file custom cũ để tránh lồng ghép
            if (customModelFile.exists()) {
                customModelFile.delete()
            }
            return loadFromAssetInternal(assetPath, modelId, modelName)
        } else if (customModelFile.exists()) {
            return loadFromFileInternal(customModelFile, modelId, modelName)
        }
        return false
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
        return loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Sàng lọc nhịp AAMI)")
    }

    private val ecgClassLabels = arrayOf(
        "Nhịp bình thường (N - Tham khảo)",
        "Nghi ngờ nhịp sớm trên thất (SVEB)",
        "Nghi ngờ ngoại tâm thu thất (PVC)",
        "Nghi ngờ nhịp hợp nhất (Fusion)",
        "Nhịp chưa xác định (Unknown)"
    )

    private val hrClassLabels = arrayOf(
        "Nhịp xoang ổn định (Tham khảo)",
        "Gợi ý nhịp chậm (Bradycardia)",
        "Gợi ý nhịp nhanh (Tachycardia)",
        "Biến thiên nhịp không đều",
        "Nhiễu cử động / Chưa rõ nhịp"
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

            val numClasses = try {
                tflite.getOutputTensor(0).shape()[1]
            } catch (_: Exception) {
                5
            }

            // Chuẩn bị tensor đầu ra shape [1, numClasses] dạng FLOAT32
            val outputBuffer = ByteBuffer.allocateDirect(1 * numClasses * 4).apply {
                order(ByteOrder.nativeOrder())
                rewind()
            }

            val startTime = SystemClock.elapsedRealtimeNanos()
            tflite.run(inputBuffer, outputBuffer)
            val endTime = SystemClock.elapsedRealtimeNanos()
            val latencyMs = (endTime - startTime) / 1_000_000

            outputBuffer.rewind()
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
                    probabilities = floatArrayOf(goodProb, 0f, 0f, 0f, badProb),
                    simpleDescription = if (isClean) "Sóng điện tim đạt chất lượng cao, hình thái ổn định." else "Phát hiện nhiễu cơ hoặc trượt ngón tay trên điện cực.",
                    adviceText = if (isClean) "Giữ nguyên tư thế để tiếp tục đo." else "Tựa cánh tay lên bàn và giữ yên ngón tay để giảm rung nhiễu."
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
                val isNormal = classId == 1
                return EcgClassificationResult(
                    classId = classId,
                    aamiClass = when (classId) { 0 -> "S"; 1 -> "N"; else -> "V" },
                    label = label,
                    confidence = (maxProb * 100f).coerceIn(0f, 99.9f),
                    latencyMs = latencyMs,
                    isNormal = isNormal,
                    probabilities = floatArrayOf(normalProb, lowProb, highProb, 0f, 0f),
                    simpleDescription = "Đo nhịp tim nhanh khi vận động: $label.",
                    adviceText = if (classId == 2) "Nghỉ ngơi thả lỏng, hít thở sâu." else "Nhịp tim ổn định."
                )
            }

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
                confidence = avgConfidence.coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = isNormalBeat,
                probabilities = probabilities.clone()
            )
        }
    }

    /**
     * Phân loại độc lập từng nhịp (Single-Beat Stateless Inference) dùng cho tổng hợp cuối phiên 30s,
     * đảm bảo không làm méo thống kê số lượng nhịp PVC/SVEB bởi bộ lọc trượt 8 nhịp.
     */
    fun classifySingleBeat(signalPoints: FloatArray): EcgClassificationResult {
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

            val inputBuffer = ByteBuffer.allocateDirect(1 * 200 * 1 * 4).apply {
                order(ByteOrder.nativeOrder())
                rewind()
                for (i in 0 until 200) {
                    val value = if (i < signalPoints.size) signalPoints[i] else 0.0f
                    putFloat(value)
                }
            }

            val numClasses = try {
                tflite.getOutputTensor(0).shape()[1]
            } catch (_: Exception) {
                5
            }

            val outputBuffer = ByteBuffer.allocateDirect(1 * numClasses * 4).apply {
                order(ByteOrder.nativeOrder())
                rewind()
            }

            val startTime = SystemClock.elapsedRealtimeNanos()
            tflite.run(inputBuffer, outputBuffer)
            val endTime = SystemClock.elapsedRealtimeNanos()
            val latencyMs = (endTime - startTime) / 1_000_000

            outputBuffer.rewind()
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
                    probabilities = floatArrayOf(goodProb, 0f, 0f, 0f, badProb),
                    simpleDescription = if (isClean) "Sóng điện tim đạt chất lượng cao." else "Tín hiệu bị nhiễu do cử động.",
                    adviceText = if (isClean) "Tín hiệu tốt." else "Vui lòng giữ yên ngón tay."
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
                val isNormal = classId == 1
                return EcgClassificationResult(
                    classId = classId,
                    aamiClass = when (classId) { 0 -> "S"; 1 -> "N"; else -> "V" },
                    label = label,
                    confidence = (maxProb * 100f).coerceIn(0f, 99.9f),
                    latencyMs = latencyMs,
                    isNormal = isNormal,
                    probabilities = floatArrayOf(normalProb, lowProb, highProb, 0f, 0f),
                    simpleDescription = "Đo nhịp tim nhanh khi vận động: $label.",
                    adviceText = if (classId == 2) "Nghỉ ngơi thả lỏng, hít thở sâu." else "Nhịp tim ổn định."
                )
            }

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

            val effectiveIdx = when {
                rawIdx == 4 && (rawProb < 0.80f || normalProb >= 0.15f) -> 0
                rawIdx != 0 && (rawProb < 0.60f || normalProb >= 0.30f) -> 0
                else -> rawIdx
            }

            val currentClassLabels = if (activeModelId == "heart_rate_cnn") hrClassLabels else ecgClassLabels
            return EcgClassificationResult(
                classId = effectiveIdx,
                aamiClass = aamiClasses.getOrElse(effectiveIdx) { "N" },
                label = currentClassLabels.getOrElse(effectiveIdx) { currentClassLabels[0] },
                confidence = (rawProb * 100f).coerceIn(0f, 99.9f),
                latencyMs = latencyMs,
                isNormal = effectiveIdx == 0,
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
