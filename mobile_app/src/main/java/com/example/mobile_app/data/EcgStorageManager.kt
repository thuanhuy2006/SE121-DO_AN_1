package com.example.mobile_app.data

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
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
class EcgStorageManager(private val context: Context) {

    companion object {
        private const val TAG = "EcgStorageManager"
        private const val SESSIONS_FILE = "ecg_sessions.json"
        private const val EVENTS_FILE = "arrhythmia_events.json"
        private val storageLock = Any()
        val sessionsChangedEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        fun parseWatchSessionPacket(
            json: JSONObject,
            fallbackModelId: String = "ecg_1d_cnn",
            fallbackSnippet: List<Float> = emptyList()
        ): EcgSessionRecord {
            val timestamp = json.optLong("timestamp", System.currentTimeMillis())
            val timeFormat = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            val dateFormat = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
            val timeFormatted = json.optString("timeFormatted", timeFormat.format(java.util.Date(timestamp)))
            val dateFormatted = json.optString("dateFormatted", dateFormat.format(java.util.Date(timestamp)))
            val duration = json.optInt("durationSeconds", 30)
            val totalBeats = json.optInt("totalBeats", 0)
            val avgBpm = json.optInt("avgBpm", 0)
            val diagnosisLabel = json.optString("diagnosisLabel", "Nhịp xoang ổn định")
            val aamiClass = json.optString("aamiClass", "N")
            val confidence = json.optDouble("confidence", 0.0).toFloat()
            val isNormal = json.optBoolean("isNormal", true)
            val isSimulated = json.optBoolean("isSimulated", false)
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
            } else {
                probabilities.addAll(listOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f))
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
            if (snippetJson != null) {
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
                diagnosisLabel = if (isSimulated) "[Mô phỏng] $diagnosisLabel" else diagnosisLabel,
                aamiClass = aamiClass,
                confidence = confidence,
                isNormal = isNormal,
                isSimulated = isSimulated,
                probabilities = probabilities,
                classDistribution = distribution,
                sampleWaveformSnippet = if (snippet.isNotEmpty()) snippet else fallbackSnippet,
                fullWaveform = fullWaveform,
                abnormalBeats = abnormalBeatsList,
                rmssdMs = json.optInt("rmssdMs", 0),
                sdnnMs = json.optInt("sdnnMs", 0),
                stressLevel = json.optString("stressLevel", "Chưa đủ dữ liệu"),
                stressScore = json.optInt("stressScore", 0),
                sqiScore = json.optInt("sqiScore", 95),
                isAfib = json.optBoolean("isAfib", false),
                afibProbability = json.optDouble("afibProbability", 0.0).toFloat(),
                symptoms = symptomsList,
                activeModelId = activeModelId,
                waveformSampleRateHz = json.optInt("waveformSampleRateHz", 180)
            )
        }
    }

    private val sessionsFile: File get() = File(context.filesDir, SESSIONS_FILE)
    private val eventsFile: File get() = File(context.filesDir, EVENTS_FILE)
    private val waveformsDir: File
        get() = File(context.filesDir, "waveforms").apply {
            if (!exists()) mkdirs()
        }

    private fun safeWaveformFileName(sessionId: String): String =
        sessionId.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".bin"

    private fun waveformFileFor(sessionId: String): File =
        File(waveformsDir, safeWaveformFileName(sessionId))

    // ==========================================
    // 1. Quản lý Lịch sử Phiên đo ECG 30 Giây
    // ==========================================

    fun loadSessions(): List<EcgSessionRecord> = synchronized(storageLock) {
        val file = sessionsFile
        if (!file.exists()) return emptyList()

        return try {
            val jsonStr = file.readText(StandardCharsets.UTF_8)
            val jsonArray = JSONArray(jsonStr)
            val result = mutableListOf<EcgSessionRecord>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                result.add(parseSessionRecord(obj))
            }
            Log.d(TAG, "Đã nạp thành công ${result.size} phiên đo từ bộ nhớ nội bộ.")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi đọc danh sách phiên đo: ${e.message}", e)
            emptyList()
        }
    }

    fun saveSessions(sessions: List<EcgSessionRecord>) = synchronized(storageLock) {
        try {
            val capped = if (sessions.size > 100) sessions.take(100) else sessions
            val keepFileNames = HashSet<String>(capped.size)
            val jsonArray = JSONArray()
            capped.forEach { record ->
                val waveFileName = safeWaveformFileName(record.id)
                val waveFile = File(waveformsDir, waveFileName)
                if (record.fullWaveform.isNotEmpty()) {
                    keepFileNames.add(waveFileName)
                    writeWaveformBinary(waveFile, record.fullWaveform)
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
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi ghi danh sách phiên đo: ${e.message}", e)
        }
    }

    fun clearSessions() = synchronized(storageLock) {
        try {
            if (sessionsFile.exists()) {
                sessionsFile.delete()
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
    // 2. Quản lý Nhật ký Sự kiện Loạn nhịp
    // ==========================================

    fun loadArrhythmiaEvents(): List<ArrhythmiaEvent> = synchronized(storageLock) {
        val file = eventsFile
        if (!file.exists()) return emptyList()

        return try {
            val jsonStr = file.readText(StandardCharsets.UTF_8)
            val jsonArray = JSONArray(jsonStr)
            val result = mutableListOf<ArrhythmiaEvent>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                result.add(parseArrhythmiaEvent(obj))
            }
            Log.d(TAG, "Đã nạp thành công ${result.size} sự kiện loạn nhịp từ bộ nhớ nội bộ.")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi đọc sự kiện loạn nhịp: ${e.message}", e)
            emptyList()
        }
    }

    fun saveArrhythmiaEvents(events: List<ArrhythmiaEvent>) = synchronized(storageLock) {
        try {
            val jsonArray = JSONArray()
            events.forEach { event ->
                jsonArray.put(arrhythmiaEventToJson(event))
            }
            atomicWrite(eventsFile, jsonArray.toString())
            Log.d(TAG, "Đã lưu vĩnh viễn ${events.size} sự kiện loạn nhịp vào bộ nhớ nội bộ.")
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi ghi sự kiện loạn nhịp: ${e.message}", e)
        }
    }

    fun clearArrhythmiaEvents() = synchronized(storageLock) {
        try {
            if (eventsFile.exists()) {
                eventsFile.delete()
            }
            Log.d(TAG, "Đã dọn dẹp sạch tệp lưu trữ sự kiện loạn nhịp.")
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi xóa tệp sự kiện: ${e.message}", e)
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

    private fun atomicWrite(targetFile: File, content: String) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.${UUID.randomUUID()}.tmp")
        FileOutputStream(tempFile).use { fos ->
            OutputStreamWriter(fos, StandardCharsets.UTF_8).use { writer ->
                writer.write(content)
                writer.flush()
            }
            fos.fd.sync()
        }
        atomicMoveOrCopy(tempFile, targetFile)
    }

    private fun writeWaveformBinary(targetFile: File, waveform: List<Float>) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.${UUID.randomUUID()}.tmp")
        val buffer = ByteBuffer.allocate(waveform.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in waveform) {
            buffer.putFloat(v)
        }
        FileOutputStream(tempFile).use { fos ->
            fos.write(buffer.array())
            fos.flush()
            fos.fd.sync()
        }
        atomicMoveOrCopy(tempFile, targetFile)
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
        obj.put("isSimulated", record.isSimulated)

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
        } else {
            probabilities.addAll(listOf(0.96f, 0.01f, 0.02f, 0.005f, 0.005f))
        }

        val classDistribution = mutableMapOf<String, Int>()
        val distObj = obj.optJSONObject("classDistribution")
        if (distObj != null) {
            distObj.keys().forEach { key ->
                classDistribution[key] = distObj.optInt(key, 0)
            }
        }

        val sampleWaveformSnippet = mutableListOf<Float>()
        val waveArray = obj.optJSONArray("sampleWaveformSnippet")
        if (waveArray != null) {
            for (i in 0 until waveArray.length()) {
                sampleWaveformSnippet.add(waveArray.optDouble(i, 0.5).toFloat())
            }
        }

        val durationSeconds = obj.optInt("durationSeconds", 30)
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
            aamiClass = obj.optString("aamiClass", "N"),
            confidence = obj.optDouble("confidence", 0.0).toFloat(),
            isNormal = obj.optBoolean("isNormal", true),
            isSimulated = obj.optBoolean("isSimulated", false),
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
            activeModelId = obj.optString(
                "activeModelId",
                if (durationSeconds == 5) "quick_heart_rate" else "ecg_1d_cnn"
            ),
            waveformSampleRateHz = obj.optInt("waveformSampleRateHz", 180),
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

    // ==========================================
    // Chuyển đổi ArrhythmiaEvent <-> JSON
    // ==========================================

    private fun arrhythmiaEventToJson(event: ArrhythmiaEvent): JSONObject {
        val obj = JSONObject()
        obj.put("id", event.id)
        obj.put("timestamp", event.timestamp)
        obj.put("timeFormatted", event.timeFormatted)
        obj.put("classId", event.classId)
        obj.put("label", event.label)
        obj.put("confidence", event.confidence.toDouble())
        obj.put("bpm", event.bpm)

        val waveArray = JSONArray()
        event.waveformSnippet.forEach { waveArray.put(it.toDouble()) }
        obj.put("waveformSnippet", waveArray)

        return obj
    }

    private fun parseArrhythmiaEvent(obj: JSONObject): ArrhythmiaEvent {
        val waveformSnippet = mutableListOf<Float>()
        val waveArray = obj.optJSONArray("waveformSnippet")
        if (waveArray != null) {
            for (i in 0 until waveArray.length()) {
                waveformSnippet.add(waveArray.optDouble(i, 0.5).toFloat())
            }
        }

        return ArrhythmiaEvent(
            id = obj.optString("id", java.util.UUID.randomUUID().toString()),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            timeFormatted = obj.optString("timeFormatted", "--:--:--"),
            classId = obj.optInt("classId", 0),
            label = obj.optString("label", "Bình thường (Normal)"),
            confidence = obj.optDouble("confidence", 0.0).toFloat(),
            bpm = obj.optInt("bpm", 0),
            waveformSnippet = waveformSnippet
        )
    }
}
