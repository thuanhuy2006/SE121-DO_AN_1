package com.example.doan1.sensor

import kotlin.math.max
import kotlin.math.min

/**
 * Bộ xử lý tín hiệu ECG thời gian thực cho Galaxy Watch 7 (Wear OS)
 *
 * Quy trình xử lý theo chuẩn GEMINI.md:
 * Raw ECG Stream (500 Hz) -> Butterworth Bandpass Filter (0.5 - 45 Hz)
 *                         -> Downsample 4x (125 Hz)
 *                         -> Adaptive Envelope Normalize [0.0, 1.0]
 *                         -> Window (187 points) cho TFLite 1D-CNN
 *                         -> Pan-Tompkins inspired R-Peak detector (ổn định, không nhảy loạn BPM)
 */
class EcgSignalProcessor(
    private val windowSize: Int = 187,
    private val downsampleFactor: Int = 4
) {
    // Biquad 1 (Section 0)
    private val b0_0 = 0.05538468f
    private val b1_0 = 0.11076937f
    private val b2_0 = 0.05538468f
    private val a1_0 = -1.23585756f
    private val a2_0 = 0.45846382f
    private var z1_0 = 0.0f
    private var z2_0 = 0.0f

    // Biquad 2 (Section 1)
    private val b0_1 = 1.0f
    private val b1_1 = -2.0f
    private val b2_1 = 1.0f
    private val a1_1 = -1.99111767f
    private val a2_1 = 0.99115783f
    private var z1_1 = 0.0f
    private var z2_1 = 0.0f

    private var sampleCounter = 0
    private val windowBuffer = ArrayDeque<Float>(windowSize)

    // Khung bao thích nghi (Adaptive Envelope) để hiển thị đồ thị phẳng, không co giật/nhảy biên độ
    private var envelopeMin = -0.3f
    private var envelopeMax = 0.8f

    // Bộ phát hiện R-Peak thích ứng (Local Maximum + Refractory period + Moving Average)
    private var prev2Mv = 0.0f
    private var prevMv = 0.0f
    private var lastPeakTimeMs = 0L
    private var runningPeakAvg = 0.4f
    private var currentBpm = 0
    private val rrIntervals = ArrayDeque<Long>(6)

    // Bộ đệm lưu vết lịch sử mẫu để trích xuất beat quanh đỉnh R (R-Peak Aligned Beat Segmentation)
    private val historyCapacity = 300
    private val sampleHistory = ArrayList<Float>(historyCapacity)
    private var samplesSinceLastPeak = -1
    private var pendingPeakHistoryIndex = -1
    private var latestSegmentedBeat: FloatArray? = null
    private var isSignalQualityGood = true
    private var newBeatReady = false

    init {
        reset()
    }

    /**
     * Đặt lại trạng thái bộ lọc và bộ đệm về mặc định
     */
    @Synchronized
    fun reset() {
        z1_0 = 0.0f
        z2_0 = 0.0f
        z1_1 = 0.0f
        z2_1 = 0.0f
        sampleCounter = 0
        windowBuffer.clear()
        repeat(windowSize) { windowBuffer.add(0.0f) }
        prev2Mv = 0.0f
        prevMv = 0.0f
        lastPeakTimeMs = 0L
        runningPeakAvg = 0.4f
        currentBpm = 0
        rrIntervals.clear()
        envelopeMin = -0.3f
        envelopeMax = 0.8f
        sampleHistory.clear()
        samplesSinceLastPeak = -1
        pendingPeakHistoryIndex = -1
        latestSegmentedBeat = null
        isSignalQualityGood = true
        newBeatReady = false
    }

    /**
     * Nạp 1 mẫu ECG thô (mV) từ cảm biến BioActive ở tần số 500 Hz
     * Trả về true nếu vừa sinh ra 1 mẫu mới sau khi hạ mẫu (125 Hz)
     */
    @Synchronized
    fun processSample(rawMv: Float, timestampMs: Long = System.currentTimeMillis()): Boolean {
        // 1. Lọc dải thông Butterworth 0.5 - 45 Hz qua cấu trúc Direct Form II Transposed
        // Biquad 0
        val y0 = b0_0 * rawMv + z1_0
        z1_0 = b1_0 * rawMv - a1_0 * y0 + z2_0
        z2_0 = b2_0 * rawMv - a2_0 * y0

        // Biquad 1
        val filteredMv = b0_1 * y0 + z1_1
        z1_1 = b1_1 * y0 - a1_1 * filteredMv + z2_1
        z2_1 = b2_1 * y0 - a2_1 * filteredMv

        // 2. Hạ tần số mẫu (Downsample 500 Hz -> 125 Hz bằng decimation 4x)
        sampleCounter++
        if (sampleCounter % downsampleFactor != 0) {
            return false
        }

        // 3. Đưa mẫu vào bộ đệm cửa sổ và lịch sử
        if (windowBuffer.size >= windowSize) {
            windowBuffer.removeFirst()
        }
        windowBuffer.addLast(filteredMv)

        sampleHistory.add(filteredMv)
        if (sampleHistory.size > historyCapacity) {
            sampleHistory.removeAt(0)
            if (pendingPeakHistoryIndex > 0) pendingPeakHistoryIndex--
        }

        // 4. Cập nhật khung bao động (Envelope tracking)
        updateEnvelope(filteredMv)

        // 5. Phát hiện đỉnh R với cơ chế cực đại cục bộ (Local Maximum) và thời kỳ trơ
        detectRPeak(filteredMv, timestampMs)

        // 6. Nếu đang chờ đủ 95 mẫu sau đỉnh R để trích xuất trọn vẹn nhịp tim
        if (samplesSinceLastPeak >= 0) {
            samplesSinceLastPeak++
            if (samplesSinceLastPeak >= 95) {
                segmentBeatAroundPendingPeak()
                samplesSinceLastPeak = -1
            }
        }

        prev2Mv = prevMv
        prevMv = filteredMv
        return true
    }

    private fun updateEnvelope(sample: Float) {
        // Khung bao thích nghi mịn (tránh co giật sóng khi có phức hợp QRS)
        envelopeMin = min(envelopeMin * 0.992f + sample * 0.008f, sample)
        envelopeMax = max(envelopeMax * 0.992f + sample * 0.008f, sample)

        // Giữ khoảng biến thiên tối thiểu để tránh nhiễu phẳng bị phóng đại quá mức
        val span = envelopeMax - envelopeMin
        if (span < 0.35f) {
            val center = (envelopeMax + envelopeMin) / 2f
            envelopeMin = center - 0.175f
            envelopeMax = center + 0.175f
        }
    }

    private fun detectRPeak(currentMv: Float, timestampMs: Long) {
        // Kiểm tra xem prevMv có phải đỉnh cực đại cục bộ (Local Maximum: prevMv > prev2Mv và prevMv >= currentMv)
        val isLocalMax = prevMv > prev2Mv && prevMv >= currentMv
        if (!isLocalMax) return

        // Ngưỡng phát hiện thích ứng dựa trên cường độ các đỉnh R trước đó
        val peakThreshold = max(0.12f, runningPeakAvg * 0.42f)
        val timeSinceLastPeak = timestampMs - lastPeakTimeMs

        // Thời kỳ trơ sinh lý (Refractory period): >= 350 ms (tương đương nhịp tim tối đa 171 BPM)
        if (prevMv > peakThreshold && timeSinceLastPeak >= 350L) {
            if (lastPeakTimeMs > 0L) {
                val interval = timeSinceLastPeak
                // Khoảng R-R sinh lý hợp lệ: 350 ms (171 BPM) đến 1600 ms (37 BPM)
                if (interval in 350..1600) {
                    if (rrIntervals.size >= 6) rrIntervals.removeFirst()
                    rrIntervals.addLast(interval)

                    // Tính trung vị hoặc trung bình các khoảng R-R
                    val avgInterval = rrIntervals.average()
                    if (avgInterval > 0) {
                        val instantBpm = (60000.0 / avgInterval).toInt().coerceIn(45, 160)
                        currentBpm = if (currentBpm <= 0) {
                            instantBpm
                        } else {
                            // Lọc mượt hàm mũ để BPM không bị giật cục
                            (0.70f * currentBpm + 0.30f * instantBpm).toInt().coerceIn(45, 160)
                        }
                    }
                }
            }
            runningPeakAvg = runningPeakAvg * 0.82f + prevMv * 0.18f
            lastPeakTimeMs = timestampMs

            // Đánh dấu vị trí đỉnh R trong lịch sử mẫu để chuẩn bị phân đoạn
            pendingPeakHistoryIndex = sampleHistory.size - 2
            samplesSinceLastPeak = 0
        }
    }

    /**
     * Hướng 1 & 3: Phân đoạn nhịp tim quanh đỉnh R (R-Peak Aligned) & Đánh giá chất lượng tín hiệu (SQI)
     * Trích xuất: 25 mẫu trước R, 95 mẫu sau R (tổng 121 mẫu ~ 968ms).
     * Chuẩn hóa [0.0, 1.0] và đệm số 0 (Zero-Padding) từ mẫu 121 đến 186.
     */
    private fun segmentBeatAroundPendingPeak() {
        val peakIdx = pendingPeakHistoryIndex
        if (peakIdx < 0) return

        val preR = 25
        val postR = 95
        val startIdx = peakIdx - preR
        val endIdx = peakIdx + postR

        if (startIdx < 0 || endIdx >= sampleHistory.size) return

        val beatLen = preR + postR + 1 // 121 mẫu
        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE

        for (i in startIdx..endIdx) {
            val v = sampleHistory[i]
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }

        val span = maxVal - minVal

        // 1. SQI: Kiểm tra biên độ sinh lý [0.15 mV .. 3.5 mV]
        if (span < 0.15f || span > 3.5f) {
            isSignalQualityGood = false
            newBeatReady = false
            return
        }

        // 2. SQI: Kiểm tra độ trôi đường đẳng điện (Baseline Drift)
        val baseStart = (sampleHistory[startIdx] + sampleHistory[startIdx + 1] + sampleHistory[startIdx + 2]) / 3f
        val baseEnd = (sampleHistory[endIdx - 2] + sampleHistory[endIdx - 1] + sampleHistory[endIdx]) / 3f
        val driftRatio = kotlin.math.abs(baseEnd - baseStart) / span

        if (driftRatio > 0.45f) {
            isSignalQualityGood = false
            newBeatReady = false
            return
        }

        // Tín hiệu đạt chuẩn SQI -> Tạo vector 187 điểm chuẩn hóa và đệm số 0 ở đuôi
        isSignalQualityGood = true
        val beat187 = FloatArray(windowSize) // 187 phần tử, mặc định 0.0f
        for (i in 0 until beatLen) {
            if (i < windowSize) {
                beat187[i] = ((sampleHistory[startIdx + i] - minVal) / span).coerceIn(0.0f, 1.0f)
            }
        }
        // Từ index beatLen (121) đến 186 giữ nguyên 0.0f (Zero-Padding chuẩn MIT-BIH)
        latestSegmentedBeat = beat187
        newBeatReady = true
    }

    /**
     * Lấy nhịp tim ước tính từ sóng R-R
     */
    @Synchronized
    fun getEstimatedBpm(): Int = currentBpm

    /**
     * Lấy danh sách điểm sóng chuẩn hóa về [0.0, 1.0] để vẽ đồ thị UI
     * Sử dụng adaptive envelope để đảm bảo đường cơ sở cố định và sóng trôi mượt mà
     */
    @Synchronized
    fun getDisplayPoints(): List<Float> {
        val span = (envelopeMax - envelopeMin).coerceAtLeast(0.35f)
        return windowBuffer.map { v ->
            ((v - envelopeMin) / span).coerceIn(0.05f, 0.95f)
        }
    }

    /**
     * Lấy mảng 187 điểm chuẩn hóa cho TFLite Model
     * Ưu tiên beat đã canh chuẩn theo đỉnh R (Zero-padded), chỉ trả về khi tín hiệu đạt chuẩn SQI
     */
    @Synchronized
    fun getModelInputWindow(): FloatArray? {
        if (latestSegmentedBeat != null && isSignalQualityGood) {
            return latestSegmentedBeat
        }
        return null
    }

    @Synchronized
    fun isSignalQualityGood(): Boolean = isSignalQualityGood

    @Synchronized
    fun hasNewBeatReady(): Boolean {
        val ready = newBeatReady
        newBeatReady = false
        return ready
    }
}
