package com.example.mobile_app.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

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
    }

    private val sessionsFile: File get() = File(context.filesDir, SESSIONS_FILE)
    private val eventsFile: File get() = File(context.filesDir, EVENTS_FILE)

    // ==========================================
    // 1. Quản lý Lịch sử Phiên đo ECG 30 Giây
    // ==========================================

    @Synchronized
    fun loadSessions(): List<EcgSessionRecord> {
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

    @Synchronized
    fun saveSessions(sessions: List<EcgSessionRecord>) {
        try {
            val jsonArray = JSONArray()
            sessions.forEach { record ->
                jsonArray.put(sessionRecordToJson(record))
            }
            atomicWrite(sessionsFile, jsonArray.toString())
            Log.d(TAG, "Đã lưu vĩnh viễn ${sessions.size} phiên đo vào bộ nhớ nội bộ.")
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi ghi danh sách phiên đo: ${e.message}", e)
        }
    }

    @Synchronized
    fun clearSessions() {
        try {
            if (sessionsFile.exists()) {
                sessionsFile.delete()
            }
            Log.d(TAG, "Đã dọn dẹp sạch tệp lưu trữ phiên đo.")
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi xóa tệp phiên đo: ${e.message}", e)
        }
    }

    // ==========================================
    // 2. Quản lý Nhật ký Sự kiện Loạn nhịp
    // ==========================================

    @Synchronized
    fun loadArrhythmiaEvents(): List<ArrhythmiaEvent> {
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

    @Synchronized
    fun saveArrhythmiaEvents(events: List<ArrhythmiaEvent>) {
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

    @Synchronized
    fun clearArrhythmiaEvents() {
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

    private fun atomicWrite(targetFile: File, content: String) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        FileOutputStream(tempFile).use { fos ->
            OutputStreamWriter(fos, StandardCharsets.UTF_8).use { writer ->
                writer.write(content)
                writer.flush()
            }
        }
        if (targetFile.exists()) {
            targetFile.delete()
        }
        tempFile.renameTo(targetFile)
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
        val sympArray = JSONArray()
        record.symptoms.forEach { sympArray.put(it) }
        obj.put("symptoms", sympArray)

        val fullWaveArray = JSONArray()
        record.fullWaveform.forEach { fullWaveArray.put(it.toDouble()) }
        obj.put("fullWaveform", fullWaveArray)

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

        return EcgSessionRecord(
            id = obj.optString("id", java.util.UUID.randomUUID().toString()),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            timeFormatted = obj.optString("timeFormatted", "--:--:--"),
            dateFormatted = obj.optString("dateFormatted", "--/--/----"),
            durationSeconds = obj.optInt("durationSeconds", 30),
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
                val list = mutableListOf<Float>()
                val arr = obj.optJSONArray("fullWaveform")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        list.add(arr.optDouble(i, 0.0).toFloat())
                    }
                }
                list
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
