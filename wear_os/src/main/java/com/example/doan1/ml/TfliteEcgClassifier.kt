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
    val adviceText: String = "Kết quả mang tính chất tham khảo sàng lọc, không thay thế chẩn đoán lâm sàng của bác sĩ.",
    /** false khi KHÔNG có suy luận thật (model chưa nạp / lỗi runtime). Không được tính là nhịp bình thường. */
    val isValid: Boolean = true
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
            val outShape = candidate.getOutputTensor(0).shape() // kỳ vọng [1, 5] (5 lớp AAMI)
            val validIn = inShape.size == 3 && inShape[0] == 1 && inShape[1] == 200 && inShape[2] == 1
            val validOut = outShape.size == 2 && outShape[0] == 1 && outShape[1] == 5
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
        if (modelId == "quick_heart_rate") {
            // Chế độ đo nhịp nhanh không dùng CNN: giữ nguyên interpreter và file model tùy biến
            synchronized(modelLock) {
                activeModelId = "quick_heart_rate"
                activeModelName = modelName.ifBlank { "Đo nhịp tim nhanh (PPG 5s)" }
            }
            return true
        }

        val cleanFileName = fileName.substringAfterLast("/")

        val assetPath = when {
            cleanFileName.isNotBlank() && assetExists(cleanFileName) -> cleanFileName
            cleanFileName.isNotBlank() && assetExists("models/$cleanFileName") -> "models/$cleanFileName"
            cleanFileName == "ecg_1d_cnn.tflite" || modelId == "ecg_1d_cnn" -> "ecg_1d_cnn.tflite"
            cleanFileName == "ecg_tiny_cnn.tflite" || modelId == "ecg_tiny_cnn" -> "ecg_tiny_cnn.tflite"
            else -> null
        }

        if (assetPath != null) {
            // P2-1: chỉ xóa model tùy biến SAU KHI model trong assets nạp thành công
            val loaded = loadFromAssetInternal(assetPath, modelId, modelName)
            if (loaded && customModelFile.exists()) {
                customModelFile.delete()
            }
            return loaded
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
        val loaded = loadFromAssetInternal(defaultModelAsset, "ecg_1d_cnn", "ECG 1D-CNN (Mặc định)")
        if (!loaded) {
            // Asset mặc định hỏng: giữ model đang chạy thay vì để đồng hồ không còn model nào
            return false
        }
        val customModelFile = File(context.filesDir, "models/active_model.tflite")
        if (customModelFile.exists()) {
            customModelFile.delete()
        }
        val prefs = context.getSharedPreferences("active_ai_model_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        return true
    }

    private val ecgClassLabels = arrayOf(
        "Nhịp bình thường (N - Tham khảo)",
        "Nghi ngờ nhịp sớm trên thất (SVEB)",
        "Nghi ngờ ngoại tâm thu thất (PVC)",
        "Nghi ngờ nhịp hợp nhất (Fusion)",
        "Nhịp chưa xác định (Unknown)"
    )

    private val aamiClasses = arrayOf("N", "S", "V", "F", "Q")

    private fun uninitializedResult() = EcgClassificationResult(
        classId = 0,
        aamiClass = "N",
        label = "Mô hình AI chưa sẵn sàng",
        confidence = 0f,
        latencyMs = 0L,
        isNormal = false,
        probabilities = floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f, 0.0f),
        isValid = false
    )

    /** true khi đã có Interpreter 1D-CNN hợp lệ để phân loại nhịp. */
    fun isModelReady(): Boolean = synchronized(modelLock) { interpreter != null }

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

    /**
     * Phân loại độc lập từng nhịp (Single-Beat Stateless Inference) dùng cho cả suy luận cuốn chiếu
     * trong phiên 30s lẫn tổng hợp kết quả cuối phiên.
     */
    fun classifySingleBeat(signalPoints: FloatArray): EcgClassificationResult {
        synchronized(modelLock) {
            val tflite = interpreter ?: return uninitializedResult()
            val latencyMs = try {
                executeInferenceLocked(tflite, signalPoints).second
            } catch (e: Exception) {
                // Lỗi runtime TFLite: trả kết quả KHÔNG hợp lệ thay vì mặc định "bình thường"
                e.printStackTrace()
                return uninitializedResult()
            }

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
                // P2-2: độ tin cậy phải là xác suất của chính lớp được báo (kể cả khi bị ép về N)
                confidence = (probabilities[effectiveIdx] * 100f).coerceIn(0f, 99.9f),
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
