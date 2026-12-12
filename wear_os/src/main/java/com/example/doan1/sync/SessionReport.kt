package com.example.doan1.sync

import com.example.doan1.ml.AfibResult
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.sensor.AnalyzedBeat
import com.example.doan1.sensor.HrvResult
import com.example.doan1.sensor.NoiseMap
import com.example.doan1.sensor.SignalStability
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Báo cáo một phiên đo gửi sang điện thoại (/ecg_session_completed).
 * Phía nhận: EcgStorageManager.parseWatchSessionPacket. Đổi trường nào phải đổi cả hai phía.
 */
class SessionReport(
    private val timestamp: Long,
    private val durationSeconds: Int,
    private val avgBpm: Int,
    private val totalBeats: Int,
    private val result: EcgClassificationResult,
    private val modelId: String,
    private val modelName: String,
    private val classCounts: IntArray,
    private val beats: List<AnalyzedBeat>,
    /** Sóng đã lọc, đơn vị mV, 120 Hz (360 Hz lấy 1/3) */
    private val waveformMv: List<Float>,
    private val hrv: HrvResult,
    private val afib: AfibResult?,
    private val sqiScore: Int,
    /** Mức nhiễu từng giây của phiên, để hiệu chỉnh ngưỡng bằng số đo của chính đồng hồ; null với đo nhanh */
    private val noise: NoiseMap? = null,
    /** Số giây đã chờ sóng yên trước khi đếm */
    private val settlingSeconds: Int = 0
) {
    companion object {
        const val WAVEFORM_STEP = 3
        /** DataItem tối đa ~100 KB. Nhịp không kèm đoạn sóng thì điện thoại tự cắt từ fullWaveform. */
        private const val MAX_BEAT_SNIPPETS = 30
        /** Tổng số điểm sóng (cả phiên lẫn đoạn nhịp) gửi được: đủ cho 30 giây kèm 30 đoạn nhịp; phiên 60 giây gửi ít đoạn hơn */
        private const val WAVEFORM_POINT_BUDGET = 3600 + MAX_BEAT_SNIPPETS * 200
    }

    fun toJson(): JSONObject = JSONObject().apply {
        val date = Date(timestamp)
        val snippetCount = ((WAVEFORM_POINT_BUDGET - waveformMv.size) / 200).coerceIn(0, MAX_BEAT_SNIPPETS)
        put("path", "/ecg_session_completed")
        put("id", "session_$timestamp")
        put("timestamp", timestamp)
        put("timeFormatted", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(date))
        put("dateFormatted", SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(date))
        put("durationSeconds", durationSeconds)
        put("totalBeats", totalBeats)
        put("avgBpm", avgBpm)
        put("diagnosisLabel", result.label)
        put("aamiClass", result.aamiClass)
        put("classId", result.classId)
        put("confidence", rounded(result.confidence, 10.0))
        put("latencyMs", result.latencyMs)
        put("isNormal", result.isNormal)
        put("poorSignal", result.isPoorSignal)
        put("lowConfidence", result.isLowConfidence)
        put("summary", result.simpleDescription)
        put("advice", result.adviceText)
        put("activeModelId", modelId)
        put("activeModelName", modelName)
        put("probabilities", numbers(result.probabilities.asList()))
        put("classDistribution", JSONObject().apply {
            listOf("N", "S", "V", "F", "Q").forEachIndexed { i, name -> put(name, classCounts.getOrElse(i) { 0 }) }
        })
        put("sampleSnippet", numbers(beats.firstOrNull()?.beat?.samples?.asList() ?: emptyList()))
        put("waveformSampleRateHz", 360 / WAVEFORM_STEP)
        put("waveformUnit", "mV")
        put("fullWaveform", numbers(waveformMv))
        put("abnormalBeats", JSONArray().apply {
            beats.filter { it.result.isValid && it.result.classId != 0 }.forEachIndexed { i, analyzed ->
                put(JSONObject().apply {
                    put("peakIndex", analyzed.beat.peakSampleIndex / WAVEFORM_STEP)
                    put("classId", analyzed.result.classId)
                    put("aamiClass", analyzed.result.aamiClass)
                    put("confidence", rounded(analyzed.result.confidence, 10.0))
                    put("label", analyzed.result.label)
                    if (i < snippetCount) put("beatSnippet", numbers(analyzed.beat.samples.asList()))
                })
            }
        })
        put("rmssdMs", hrv.rmssdMs)
        put("sdnnMs", hrv.sdnnMs)
        put("stressLevel", hrv.stressLevel)
        put("stressScore", hrv.stressScore)
        put("hrvValid", hrv.isValid)
        put("isAfib", afib?.isAfib ?: false)
        put("afibProbability", rounded(afib?.probability ?: 0f, 1000.0))
        put("afibValid", afib?.isValid ?: false)
        put("sqiScore", sqiScore)
        put("symptoms", JSONArray())
        if (noise != null) put("noise", JSONObject().apply {
            put("tremorLimit", rounded(SignalStability.MAX_TREMOR_RATIO, 1000.0))
            put("driftLimit", rounded(SignalStability.MAX_DRIFT_RATIO, 1000.0))
            put("settlingSeconds", settlingSeconds)
            put("tremorPerSecond", numbers(noise.tremorPerSecond().asList()))
            put("driftPerSecond", numbers(noise.driftPerSecond().asList()))
        })
    }

    private fun numbers(values: List<Float>) = JSONArray().apply { values.forEach { put(rounded(it, 1000.0)) } }

    /** Làm tròn ở kiểu double: làm tròn ở float rồi mới đổi sang double sẽ in ra đủ 17 chữ số */
    private fun rounded(value: Float, scale: Double): Double = Math.round(value * scale) / scale
}
