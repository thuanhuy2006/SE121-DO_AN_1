package com.example.doan1.ml

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.doan1.sensor.MeasurementSessionRules
import com.example.doan1.sync.WatchTransportBridge
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.TreeMap

/**
 * Coordinates OTA `.tflite` model switching, chunked transfer reassembly,
 * SHA-256 verification, <= 2 MB size budget enforcement, and default reset.
 */
class OtaModelManager(
    private val context: Context,
    private val classifier: TfliteEcgClassifier,
    private val transport: WatchTransportBridge,
    private val mayChangeModel: () -> Boolean,
    private val stopActiveMeasurementIfRunning: () -> Unit,
    private val onTransferStatusUi: (String) -> Unit,
    private val onModelActivated: (modelId: String, modelName: String, fileName: String, clearPrefs: Boolean) -> Unit
) {
    private val tag = "OtaModelManager"
    private val modelTransferLock = Any()
    private var tempModelId: String = ""
    private var tempModelName: String = ""
    private var tempTotalBytes: Long = 0L
    private var tempTotalChunks: Int = 0
    private var tempExpectedSha256: String = ""
    private val receivedChunks = TreeMap<Int, ByteArray>()

    companion object {
        private const val MAX_OTA_MODEL_BYTES = 2L * 1024L * 1024L
        private const val MAX_OTA_CHUNKS = 128
    }

    private fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun activateAndNotifyLocked(
        modelId: String,
        modelName: String,
        fileName: String,
        clearPrefs: Boolean,
        successMessage: String,
        fromNodeId: String?
    ) {
        onModelActivated(modelId, modelName, fileName, clearPrefs)
        transport.sendModelTransferStatus(
            status = "SUCCESS",
            progress = 100,
            modelId = modelId,
            modelName = modelName,
            message = successMessage,
            targetNodeId = fromNodeId
        )
    }

    /** Đang đo thì từ chối và báo lại điện thoại, thay vì lặng lẽ hủy phiên của người đo */
    private fun refuseWhileMeasuring(modelId: String, modelName: String, fromNodeId: String?): Boolean {
        if (mayChangeModel()) return false
        Log.i(tag, "Từ chối đổi sang $modelName: đang có phiên đo")
        transport.sendModelTransferStatus(
            status = "ERROR",
            progress = 0,
            modelId = modelId,
            modelName = modelName,
            message = MeasurementSessionRules.MODEL_BUSY_MESSAGE,
            targetNodeId = fromNodeId
        )
        return true
    }

    fun handleModelSwitch(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            val modelId = json.optString("modelId", "").take(64)
            val modelName = json.optString("modelName", "").take(80)
            val fileName = json.optString("fileName", "")

            Log.i(tag, "Yêu cầu chuyển đổi nhanh sang model: $modelName ($modelId, $fileName)")
            if (refuseWhileMeasuring(modelId, modelName, fromNodeId)) return

            val switched = classifier.switchModel(modelId, modelName, fileName)
            if (switched) {
                activateAndNotifyLocked(
                    modelId = modelId,
                    modelName = modelName,
                    fileName = fileName,
                    clearPrefs = false,
                    successMessage = "Đã kích hoạt thành công $modelName trên Galaxy Watch!",
                    fromNodeId = fromNodeId
                )
            } else {
                Log.w(tag, "Model $modelName chưa có trong assets, thông báo cần truyền file OTA")
                transport.sendModelTransferStatus(
                    status = "NEED_OTA",
                    progress = 0,
                    modelId = modelId,
                    modelName = modelName,
                    message = "Chưa có sẵn mô hình trên đồng hồ, cần truyền tải file",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    fun handleModelTransferStart(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            try {
                val requestedBytes = json.optLong("totalBytes", 0L)
                val requestedChunks = json.optInt("totalChunks", 1)
                if (requestedBytes <= 0L || requestedBytes > MAX_OTA_MODEL_BYTES || requestedChunks !in 1..MAX_OTA_CHUNKS) {
                    throw IllegalArgumentException("Kích thước model ($requestedBytes bytes) không hợp lệ hoặc vượt quá ngân sách 2 MB")
                }

                tempModelId = json.optString("modelId", "custom_model").take(64)
                tempModelName = json.optString("modelName", "Mô hình mới").take(80)
                tempTotalBytes = requestedBytes
                tempTotalChunks = requestedChunks
                tempExpectedSha256 = json.optString("sha256", "").lowercase()
                receivedChunks.clear()
                if (refuseWhileMeasuring(tempModelId, tempModelName, fromNodeId)) return

                stopActiveMeasurementIfRunning()

                val tempFile = File(context.cacheDir, "temp_model_download.tflite")
                if (tempFile.exists()) tempFile.delete()

                onTransferStatusUi("Chuẩn bị nạp $tempModelName (0%)")

                transport.sendModelTransferStatus(
                    status = "READY",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Watch sẵn sàng nhận dữ liệu model qua Data Layer",
                    targetNodeId = fromNodeId
                )
            } catch (e: Exception) {
                receivedChunks.clear()
                transport.sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Từ chối nhận model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    fun handleModelTransferChunk(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            try {
                val chunkIndex = json.optInt("chunkIndex", -1)
                val totalChunks = json.optInt("totalChunks", tempTotalChunks).coerceAtLeast(1)
                if (chunkIndex !in 0 until totalChunks || totalChunks > MAX_OTA_CHUNKS) {
                    throw IllegalArgumentException("Chỉ số khối không hợp lệ: $chunkIndex/$totalChunks")
                }

                val base64Data = json.optString("data", "")
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                receivedChunks[chunkIndex] = bytes

                val currentBytes = receivedChunks.values.sumOf { it.size.toLong() }
                if (currentBytes > MAX_OTA_MODEL_BYTES) {
                    receivedChunks.clear()
                    throw IllegalStateException("Tổng dữ liệu nhận vượt quá giới hạn 2 MB")
                }

                val progress = (receivedChunks.size * 100 / totalChunks).coerceIn(1, 99)
                onTransferStatusUi("Đang nạp $tempModelName ($progress%)")

                transport.sendModelTransferStatus(
                    status = "DOWNLOADING",
                    progress = progress,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Đã nhận ${receivedChunks.size}/$totalChunks khối",
                    targetNodeId = fromNodeId
                )
            } catch (e: Exception) {
                transport.sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi lưu khối model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    fun handleModelTransferComplete(json: JSONObject, fromNodeId: String?) {
        synchronized(modelTransferLock) {
            val tempFile = File(context.cacheDir, "temp_model_download.tflite")
            try {
                val modelId = json.optString("modelId", tempModelId).take(64)
                val modelName = json.optString("modelName", tempModelName).take(80)
                val expectedSha = json.optString("sha256", tempExpectedSha256).lowercase()
                if (refuseWhileMeasuring(modelId, modelName, fromNodeId)) {
                    receivedChunks.clear()
                    return
                }

                if (tempTotalChunks <= 0 || receivedChunks.size != tempTotalChunks) {
                    throw IllegalStateException("Thiếu khối dữ liệu (${receivedChunks.size}/$tempTotalChunks khối)")
                }
                for (idx in 0 until tempTotalChunks) {
                    if (!receivedChunks.containsKey(idx)) {
                        throw IllegalStateException("Mất khối dữ liệu thứ $idx")
                    }
                }

                val bos = ByteArrayOutputStream(tempTotalBytes.toInt().coerceAtLeast(1024))
                for (idx in 0 until tempTotalChunks) {
                    bos.write(receivedChunks[idx]!!)
                }
                val assembledBytes = bos.toByteArray()
                receivedChunks.clear()

                if (assembledBytes.isEmpty() || assembledBytes.size.toLong() > MAX_OTA_MODEL_BYTES) {
                    throw IllegalStateException("Dung lượng file model (${assembledBytes.size} bytes) không hợp lệ")
                }
                if (tempTotalBytes > 0L && assembledBytes.size.toLong() != tempTotalBytes) {
                    throw IllegalStateException("Kích thước nhận (${assembledBytes.size} B) lệch so với khai báo ($tempTotalBytes B)")
                }
                // P2-1: bắt buộc có SHA-256 (phone luôn gửi kèm), không có thì từ chối
                if (expectedSha.length != 64) {
                    throw SecurityException("Thiếu mã SHA-256 hợp lệ, từ chối cài model")
                }
                val actualSha = computeSha256Hex(assembledBytes)
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw SecurityException("Mã kiểm tra toàn vẹn SHA-256 không khớp!")
                }

                tempFile.writeBytes(assembledBytes)
                if (!classifier.validateModelFile(tempFile)) {
                    tempFile.delete()
                    throw IllegalArgumentException("File .tflite không hợp lệ hoặc không khớp chuẩn input [1,200,1] / output [1,5]")
                }

                val modelsDir = File(context.filesDir, "models")
                if (!modelsDir.exists()) modelsDir.mkdirs()
                val activeModelFile = File(modelsDir, "active_model.tflite")
                // P2-1: nạp thử từ file tạm cạnh file đang dùng; chỉ thay thế khi nạp thành công,
                // nên lỗi giữa chừng không làm mất model cũ
                val stagedModelFile = File(modelsDir, "active_model.tflite.new")
                tempFile.copyTo(stagedModelFile, overwrite = true)
                tempFile.delete()

                val fileName = json.optString("fileName", "$modelId.tflite")
                val switched = classifier.switchModelFromFile(stagedModelFile, modelId, modelName)
                if (switched) {
                    if (activeModelFile.exists()) activeModelFile.delete()
                    if (!stagedModelFile.renameTo(activeModelFile)) {
                        stagedModelFile.copyTo(activeModelFile, overwrite = true)
                        stagedModelFile.delete()
                    }
                    activateAndNotifyLocked(
                        modelId = modelId,
                        modelName = modelName,
                        fileName = fileName,
                        clearPrefs = false,
                        successMessage = "Đã xác thực toàn vẹn và kích hoạt $modelName trên Galaxy Watch!",
                        fromNodeId = fromNodeId
                    )
                } else {
                    stagedModelFile.delete()
                    throw IllegalStateException("Không thể khởi tạo TensorFlow Lite runtime cho model mới, giữ nguyên model đang chạy")
                }
            } catch (e: Exception) {
                receivedChunks.clear()
                try { if (tempFile.exists()) tempFile.delete() } catch (_: Exception) {}
                transport.sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = tempModelId,
                    modelName = tempModelName,
                    message = "Lỗi cài đặt model: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }

    fun handleModelResetDefault(fromNodeId: String?) {
        synchronized(modelTransferLock) {
            if (refuseWhileMeasuring("ecg_1d_cnn", "ECG 1D-CNN (Mặc định)", fromNodeId)) return
            try {
                if (!classifier.resetToDefaultAssetModel()) {
                    throw IllegalStateException("Không nạp được model mặc định trong assets, giữ nguyên model đang chạy")
                }
                activateAndNotifyLocked(
                    modelId = "ecg_1d_cnn",
                    modelName = "ECG 1D-CNN (Mặc định)",
                    fileName = "ecg_1d_cnn.tflite",
                    clearPrefs = true,
                    successMessage = "Đã gỡ model cũ và khôi phục ECG 1D-CNN mặc định hoàn toàn sạch sẽ",
                    fromNodeId = fromNodeId
                )
            } catch (e: Exception) {
                transport.sendModelTransferStatus(
                    status = "ERROR",
                    progress = 0,
                    modelId = "ecg_1d_cnn",
                    modelName = "Mô hình mặc định",
                    message = "Lỗi khôi phục: ${e.message}",
                    targetNodeId = fromNodeId
                )
            }
        }
    }
}
