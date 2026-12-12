package com.example.mobile_app.data

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Trình quản lý lưu trữ cục bộ (Local Persistence) cho lịch sử phiên đo ECG và nhật ký loạn nhịp.
 * Dữ liệu được lưu trong phân vùng nhớ riêng biệt và bảo mật của ứng dụng (Internal Storage),
 * đảm bảo dữ liệu không bị mất sau khi đóng app hoặc khởi động lại thiết bị.
 */
class EcgStorageManager(private val filesDir: File) {

    constructor(context: Context) : this(context.filesDir)

    companion object {
        private const val TAG = "EcgStorageManager"
        private const val SESSIONS_FILE = "ecg_sessions.json"
        private const val EVENTS_FILE = "arrhythmia_events.json"
        private val storageLock = Any()
        val sessionsChangedEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        /**
         * Phiên do chế độ mô phỏng của các bản app cũ tạo ra (chế độ này đã bị gỡ bỏ).
         * Không lưu và không hiển thị, để dữ liệu giả không lẫn vào lịch sử đo thật.
         */
        fun isLegacySimulatedSession(json: JSONObject): Boolean = json.optBoolean("isSimulated", false)

        private const val WAVEFORM_UNIT_MV = "mV"

        /** Phiên lưu từ bản cũ không có trường afibValid: xác suất > 0 nghĩa là model AFib đã thật sự chạy. */
        private fun readAfibValid(json: JSONObject): Boolean =
            json.optBoolean("afibValid", json.optDouble("afibProbability", 0.0) > 0.0)

        /** Gói "noise" của đồng hồ (mức nhiễu từng giây); null nếu không có */
        private fun readNoise(json: JSONObject): SessionNoiseReport? {
            val noise = json.optJSONObject("noise") ?: return null
            fun floats(name: String): List<Float> {
                val array = noise.optJSONArray(name) ?: return emptyList()
                return List(array.length()) { array.optDouble(it, 0.0).toFloat() }
            }
            return SessionNoiseReport(
                tremorLimit = noise.optDouble("tremorLimit", 0.0).toFloat(),
                driftLimit = noise.optDouble("driftLimit", 0.0).toFloat(),
                settlingSeconds = noise.optInt("settlingSeconds", 0),
                tremorPerSecond = floats("tremorPerSecond"),
                driftPerSecond = floats("driftPerSecond")
            )
        }

        private fun noiseToJson(noise: SessionNoiseReport): JSONObject = JSONObject().apply {
            put("tremorLimit", noise.tremorLimit.toDouble())
            put("driftLimit", noise.driftLimit.toDouble())
            put("settlingSeconds", noise.settlingSeconds)
            put("tremorPerSecond", JSONArray().apply { noise.tremorPerSecond.forEach { put(it.toDouble()) } })
            put("driftPerSecond", JSONArray().apply { noise.driftPerSecond.forEach { put(it.toDouble()) } })
        }

        fun parseWatchSessionPacket(
            json: JSONObject,
            fallbackModelId: String = "ecg_1d_cnn"
        ): EcgSessionRecord {
            val timestamp = json.optLong("timestamp", System.currentTimeMillis())
            val timeFormat = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            val dateFormat = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
            val timeFormatted = json.optString("timeFormatted", timeFormat.format(java.util.Date(timestamp)))
            val dateFormatted = json.optString("dateFormatted", dateFormat.format(java.util.Date(timestamp)))
            val duration = json.optInt("durationSeconds", 30)
            val totalBeats = json.optInt("totalBeats", 0)
            val avgBpm = json.optInt("avgBpm", 0)
            val diagnosisLabel = json.optString("diagnosisLabel", "Không xác định")
            val aamiClass = json.optString("aamiClass", "I")
            val confidence = json.optDouble("confidence", 0.0).toFloat()
            val isNormal = json.optBoolean("isNormal", false)
            val activeModelId = json.optString(
                "activeModelId",
                if (duration == 5) "quick_heart_rate" else fallbackModelId
            )
            val sessionId = json.optString(
                "id",
                if (json.has("timestamp")) "session_${json.optLong("timestamp")}" else java.util.UUID.randomUUID().toString()
            )

            val probsJson = json.optJSONArray("probabilities")
            val probabilities = mutableListOf<Float>()
            if (probsJson != null && probsJson.length() >= 5) {
                for (i in 0 until probsJson.length()) {
                    probabilities.add(probsJson.optDouble(i, 0.0).toFloat())
                }
            }

            val distObj = json.optJSONObject("classDistribution")
            val distribution = mutableMapOf<String, Int>()
            if (distObj != null) {
                val keys = distObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    distribution[k] = distObj.optInt(k, 0)
                }
            }

            val snippetJson = json.optJSONArray("sampleSnippet")
            val snippet = mutableListOf<Float>()
            // Đo nhanh PPG không có dạng sóng; bản watch cũ gửi kèm một đường vẽ sẵn nên phải bỏ qua
            if (snippetJson != null && activeModelId != "quick_heart_rate") {
                for (i in 0 until snippetJson.length()) {
                    snippet.add(snippetJson.optDouble(i, 0.5).toFloat())
                }
            }

            val fullWaveJson = json.optJSONArray("fullWaveform")
            val fullWaveform = mutableListOf<Float>()
            if (fullWaveJson != null) {
                for (i in 0 until fullWaveJson.length()) {
                    fullWaveform.add(fullWaveJson.optDouble(i, 0.5).toFloat())
                }
            }

            val abnormalArr = json.optJSONArray("abnormalBeats")
            val abnormalBeatsList = mutableListOf<AbnormalBeatMarker>()
            if (abnormalArr != null) {
                for (i in 0 until abnormalArr.length()) {
                    val item = abnormalArr.optJSONObject(i) ?: continue
                    val snippetArr = item.optJSONArray("beatSnippet")
                    val beatSnip = mutableListOf<Float>()
                    if (snippetArr != null) {
                        for (j in 0 until snippetArr.length()) {
                            beatSnip.add(snippetArr.optDouble(j, 0.5).toFloat())
                        }
                    }
                    abnormalBeatsList.add(
                        AbnormalBeatMarker(
                            peakSampleIndex = item.optInt("peakIndex", 0),
                            timestampMs = timestamp,
                            classId = item.optInt("classId", 2),
                            aamiClass = item.optString("aamiClass", "V"),
                            confidence = item.optDouble("confidence", 0.0).toFloat(),
                            label = item.optString("label", "Gợi ý nhịp tim sớm"),
                            beatSnippet = beatSnip
                        )
                    )
                }
            }

            val symptomsList = mutableListOf<String>()
            val sympJson = json.optJSONArray("symptoms")
            if (sympJson != null) {
                for (i in 0 until sympJson.length()) {
                    val s = sympJson.optString(i)
                    if (s.isNotBlank()) symptomsList.add(s)
                }
            }

            return EcgSessionRecord(
                id = sessionId,
                timestamp = timestamp,
                timeFormatted = timeFormatted,
                dateFormatted = dateFormatted,
                durationSeconds = duration,
                totalBeats = totalBeats,
                avgBpm = avgBpm,
                diagnosisLabel = diagnosisLabel,
                aamiClass = aamiClass,
                confidence = confidence,
                isNormal = isNormal,
                probabilities = probabilities,
                classDistribution = distribution,
                sampleWaveformSnippet = snippet,
                fullWaveform = fullWaveform,
                abnormalBeats = abnormalBeatsList,
                rmssdMs = json.optInt("rmssdMs", 0),
                sdnnMs = json.optInt("sdnnMs", 0),
                stressLevel = json.optString("stressLevel", "Chưa đủ dữ liệu"),
                stressScore = json.optInt("stressScore", 0),
                sqiScore = json.optInt("sqiScore", 0),
                isAfib = json.optBoolean("isAfib", false),
                afibProbability = json.optDouble("afibProbability", 0.0).toFloat(),
                symptoms = symptomsList,
                activeModelId = activeModelId,
                waveformSampleRateHz = json.optInt("waveformSampleRateHz", 180),
                isWaveformInMillivolts = json.optString("waveformUnit") == WAVEFORM_UNIT_MV,
                afibValid = readAfibValid(json),
                isPoorSignal = json.optBoolean("poorSignal", false),
                isLowConfidence = json.optBoolean("lowConfidence", false),
                resultSummary = json.optString("summary", ""),
                resultAdvice = json.optString("advice", ""),
                noise = readNoise(json)
            )
        }
    }

    private val sessionsFile: File get() = File(filesDir, SESSIONS_FILE)
    private val waveformsDir: File
        get() = File(filesDir, "waveforms").apply {
            if (!exists()) mkdirs()
        }

    private fun safeWaveformFileName(sessionId: String): String =
        sessionId.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".bin"

    private fun waveformFileFor(sessionId: String): File =
        File(waveformsDir, safeWaveformFileName(sessionId))

    // ==========================================
    // 1. Quản lý Lịch sử Phiên đo ECG 30 Giây
    // ==========================================

    /** Đọc danh sách phiên đo. Phải gọi bên trong synchronized(storageLock). */
    private fun readSessionsLocked(): List<EcgSessionRecord> {
        val file = sessionsFile
        if (!file.exists()) return emptyList()

        return try {
            val jsonStr = file.readText(StandardCharsets.UTF_8)
            val jsonArray = JSONArray(jsonStr)
            val result = mutableListOf<EcgSessionRecord>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                if (isLegacySimulatedSession(obj)) continue
                result.add(parseSessionRecord(obj))
            }
            Log.d(TAG, "Đã nạp thành công ${result.size} phiên đo từ bộ nhớ nội bộ.")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi đọc danh sách phiên đo: ${e.message}", e)
            // Giữ lại bản gốc bị hỏng thay vì để lần ghi kế tiếp ghi đè mất toàn bộ lịch sử
            try {
                val backup = File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}")
                if (file.renameTo(backup)) {
                    Log.w(TAG, "Đã sao lưu file lịch sử bị hỏng sang ${backup.name}")
                }
            } catch (_: Exception) {}
            emptyList()
        }
    }

    fun loadSessions(): List<EcgSessionRecord> = synchronized(storageLock) {
        readSessionsLocked()
    }

    enum class UpsertStatus { INSERTED, DUPLICATE, FAILED }

    data class UpsertResult(val status: UpsertStatus, val sessions: List<EcgSessionRecord>)

    /**
     * Thêm một phiên đo theo kiểu đọc-sửa-ghi NGUYÊN TỬ (toàn bộ trong storageLock).
     * Đây là đường ghi duy nhất cho phiên mới, dùng chung cho EcgWearableListenerService và WearableDataReceiver.
     * Chỉ được gửi ACK về Watch khi status != FAILED.
     */
    fun upsertSession(record: EcgSessionRecord): UpsertResult = synchronized(storageLock) {
        val existing = readSessionsLocked()
        val isDuplicate = existing.any {
            it.id == record.id || kotlin.math.abs(it.timestamp - record.timestamp) < 2000L
        }
        if (isDuplicate) {
            return UpsertResult(UpsertStatus.DUPLICATE, existing)
        }
        val updated = (listOf(record) + existing)
            .sortedByDescending { it.timestamp }
            .take(100)
        return if (writeSessionsLocked(updated)) {
            UpsertResult(UpsertStatus.INSERTED, updated)
        } else {
            UpsertResult(UpsertStatus.FAILED, existing)
        }
    }

    /**
     * Cập nhật triệu chứng trên dữ liệu đọc mới nhất từ đĩa (không dùng bản sao trong RAM).
     * Trả về danh sách sau cập nhật, hoặc null nếu không tìm thấy phiên / ghi thất bại.
     */
    fun updateSymptoms(sessionId: String, symptoms: List<String>): List<EcgSessionRecord>? = synchronized(storageLock) {
        val existing = readSessionsLocked()
        if (existing.none { it.id == sessionId }) return null
        val updated = existing.map { if (it.id == sessionId) it.copy(symptoms = symptoms) else it }
        return if (writeSessionsLocked(updated)) updated else null
    }

    /** Ghi đè toàn bộ danh sách. Trả về false nếu ghi thất bại (không được ACK khi false). */
    fun saveSessions(sessions: List<EcgSessionRecord>): Boolean = synchronized(storageLock) {
        writeSessionsLocked(sessions)
    }

    private fun writeSessionsLocked(sessions: List<EcgSessionRecord>): Boolean {
        return try {
            val capped = if (sessions.size > 100) sessions.take(100) else sessions
            val keepFileNames = HashSet<String>(capped.size)
            val jsonArray = JSONArray()
            capped.forEach { record ->
                val waveFileName = safeWaveformFileName(record.id)
                val waveFile = File(waveformsDir, waveFileName)
                if (record.fullWaveform.isNotEmpty()) {
                    keepFileNames.add(waveFileName)
                    // P2-6: waveform của một phiên không đổi sau khi lưu, chỉ ghi khi chưa có hoặc khác kích thước
                    // (trước đây mỗi lần sửa triệu chứng là ghi lại cả 100 file)
                    if (!waveFile.exists() || waveFile.length() != record.fullWaveform.size * 4L) {
                        writeWaveformBinary(waveFile, record.fullWaveform)
                    }
                } else if (waveFile.exists()) {
                    keepFileNames.add(waveFileName)
                }
                jsonArray.put(sessionRecordToJson(record))
            }
            waveformsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".bin") && !keepFileNames.contains(file.name)) {
                    try { file.delete() } catch (_: Exception) {}
                }
            }
            atomicWrite(sessionsFile, jsonArray.toString())
            sessionsChangedEvent.tryEmit(Unit)
            Log.d(TAG, "Đã lưu vĩnh viễn ${capped.size} phiên đo vào bộ nhớ nội bộ.")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi ghi danh sách phiên đo: ${e.message}", e)
            false
        }
    }

    fun clearSessions() = synchronized(storageLock) {
        try {
            if (sessionsFile.exists()) {
                sessionsFile.delete()
            }
            val legacyEventsFile = File(filesDir, EVENTS_FILE)
            if (legacyEventsFile.exists()) {
                legacyEventsFile.delete()
            }
            waveformsDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    try { file.delete() } catch (_: Exception) {}
                }
            }
            sessionsChangedEvent.tryEmit(Unit)
            Log.d(TAG, "Đã dọn dẹp sạch tệp lưu trữ phiên đo.")
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi xóa tệp phiên đo: ${e.message}", e)
        }
    }

    // ==========================================
    // Helper: Ghi tệp an toàn (Atomic File Write)
    // ==========================================

    private fun atomicMoveOrCopy(tempFile: File, targetFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
                return
            } catch (_: Exception) {
                // Fallback nếu filesystem không hỗ trợ ATOMIC_MOVE
            }
        }
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
    }

    private fun atomicWrite(targetFile: File, content: String) =
        atomicWriteBytes(targetFile, content.toByteArray(StandardCharsets.UTF_8))

    private fun writeWaveformBinary(targetFile: File, waveform: List<Float>) {
        val buffer = ByteBuffer.allocate(waveform.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in waveform) {
            buffer.putFloat(v)
        }
        atomicWriteBytes(targetFile, buffer.array())
    }

    /** Ghi ra file tạm, ép xuống đĩa rồi mới đổi tên. fd.sync() phải chạy khi stream còn mở. */
    private fun atomicWriteBytes(targetFile: File, bytes: ByteArray) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            atomicMoveOrCopy(tempFile, targetFile)
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun readWaveformBinary(file: File): List<Float> {
        if (!file.exists()) return emptyList()
        val bytes = file.readBytes()
        if (bytes.size < 4 || bytes.size % 4 != 0) return emptyList()
        val count = bytes.size / 4
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val result = ArrayList<Float>(count)
        for (i in 0 until count) {
            result.add(buffer.getFloat())
        }
        return result
    }

    // ==========================================
    // Chuyển đổi EcgSessionRecord <-> JSON
    // ==========================================

    internal fun sessionRecordToJson(record: EcgSessionRecord): JSONObject {
        val obj = JSONObject()
        obj.put("id", record.id)
        obj.put("timestamp", record.timestamp)
        obj.put("timeFormatted", record.timeFormatted)
        obj.put("dateFormatted", record.dateFormatted)
        obj.put("durationSeconds", record.durationSeconds)
        obj.put("totalBeats", record.totalBeats)
        obj.put("avgBpm", record.avgBpm)
        obj.put("diagnosisLabel", record.diagnosisLabel)
        obj.put("aamiClass", record.aamiClass)
        obj.put("confidence", record.confidence.toDouble())
        obj.put("isNormal", record.isNormal)
        obj.put("poorSignal", record.isPoorSignal)
        obj.put("lowConfidence", record.isLowConfidence)
        obj.put("summary", record.resultSummary)
        obj.put("advice", record.resultAdvice)
        record.noise?.let { obj.put("noise", noiseToJson(it)) }

        val probArray = JSONArray()
        record.probabilities.forEach { probArray.put(it.toDouble()) }
        obj.put("probabilities", probArray)

        val distObj = JSONObject()
        record.classDistribution.forEach { (k, v) -> distObj.put(k, v) }
        obj.put("classDistribution", distObj)

        val waveArray = JSONArray()
        record.sampleWaveformSnippet.forEach { waveArray.put(it.toDouble()) }
        obj.put("sampleWaveformSnippet", waveArray)

        obj.put("rmssdMs", record.rmssdMs)
        obj.put("sdnnMs", record.sdnnMs)
        obj.put("stressLevel", record.stressLevel)
        obj.put("stressScore", record.stressScore)
        obj.put("sqiScore", record.sqiScore)
        obj.put("isAfib", record.isAfib)
        obj.put("afibProbability", record.afibProbability.toDouble())
        obj.put("activeModelId", record.activeModelId)
        obj.put("waveformSampleRateHz", record.waveformSampleRateHz)
        if (record.isWaveformInMillivolts) obj.put("waveformUnit", WAVEFORM_UNIT_MV)
        obj.put("afibValid", record.afibValid)
        val sympArray = JSONArray()
        record.symptoms.forEach { sympArray.put(it) }
        obj.put("symptoms", sympArray)

        val abnormalArray = JSONArray()
        record.abnormalBeats.forEach { beat ->
            val bObj = JSONObject()
            bObj.put("peakIndex", beat.peakSampleIndex)
            bObj.put("timestampMs", beat.timestampMs)
            bObj.put("classId", beat.classId)
            bObj.put("aamiClass", beat.aamiClass)
            bObj.put("confidence", beat.confidence.toDouble())
            bObj.put("label", beat.label)
            val snip = JSONArray()
            beat.beatSnippet.forEach { snip.put(it.toDouble()) }
            bObj.put("beatSnippet", snip)
            abnormalArray.put(bObj)
        }
        obj.put("abnormalBeats", abnormalArray)

        return obj
    }

    internal fun parseSessionRecord(obj: JSONObject): EcgSessionRecord {
        val probabilities = mutableListOf<Float>()
        val probArray = obj.optJSONArray("probabilities")
        if (probArray != null) {
            for (i in 0 until probArray.length()) {
                probabilities.add(probArray.optDouble(i, 0.0).toFloat())
            }
        }

        val classDistribution = mutableMapOf<String, Int>()
        val distObj = obj.optJSONObject("classDistribution")
        if (distObj != null) {
            distObj.keys().forEach { key ->
                classDistribution[key] = distObj.optInt(key, 0)
            }
        }

        val durationSeconds = obj.optInt("durationSeconds", 30)
        val activeModelId = obj.optString(
            "activeModelId",
            if (durationSeconds == 5) "quick_heart_rate" else "ecg_1d_cnn"
        )

        val sampleWaveformSnippet = mutableListOf<Float>()
        val waveArray = obj.optJSONArray("sampleWaveformSnippet")
        // Phiên đo nhanh PPG cũ lưu một đường vẽ sẵn, không phải sóng đo thật
        if (waveArray != null && activeModelId != "quick_heart_rate") {
            for (i in 0 until waveArray.length()) {
                sampleWaveformSnippet.add(waveArray.optDouble(i, 0.5).toFloat())
            }
        }

        val sessionId = obj.optString("id", UUID.randomUUID().toString())
        return EcgSessionRecord(
            id = sessionId,
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            timeFormatted = obj.optString("timeFormatted", "--:--:--"),
            dateFormatted = obj.optString("dateFormatted", "--/--/----"),
            durationSeconds = durationSeconds,
            totalBeats = obj.optInt("totalBeats", 0),
            avgBpm = obj.optInt("avgBpm", 0),
            diagnosisLabel = obj.optString("diagnosisLabel", "Không xác định"),
            aamiClass = obj.optString("aamiClass", "I"),
            confidence = obj.optDouble("confidence", 0.0).toFloat(),
            isNormal = obj.optBoolean("isNormal", false),
            probabilities = probabilities,
            classDistribution = classDistribution,
            sampleWaveformSnippet = sampleWaveformSnippet,
            rmssdMs = obj.optInt("rmssdMs", 0),
            sdnnMs = obj.optInt("sdnnMs", 0),
            stressLevel = obj.optString("stressLevel", "Chưa đủ dữ liệu"),
            stressScore = obj.optInt("stressScore", 0),
            sqiScore = obj.optInt("sqiScore", 0),
            isAfib = obj.optBoolean("isAfib", false),
            afibProbability = obj.optDouble("afibProbability", 0.0).toFloat(),
            activeModelId = activeModelId,
            waveformSampleRateHz = obj.optInt("waveformSampleRateHz", 180),
            isWaveformInMillivolts = obj.optString("waveformUnit") == WAVEFORM_UNIT_MV,
            afibValid = readAfibValid(obj),
            isPoorSignal = obj.optBoolean("poorSignal", false),
            isLowConfidence = obj.optBoolean("lowConfidence", false),
            resultSummary = obj.optString("summary", ""),
            resultAdvice = obj.optString("advice", ""),
            noise = readNoise(obj),
            symptoms = run {
                val list = mutableListOf<String>()
                val arr = obj.optJSONArray("symptoms")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) list.add(s)
                    }
                }
                list
            },
            fullWaveform = run {
                val binFile = waveformFileFor(sessionId)
                val binWave = try {
                    readWaveformBinary(binFile)
                } catch (_: Exception) {
                    emptyList()
                }
                if (binWave.isNotEmpty()) {
                    binWave
                } else {
                    val list = mutableListOf<Float>()
                    val arr = obj.optJSONArray("fullWaveform")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            list.add(arr.optDouble(i, 0.0).toFloat())
                        }
                    }
                    list
                }
            },
            abnormalBeats = run {
                val list = mutableListOf<AbnormalBeatMarker>()
                val arr = obj.optJSONArray("abnormalBeats")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val bObj = arr.optJSONObject(i) ?: continue
                        val snippetList = mutableListOf<Float>()
                        val sArr = bObj.optJSONArray("beatSnippet")
                        if (sArr != null) {
                            for (j in 0 until sArr.length()) {
                                snippetList.add(sArr.optDouble(j, 0.0).toFloat())
                            }
                        }
                        list.add(
                            AbnormalBeatMarker(
                                peakSampleIndex = bObj.optInt("peakIndex", bObj.optInt("peakSampleIndex", 0)),
                                timestampMs = bObj.optLong("timestampMs", 0L),
                                classId = bObj.optInt("classId", 2),
                                aamiClass = bObj.optString("aamiClass", "V"),
                                confidence = bObj.optDouble("confidence", 0.0).toFloat(),
                                label = bObj.optString("label", "Nhịp bất thường"),
                                beatSnippet = snippetList
                            )
                        )
                    }
                }
                list
            }
        )
    }
}
