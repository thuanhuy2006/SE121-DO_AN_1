package com.example.mobile_app.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cách đọc một phiên đo, dùng chung cho mọi màn hình. Nguyên tắc: thiếu dữ liệu hoặc tín hiệu xấu
 * thì nói "chưa đánh giá được", không bao giờ suy ra "bình thường".
 */
enum class AfibAssessment { NOT_ASSESSED, LOW, SUSPECTED }

enum class SessionOutcome { NORMAL, ATTENTION, INCONCLUSIVE }

val EcgSessionRecord.isInconclusive: Boolean
    get() = aamiClass == "I" || diagnosisLabel.contains("Không thể kết luận")

/** "Cao" hoặc "Thấp"; null khi phiên không có kết luận (tín hiệu kém, lỗi mô hình) hoặc là đo nhanh PPG */
fun EcgSessionRecord.confidenceLevel(): String? = when {
    isInconclusive || aamiClass == "HR" || activeModelId == "quick_heart_rate" -> null
    isLowConfidence -> "Thấp"
    else -> "Cao"
}

fun EcgSessionRecord.afibAssessment(): AfibAssessment = when {
    isInconclusive || !afibValid || activeModelId == "quick_heart_rate" -> AfibAssessment.NOT_ASSESSED
    isAfib || aamiClass == "AF" -> AfibAssessment.SUSPECTED
    else -> AfibAssessment.LOW
}

fun EcgSessionRecord.outcome(): SessionOutcome = when {
    isInconclusive -> SessionOutcome.INCONCLUSIVE
    // "HR" là phiên đo nhanh PPG, không có phân nhóm AAMI
    isNormal && (aamiClass == "N" || aamiClass == "HR") && afibAssessment() != AfibAssessment.SUSPECTED -> SessionOutcome.NORMAL
    else -> SessionOutcome.ATTENTION
}

/**
 * Nhịp bất thường được tô và liệt kê cho người dùng: chỉ nhịp thất (V, DS2 Se_V/PPV_V khoảng 93-94%).
 * Nhịp S và F model chưa đủ chính xác nên chỉ còn trong số đếm tham khảo.
 */
fun EcgSessionRecord.reportedAbnormalBeats(): List<AbnormalBeatMarker> = abnormalBeats.filter { it.aamiClass == "V" }

/** Bản đồng hồ cũ gửi sóng đã nén về 0..1 theo công thức 0.5 + mV / 0.90 (và cắt ngoài ±0.43 mV). */
private const val LEGACY_WAVEFORM_SPAN_MV = 0.90f

fun EcgSessionRecord.waveformMillivolts(): List<Float> =
    if (isWaveformInMillivolts) fullWaveform else fullWaveform.map { (it - 0.5f) * LEGACY_WAVEFORM_SPAN_MV }

/** Dải biên độ (mV) để vẽ, từ đáy lên đỉnh; luôn chứa đường 0 mV */
data class DisplayRange(val low: Float, val high: Float)

/**
 * Đủ chứa đỉnh R cao và nhịp thất lớn gấp 4 lần nhịp thường, nhưng không để một cú nhiễu chạm tay làm bẹp cả dải sóng.
 * Hai phía tính riêng, vì sóng thường chỉ hướng về một phía và chia đều sẽ để trống nửa đồ thị.
 */
fun displayRangeMv(millivolts: List<Float>, sampleRateHz: Int): DisplayRange {
    if (millivolts.isEmpty()) return DisplayRange(-0.5f, 0.5f)
    val seconds = millivolts.chunked(sampleRateHz.coerceAtLeast(1))
    val largest = seconds.map { second -> second.maxOf { abs(it) } }.sorted()
    val limit = 3.0f * largest[largest.size / 2]
    fun extent(peak: Float) = max(0.2f, min(peak, limit) * 1.1f)
    val high = extent(millivolts.max())
    val low = extent(-millivolts.min())
    // Phía ít sóng vẫn chừa một khoảng để đường nền không nằm sát mép
    val margin = 0.25f * max(high, low)
    return DisplayRange(low = -max(low, margin), high = max(high, margin))
}

/** Đoạn sóng của một nhịp, chuẩn hóa 0..1. Nhịp gửi không kèm đoạn sóng thì cắt từ dải sóng cả phiên. */
fun EcgSessionRecord.snippetFor(beat: AbnormalBeatMarker): List<Float> {
    if (beat.beatSnippet.isNotEmpty()) return beat.beatSnippet
    val from = beat.peakSampleIndex - waveformSampleRateHz * 90 / 360
    val to = beat.peakSampleIndex + (waveformSampleRateHz * 110 + 359) / 360
    if (from < 0 || to > fullWaveform.size) return emptyList()
    val cut = fullWaveform.subList(from, to)
    val low = cut.min()
    val span = cut.max() - low
    return if (span > 0f) cut.map { (it - low) / span } else emptyList()
}
