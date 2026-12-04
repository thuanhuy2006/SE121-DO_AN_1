package com.example.doan1.sensor

import com.example.doan1.ml.EcgClassificationResult

/** Một nhịp đã cắt: 200 mẫu Min-Max [0, 1] và vị trí đỉnh R (mẫu 360 Hz từ đầu phiên) */
class SessionBeat(val samples: FloatArray, val peakSampleIndex: Int)

class AnalyzedBeat(val beat: SessionBeat, val result: EcgClassificationResult)

class SessionBeatAnalysis(val beats: List<AnalyzedBeat>, val isInverted: Boolean)

/**
 * Phân loại toàn bộ nhịp khi phiên đo kết thúc, lúc đã biết nhịp nền của người đo:
 * 1. Quyết định cực tính theo cả phiên.
 * 2. Phân loại hình thái từng nhịp bằng 1D-CNN (dùng lại kết quả đã có trong lúc đo nếu còn đúng).
 * 3. Xét lại từng nhịp trong bối cảnh cả phiên.
 */
class SessionBeatAnalyzer(
    private val classifyBeat: (FloatArray) -> EcgClassificationResult,
    /** Nhận đặc trưng của mọi nhịp, trả kết quả cùng thứ tự; null nếu tầng này không dùng được */
    private val classifyInContext: (Array<FloatArray>) -> List<EcgClassificationResult>?
) {
    fun analyze(beats: List<SessionBeat>, alreadyAnalyzed: List<AnalyzedBeat>): SessionBeatAnalysis {
        val isInverted = BeatContextFeatures.isSessionInverted(beats.map { it.samples })
        val modelInputs = beats.map { beat ->
            if (isInverted) FloatArray(beat.samples.size) { 1f - beat.samples[it] } else beat.samples
        }
        // Ghép theo chính nhịp đó chứ không theo số thứ tự: luồng nền có thể bỏ sót nhịp ở giữa
        val known = if (isInverted) emptyMap() else alreadyAnalyzed.associate { it.beat to it.result }
        val perBeat = beats.mapIndexed { i, beat -> known[beat] ?: classifyBeat(modelInputs[i]) }

        val inContext = if (perBeat.all { it.isValid }) {
            BeatContextFeatures.extract(
                peaks = IntArray(beats.size) { beats[it].peakSampleIndex },
                beats = modelInputs,
                probabilities = perBeat.map { it.probabilities }
            )?.let(classifyInContext)
        } else {
            null
        }
        return SessionBeatAnalysis(
            beats = beats.mapIndexed { i, beat ->
                AnalyzedBeat(beat, inContext?.get(i)?.copy(latencyMs = perBeat[i].latencyMs) ?: perBeat[i])
            },
            isInverted = isInverted
        )
    }
}
