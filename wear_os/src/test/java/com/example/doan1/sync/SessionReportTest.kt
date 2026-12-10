package com.example.doan1.sync

import com.example.doan1.ml.AfibResult
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.sensor.AnalyzedBeat
import com.example.doan1.sensor.HrvResult
import com.example.doan1.sensor.NoiseMap
import com.example.doan1.sensor.SignalStability
import com.example.doan1.sensor.SessionBeat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SessionReportTest {

    private fun beat(i: Int, classId: Int) = AnalyzedBeat(
        SessionBeat(FloatArray(200) { 0.123456f + it * 0.001f }, 100 + i * 90),
        EcgClassificationResult(
            classId = classId, aamiClass = "NSVFQ"[classId].toString(), confidence = 87.654f, isNormal = classId == 0
        )
    )

    private fun report(
        beats: List<AnalyzedBeat>,
        waveform: List<Float> = emptyList(),
        result: EcgClassificationResult = EcgClassificationResult(classId = 2, aamiClass = "V", label = "Ngoại tâm thu thất",
            confidence = 88.54f, isNormal = false, probabilities = floatArrayOf(0.1f, 0.2f, 0.7f, 0f, 0f)),
        noise: NoiseMap? = null,
        settlingSeconds: Int = 0
    ) = SessionReport(
        timestamp = 1_700_000_000_000L,
        durationSeconds = 30,
        avgBpm = 72,
        totalBeats = beats.size,
        result = result,
        modelId = "ecg_1d_cnn",
        modelName = "ECG 1D-CNN",
        classCounts = intArrayOf(30, 1, 4, 0, 0),
        beats = beats,
        waveformMv = waveform,
        hrv = HrvResult(rmssdMs = 31, sdnnMs = 42, isValid = true),
        afib = AfibResult(isAfib = false, probability = 0.12f, isValid = true),
        sqiScore = 91,
        noise = noise,
        settlingSeconds = settlingSeconds
    )

    @Test
    fun waveformIsSentInMillivoltsWithItsUnit() {
        val json = report(emptyList(), waveform = listOf(-0.4567f, 0f, 1.2345f)).toJson()
        assertEquals("mV", json.getString("waveformUnit"))
        assertEquals(120, json.getInt("waveformSampleRateHz"))
        val wave = json.getJSONArray("fullWaveform")
        assertEquals(-0.457, wave.getDouble(0), 1e-9)
        assertEquals("Đỉnh R cao không được cắt", 1.235, wave.getDouble(2), 1.1e-3)
    }

    @Test
    fun numbersAreWrittenWithThreeDecimalsOnly() {
        // 0.123f đổi thẳng sang double in ra 0.12300000339746094, làm gói phình gấp ba
        val text = report(listOf(beat(0, 2)), waveform = List(500) { sin(it * 0.1f) }).toJson().toString()
        assertFalse(Regex("""\.\d{4,}""").containsMatchIn(text))
    }

    @Test
    fun worstCaseSessionFitsInOneDataItem() {
        // 30 s ở 200 nhịp/phút, nhịp nào cũng bất thường
        val json = report(List(100) { beat(it, 2) }, waveform = List(3600) { -1.2345f + it * 1e-4f }).toJson()
        assertTrue("Gói ${json.toString().length} B phải dưới giới hạn ~100 KB của DataItem", json.toString().toByteArray().size < 90_000)
        assertEquals("Mọi nhịp bất thường đều phải được báo", 100, json.getJSONArray("abnormalBeats").length())
    }

    @Test
    fun abnormalBeatsPointIntoTheDownsampledWaveform() {
        val json = report(listOf(beat(0, 0), beat(1, 2), beat(2, 1))).toJson()
        val abnormal = json.getJSONArray("abnormalBeats")
        assertEquals(2, abnormal.length())
        assertEquals((100 + 90) / 3, abnormal.getJSONObject(0).getInt("peakIndex"))
        assertEquals("V", abnormal.getJSONObject(0).getString("aamiClass"))
        assertEquals("S", abnormal.getJSONObject(1).getString("aamiClass"))
        assertEquals(200, abnormal.getJSONObject(0).getJSONArray("beatSnippet").length())
    }

    @Test
    fun identityAndAssessmentFieldsAreComplete() {
        val json: JSONObject = report(listOf(beat(0, 0))).toJson()
        assertEquals("/ecg_session_completed", json.getString("path"))
        assertEquals("session_1700000000000", json.getString("id"))
        assertEquals(4, json.getJSONObject("classDistribution").getInt("V"))
        assertTrue(json.getBoolean("afibValid"))
        assertEquals(0.12, json.getDouble("afibProbability"), 1e-9)
        assertEquals(88.5, json.getDouble("confidence"), 1e-9)
        assertEquals(91, json.getInt("sqiScore"))
    }

    @Test
    fun sixtySecondSessionStillFitsInOneDataItem() {
        // Phiên đo thêm tới 60 giây: sóng dài gấp đôi, số nhịp sạch vẫn chỉ cỡ 30 giây ở 200 nhịp/phút
        val json = report(List(100) { beat(it, 2) }, waveform = List(7200) { -1.2345f + it * 1e-4f }).toJson()
        assertTrue("Gói ${json.toString().length} B phải dưới giới hạn ~100 KB của DataItem", json.toString().toByteArray().size < 90_000)
        assertEquals("Mọi nhịp bất thường đều phải được báo", 100, json.getJSONArray("abnormalBeats").length())
    }

    @Test
    fun poorSignalAndItsReasonReachThePhone() {
        val poor = EcgClassificationResult(classId = 0, aamiClass = "I", label = "Tín hiệu kém", isNormal = false,
            simpleDescription = "Chỉ có 12 giây sóng đủ rõ.", adviceText = "Thả lỏng tay.", isPoorSignal = true)
        val json = report(emptyList(), result = poor).toJson()
        assertTrue(json.getBoolean("poorSignal"))
        assertEquals("Chỉ có 12 giây sóng đủ rõ.", json.getString("summary"))
        assertEquals("Thả lỏng tay.", json.getString("advice"))
    }

    @Test
    fun noiseLevelOfEverySecondReachesThePhone() {
        // 2 giây: giây đầu run cơ 0,05 rồi 0,03; giây sau trôi nền 0,4
        val points = 20
        val tremor = FloatArray(points) { if (it < 10) (if (it < 5) 0.05f else 0.03f) else 0.01f }
        val drift = FloatArray(points) { if (it < 10) 0.1f else 0.4f }
        val map = NoiseMap(BooleanArray(points) { drift[it] > SignalStability.MAX_DRIFT_RATIO },
            BooleanArray(points) { tremor[it] > SignalStability.MAX_TREMOR_RATIO }, drift, tremor)
        val noise = report(emptyList(), noise = map, settlingSeconds = 7).toJson().getJSONObject("noise")
        assertEquals(SignalStability.MAX_TREMOR_RATIO.toDouble(), noise.getDouble("tremorLimit"), 1e-6)
        assertEquals(SignalStability.MAX_DRIFT_RATIO.toDouble(), noise.getDouble("driftLimit"), 1e-6)
        assertEquals(7, noise.getInt("settlingSeconds"))
        val t = noise.getJSONArray("tremorPerSecond")
        val d = noise.getJSONArray("driftPerSecond")
        assertEquals(2, t.length())
        assertEquals(0.04, t.getDouble(0), 1e-9)
        assertEquals(0.01, t.getDouble(1), 1e-9)
        assertEquals(0.1, d.getDouble(0), 1e-9)
        assertEquals(0.4, d.getDouble(1), 1e-9)
    }

    @Test
    fun reportWithoutNoiseMapHasNoNoiseField() {
        assertFalse(report(emptyList()).toJson().has("noise"))
    }
}
