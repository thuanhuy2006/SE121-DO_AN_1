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
    // Callback thông báo ngay lập tức khi trích xuất được 1 nhịp tim (beat) hoàn chỉnh
    var onBeatSegmented: ((FloatArray) -> Unit)? = null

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

    // Bộ triệt tiêu DC offset (DC Blocker)
    private var dcOffset = 0.0f
    private var hasDcInitialized = false

    private var sampleCounter = 0
    private val windowBuffer = ArrayDeque<Float>(windowSize)

    // Khung bao thích nghi (Adaptive Envelope) để hiển thị đồ thị phẳng, không co giật/nhảy biên độ
    private var envelopeMin = -0.35f
    private var envelopeMax = 0.35f

    // Bộ phát hiện R-Peak theo Năng lượng Đạo hàm Pan-Tompkins (Derivative-Squaring Energy)
    private var prevFiltered1 = 0.0f
    private var prevFiltered2 = 0.0f
    private val energyWindow = ArrayDeque<Float>(14)
    private var runningEnergyAvg = 0.005f
    private var lastPeakTimeMs = 0L
    private var currentBpm = 0
    private val rrIntervals = ArrayDeque<Long>(8)

    // Bộ đệm lưu vết lịch sử mẫu để trích xuất beat quanh đỉnh R (R-Peak Aligned Beat Segmentation)
    private val historyCapacity = 350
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
        dcOffset = 0.0f
        hasDcInitialized = false
        sampleCounter = 0
        windowBuffer.clear()
        repeat(windowSize) { windowBuffer.add(0.0f) }
        prevFiltered1 = 0.0f
        prevFiltered2 = 0.0f
        energyWindow.clear()
        runningEnergyAvg = 0.005f
        lastPeakTimeMs = 0L
        currentBpm = 0
        rrIntervals.clear()
        envelopeMin = -0.35f
        envelopeMax = 0.35f
        sampleHistory.clear()
        samplesSinceLastPeak = -1
        pendingPeakHistoryIndex = -1
        latestSegmentedBeat = null
        isSignalQualityGood = true
        newBeatReady = false
    }

    /**
     * Nạp 1 mẫu ECG thô từ cảm biến BioActive ở tần số 500 Hz
     * Tự động nhận diện và quy đổi thang đo Microvolt (uV) sang Millivolt (mV)
     * Trả về true nếu vừa sinh ra 1 mẫu mới sau khi hạ mẫu (125 Hz)
     */
    @Synchronized
    fun processSample(rawSample: Float, timestampMs: Long = System.currentTimeMillis()): Boolean {
        // 1. Tự động quy đổi đơn vị uV sang mV: Cảm biến Samsung trả về uV (|rawSample| > 10.0f)
        val scaledMv = if (kotlin.math.abs(rawSample) > 10.0f) {
            rawSample / 1000.0f
        } else {
            rawSample
        }

        // 2. Bộ triệt tiêu DC offset (DC Blocker): Khử điện áp phân cực điện cực
        if (!hasDcInitialized) {
            dcOffset = scaledMv
            hasDcInitialized = true
        } else {
            dcOffset = dcOffset * 0.999f + scaledMv * 0.001f
        }
        val acMv = scaledMv - dcOffset

        // 3. Lọc dải thông Butterworth 0.5 - 45 Hz qua cấu trúc Direct Form II Transposed
        // Biquad 0
        val y0 = b0_0 * acMv + z1_0
        z1_0 = b1_0 * acMv - a1_0 * y0 + z2_0
        z2_0 = b2_0 * acMv - a2_0 * y0

        // Biquad 1
        val filteredMv = b0_1 * y0 + z1_1
        z1_1 = b1_1 * y0 - a1_1 * filteredMv + z2_1
        z2_1 = b2_1 * y0 - a2_1 * filteredMv

        // 4. Hạ tần số mẫu (Downsample 500 Hz -> 125 Hz bằng decimation 4x)
        sampleCounter++
        if (sampleCounter % downsampleFactor != 0) {
            return false
        }

        // 5. Đưa mẫu vào bộ đệm cửa sổ và lịch sử
        if (windowBuffer.size >= windowSize) {
            windowBuffer.removeFirst()
        }
        windowBuffer.addLast(filteredMv)

        sampleHistory.add(filteredMv)
        if (sampleHistory.size > historyCapacity) {
            sampleHistory.removeAt(0)
            if (pendingPeakHistoryIndex > 0) pendingPeakHistoryIndex--
        }

        // 6. Cập nhật khung bao động (Envelope tracking) cho hiển thị đồ thị
        updateEnvelope(filteredMv)

        // 7. Tính Năng lượng Đạo hàm Pan-Tompkins: d[n] = x[n] - x[n-2], energy = d^2
        val deriv = filteredMv - prevFiltered2
        val energy = deriv * deriv
        if (energyWindow.size >= 14) energyWindow.removeFirst()
        energyWindow.addLast(energy)
        val mwi = energyWindow.average().toFloat()

        // 8. Phát hiện đỉnh QRS (hoạt động chính xác cho cả đỉnh R dương và đỉnh R âm đảo cực)
        detectRPeakPanTompkins(mwi, filteredMv, timestampMs)

        // 9. Khi đã qua đỉnh QRS đủ 85 mẫu (~680ms), trích xuất và phân đoạn nhịp tim hoàn chỉnh
        if (samplesSinceLastPeak >= 0) {
            samplesSinceLastPeak++
            if (samplesSinceLastPeak >= 85) {
                segmentBeatAroundPendingPeak()
                samplesSinceLastPeak = -1
            }
        }

        prevFiltered2 = prevFiltered1
        prevFiltered1 = filteredMv
        return true
    }

    private fun updateEnvelope(sample: Float) {
        envelopeMin = min(envelopeMin * 0.992f + sample * 0.008f, sample)
        envelopeMax = max(envelopeMax * 0.992f + sample * 0.008f, sample)

        val span = envelopeMax - envelopeMin
        if (span < 0.25f) {
            val center = (envelopeMax + envelopeMin) / 2f
            envelopeMin = center - 0.125f
            envelopeMax = center + 0.125f
        }
    }

    /**
     * Phát hiện phức hợp QRS dựa trên năng lượng đạo hàm tích phân Pan-Tompkins.
     * Năng lượng mwi luôn dương, bất kể phức hợp QRS có cực tính dương hay âm.
     */
    private fun detectRPeakPanTompkins(mwi: Float, currentMv: Float, timestampMs: Long) {
        val energyThresh = max(0.0003f, runningEnergyAvg * 0.30f)
        val timeSinceLast = timestampMs - lastPeakTimeMs

        // Thời kỳ trơ sinh lý (Refractory period): >= 350 ms (tương đương max 171 BPM)
        if (mwi > energyThresh && timeSinceLast >= 350L) {
            // Tìm vị trí lệch cực đại so với đường cơ sở cục bộ trong 14 mẫu gần nhất (tâm QRS)
            val searchStart = max(0, sampleHistory.size - 14)
            val searchEnd = sampleHistory.size - 1
            if (searchStart >= searchEnd) return

            val localBase = sampleHistory.subList(searchStart, searchEnd + 1).average().toFloat()
            var bestIdx = searchEnd
            var maxDeviation = 0.0f

            for (idx in searchStart..searchEnd) {
                val dev = kotlin.math.abs(sampleHistory[idx] - localBase)
                if (dev > maxDeviation) {
                    maxDeviation = dev
                    bestIdx = idx
                }
            }

            // Cập nhật nhịp tim BPM tức thời từ khoảng R-R
            if (lastPeakTimeMs > 0L) {
                val interval = timeSinceLast
                if (interval in 350..1600) {
                    if (rrIntervals.size >= 8) rrIntervals.removeFirst()
                    rrIntervals.addLast(interval)
                    val avgInterval = rrIntervals.average()
                    if (avgInterval > 0) {
                        val instantBpm = (60000.0 / avgInterval).toInt().coerceIn(45, 160)
                        currentBpm = if (currentBpm <= 0) {
                            instantBpm
                        } else {
                            (0.75f * currentBpm + 0.25f * instantBpm).toInt().coerceIn(45, 160)
                        }
                    }
                }
            }

            runningEnergyAvg = runningEnergyAvg * 0.85f + mwi * 0.15f
            lastPeakTimeMs = timestampMs
            pendingPeakHistoryIndex = bestIdx
            samplesSinceLastPeak = 0
        }
    }

    /**
     * Phân đoạn nhịp tim quanh đỉnh QRS (R-Peak Aligned):
     * - Trích xuất 35 mẫu trước đỉnh R, 85 mẫu sau đỉnh R (121 mẫu ~ 968ms).
     * - Tự động phát hiện và ĐẢO HƯỚNG SÓNG nếu sóng R bị âm (Auto-Polarity Inversion).
     * - Chuẩn hóa [0.0, 1.0] và đệm 0 từ mẫu 121 đến 186 chuẩn MIT-BIH 1D-CNN.
     */
    private fun segmentBeatAroundPendingPeak() {
        val peakIdx = pendingPeakHistoryIndex
        if (peakIdx < 0) return

        val preR = 35
        val postR = 85
        val startIdx = peakIdx - preR
        val endIdx = peakIdx + postR

        if (startIdx < 0 || endIdx >= sampleHistory.size) return

        val beatLen = preR + postR + 1 // 121 mẫu
        val rawSegment = FloatArray(beatLen)
        for (i in 0 until beatLen) {
            rawSegment[i] = sampleHistory[startIdx + i]
        }

        // Ước tính đường cơ sở trước phức hợp QRS (PR baseline)
        val baseStart = (rawSegment[0] + rawSegment[1] + rawSegment[2] + rawSegment[3]) / 4f
        val baseEnd = (rawSegment[beatLen - 4] + rawSegment[beatLen - 3] + rawSegment[beatLen - 2] + rawSegment[beatLen - 1]) / 4f

        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE
        for (v in rawSegment) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }

        val span = maxVal - minVal

        // 1. SQI: Kiểm tra biên độ sinh lý [0.04 mV .. 6.0 mV]
        if (span < 0.04f || span > 6.0f) {
            isSignalQualityGood = false
            newBeatReady = false
            return
        }

        // 2. SQI: Kiểm tra độ trôi đường đẳng điện
        val driftRatio = kotlin.math.abs(baseEnd - baseStart) / span
        if (driftRatio > 0.85f) {
            isSignalQualityGood = false
            newBeatReady = false
            return
        }

        // 3. Tự động kiểm tra cực tính: Nếu đỉnh lệch xa nhất là âm (inverted QRS), đảo chiều thành dương
        val negDev = baseStart - minVal
        val posDev = maxVal - baseStart
        val isInverted = negDev > posDev && negDev > 0.05f

        val processedSegment = FloatArray(beatLen)
        var pMin = Float.MAX_VALUE
        var pMax = Float.MIN_VALUE

        for (i in 0 until beatLen) {
            val v = if (isInverted) {
                baseStart - (rawSegment[i] - baseStart)
            } else {
                rawSegment[i]
            }
            processedSegment[i] = v
            if (v < pMin) pMin = v
            if (v > pMax) pMax = v
        }

        val pSpan = (pMax - pMin).coerceAtLeast(0.001f)

        // 4. Chuẩn hóa [0.0, 1.0] và Zero-Padding thành tensor 187 điểm chuẩn 1D-CNN
        val beat187 = FloatArray(windowSize)
        for (i in 0 until beatLen) {
            if (i < windowSize) {
                beat187[i] = ((processedSegment[i] - pMin) / pSpan).coerceIn(0.0f, 1.0f)
            }
        }
        // Các điểm từ beatLen (121) đến 186 mặc định là 0.0f (Zero-Padding)

        isSignalQualityGood = true
        latestSegmentedBeat = beat187
        newBeatReady = true

        // Kích hoạt callback đẩy nhịp trực tiếp sang HeartRateSensorManager
        onBeatSegmented?.invoke(beat187)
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
        val span = (envelopeMax - envelopeMin).coerceAtLeast(0.25f)
        return windowBuffer.map { v ->
            ((v - envelopeMin) / span).coerceIn(0.05f, 0.95f)
        }
    }

    /**
     * Lấy mảng 187 điểm chuẩn hóa cho TFLite Model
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
