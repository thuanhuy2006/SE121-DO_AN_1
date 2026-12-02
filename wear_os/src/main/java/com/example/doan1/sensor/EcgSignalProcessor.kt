package com.example.doan1.sensor

import kotlin.math.max
import kotlin.math.min

data class HrvResult(
    val rmssdMs: Int = 0,
    val sdnnMs: Int = 0,
    val stressLevel: String = "Chưa đủ dữ liệu",
    val stressScore: Int = 0,
    val isValid: Boolean = false
)

/**
 * Bộ xử lý tín hiệu ECG thời gian thực cho Galaxy Watch 7 (Wear OS)
 *
 * Quy trình xử lý theo chuẩn GEMINI.md:
 * Raw ECG Stream (BioActive 500 Hz) -> Fractional Resampler 500 Hz -> 360 Hz
 *                                   -> DC Blocker & Notch Filter 50 Hz (Fs = 360 Hz)
 *                                   -> Butterworth Bandpass Filter (0.5 - 45 Hz SOS, Fs = 360 Hz)
 *                                   -> Pan-Tompkins R-Peak detector (Anti T-Wave Oversensing)
 *                                   -> Beat Segmentation: R-peak aligned, [0.0, 1.0], 200 points
 *                                   -> TFLite 1D-CNN Inference (Window Size = 200)
 */
class EcgSignalProcessor(
    private val windowSize: Int = 200
) {
    companion object {
        /** Số mẫu trước đỉnh R — PHẢI khớp `half_pre` trong build_aami_interpatient_dataset.py */
        const val PRE_R_SAMPLES = 90
        /** Số mẫu sau đỉnh R — PHẢI khớp `half_post` trong build_aami_interpatient_dataset.py */
        const val POST_R_SAMPLES = 110
    }

    // Callback thông báo ngay lập tức khi trích xuất được 1 nhịp tim (beat) hoàn chỉnh
    var onBeatSegmented: ((FloatArray) -> Unit)? = null
    var onBeatSegmentedWithIndex: ((FloatArray, Int) -> Unit)? = null

    // Bộ đệm lưu trữ toàn bộ mẫu sóng 360 Hz trong phiên đo 30s (tối đa 35s = 12600 mẫu)
    private val sessionWaveformCapacity = 12600
    private val sessionWaveformBuffer = ArrayList<Float>(sessionWaveformCapacity)
    @Volatile
    private var isRecordingSessionWaveform = false

    // --- Fractional Resampler: 500 Hz -> 360 Hz (Tỉ số 18 / 25) ---
    // Mỗi mẫu 500 Hz tiến 360 đơn vị thời gian (tổng 180,000 đơn vị / giây)
    // Mỗi mẫu 360 Hz cần 500 đơn vị thời gian
    private var resampleAcc = 0
    private var prevRawSample = 0.0f
    private var currRawSample = 0.0f

    // --- Bộ lọc bẫy tần số điện lưới 50 Hz (Notch Filter 50 Hz, Q = 8.0, Fs = 360 Hz) ---
    // b = [0.94823069, -1.21902188, 0.94823069]
    // a = [1.0,        -1.21902188, 0.89646139]
    private val b0_notch = 0.94823069f
    private val b1_notch = -1.21902188f
    private val b2_notch = 0.94823069f
    private val a1_notch = -1.21902188f
    private val a2_notch = 0.89646139f
    private var z1_notch = 0.0f
    private var z2_notch = 0.0f

    // --- Butterworth Bandpass 0.5 - 45 Hz (2-section SOS, Fs = 360 Hz) ---
    // Section 0 (Lowpass ~45 Hz)
    private val b0_0 = 0.09586325f
    private val b1_0 = 0.19172650f
    private val b2_0 = 0.09586325f
    private val a1_0 = -0.95546650f
    private val a2_0 = 0.34142599f
    private var z1_0 = 0.0f
    private var z2_0 = 0.0f

    // Section 1 (Highpass ~0.5 Hz)
    private val b0_1 = 1.0f
    private val b1_1 = -2.0f
    private val b2_1 = 1.0f
    private val a1_1 = -1.98766278f
    private val a2_1 = 0.98774006f
    private var z1_1 = 0.0f
    private var z2_1 = 0.0f

    // Bộ triệt tiêu DC offset (DC Blocker)
    private var dcOffset = 0.0f
    private var hasDcInitialized = false
    private var startupSamples = 0

    // Bộ đệm cửa sổ cho mô hình AI (200 điểm)
    private val windowBuffer = ArrayDeque<Float>(windowSize)

    // Bộ đệm hiển thị thời gian thực (1080 mẫu = 3.0 giây thời gian thực ở 360 Hz) - Ring buffer nguyên thủy chống cấp phát GC
    private val displayCapacity = 1080
    private val displayRing = FloatArray(displayCapacity)
    private var displayWritePos = 0
    private var displaySize = 0

    // Khung bao thích nghi (Adaptive Envelope) để theo dõi dải biên độ
    private var envelopeMin = -0.25f
    private var envelopeMax = 0.45f
    // Khung bao thực (không kẹp sàn) dùng cho bộ phát hiện đồ thị phẳng (Flatline)
    private var rawEnvelopeMin = 0.0f
    private var rawEnvelopeMax = 0.0f

    // Bộ phát hiện R-Peak Pan-Tompkins tại 360 Hz (Ring buffer nguyên thủy 16 mẫu O(1))
    private var prevFiltered1 = 0.0f
    private var prevFiltered2 = 0.0f
    private var prevFiltered3 = 0.0f
    private var prevFiltered4 = 0.0f
    private val energyRing = FloatArray(16)
    private var energyWritePos = 0
    private var energyCount = 0
    private var runningEnergySum = 0.0f
    private var runningPeakEnergy = 0.015f
    private var runningNoiseEnergy = 0.001f
    private var lastPeakTimeMs = 0L
    private var totalSamples360Hz = 0L
    private var lastPeakSampleIndex = 0L
    private var currentBpm = 0
    private val rrIntervals = ArrayDeque<Long>(8)

    private var lastPeakDeviation = 0.15f

    // Bộ lưu vết các khoảng RR trong toàn bộ phiên đo 30s để tính HRV (RMSSD, SDNN, Stress)
    private val sessionRrIntervals = ArrayList<Long>()

    // Bộ theo dõi chất lượng tín hiệu thời gian thực (Realtime Signal Quality Index - SQI)
    private var prevRawSampleForSqi = 0.0f
    private var motionSpikeCounter = 0
    private var sqiSampleCounter = 0
    private var currentSqiScore = 95
    private var isMotionArtifact = false
    private var noisySegmentsCount = 0
    private var totalCheckedSegments = 0

    // Bộ theo dõi đồ thị phẳng / mất tín hiệu do đeo lỏng hoặc da khô (Flatline Detector)
    private var flatlineSampleCounter = 0
    private var isFlatlineDetected = false

    // Bộ đệm vòng nguyên thủy (Primitive Ring Buffer) lưu lịch sử 600 mẫu để trích xuất beat quanh đỉnh R mà không tốn CPU dịch mảng
    private val historyCapacity = 600
    private val sampleHistory = FloatArray(historyCapacity)
    private var historyWritePos = 0
    private var historySize = 0
    private val pendingPeaks = ArrayDeque<Int>(4)
    private var latestSegmentedBeat: FloatArray? = null
    private var isSignalQualityGood = true
    private var newBeatReady = false

    private fun historyGet(logicalIndex: Int): Float {
        val physicalIdx = (historyWritePos - historySize + logicalIndex + historyCapacity) % historyCapacity
        return sampleHistory[physicalIdx]
    }

    init {
        reset()
    }

    /**
     * Đặt lại trạng thái bộ lọc và bộ đệm về mặc định
     */
    @Synchronized
    fun reset() {
        resampleAcc = 0
        prevRawSample = 0.0f
        currRawSample = 0.0f
        z1_0 = 0.0f
        z2_0 = 0.0f
        z1_1 = 0.0f
        z2_1 = 0.0f
        z1_notch = 0.0f
        z2_notch = 0.0f
        dcOffset = 0.0f
        hasDcInitialized = false
        startupSamples = 0

        windowBuffer.clear()
        repeat(windowSize) { windowBuffer.add(0.0f) }
        displayRing.fill(0.0f)
        displayWritePos = 0
        displaySize = 0

        prevFiltered1 = 0.0f
        prevFiltered2 = 0.0f
        prevFiltered3 = 0.0f
        prevFiltered4 = 0.0f
        energyRing.fill(0.0f)
        energyWritePos = 0
        energyCount = 0
        runningEnergySum = 0.0f
        runningPeakEnergy = 0.015f
        runningNoiseEnergy = 0.001f
        lastPeakTimeMs = 0L
        totalSamples360Hz = 0L
        lastPeakSampleIndex = 0L
        lastPeakDeviation = 0.15f
        currentBpm = 0
        rrIntervals.clear()
        sessionRrIntervals.clear()

        prevRawSampleForSqi = 0.0f
        motionSpikeCounter = 0
        sqiSampleCounter = 0
        currentSqiScore = 95
        isMotionArtifact = false
        noisySegmentsCount = 0
        totalCheckedSegments = 0
        flatlineSampleCounter = 0
        isFlatlineDetected = false

        envelopeMin = -0.25f
        envelopeMax = 0.45f
        rawEnvelopeMin = 0.0f
        rawEnvelopeMax = 0.0f
        sampleHistory.fill(0.0f)
        historyWritePos = 0
        historySize = 0
        pendingPeaks.clear()
        latestSegmentedBeat = null
        isSignalQualityGood = true
        newBeatReady = false
        sessionWaveformBuffer.clear()
        isRecordingSessionWaveform = false


    }

    /**
     * Nạp 1 mẫu ECG thô từ cảm biến BioActive Samsung ở tần số 500 Hz.
     * Tự động nội suy thời gian thực thành dòng dữ liệu chuẩn 360 Hz.
     * Trả về true nếu có ít nhất 1 mẫu 360 Hz vừa được sinh ra.
     */
    @Synchronized
    fun processSample(rawSample: Float, timestampMs: Long = System.currentTimeMillis()): Boolean {
        // Cảm biến BioActive Samsung trả về đơn vị mV. Coerce để bảo vệ chống nhiễu ESD
        val scaledMv = rawSample.coerceIn(-250.0f, 250.0f)

        prevRawSample = currRawSample
        currRawSample = scaledMv
        resampleAcc += 360
        var hasNewSample = false

        while (resampleAcc >= 500) {
            resampleAcc -= 500
            val frac = (360.0f - resampleAcc) / 360.0f
            val resampledMv = prevRawSample + frac * (currRawSample - prevRawSample)
            process360HzSample(resampledMv, timestampMs)
            hasNewSample = true
        }

        return hasNewSample
    }

    /**
     * Xử lý 1 mẫu đã ở tần số 360 Hz:
     * DC Blocker -> Notch 50 Hz -> Butterworth 0.5-45 Hz -> Pan-Tompkins -> Segmentation
     */
    private fun process360HzSample(sampleMv: Float, timestampMs: Long) {
        totalSamples360Hz++
        // 1. Bộ triệt tiêu DC offset (DC Blocker) thích nghi (Gear-Shifting):
        // Bám cực nhanh khi có bước nhảy DC điện cực, bám chậm ổn định ở trạng thái bình thường
        if (!hasDcInitialized) {
            dcOffset = sampleMv
            hasDcInitialized = true
            startupSamples = 0
            z1_notch = 0.0f
            z2_notch = 0.0f
            z1_0 = 0.0f
            z2_0 = 0.0f
            z1_1 = 0.0f
            z2_1 = 0.0f
        } else {
            val err = sampleMv - dcOffset
            val adapt = if (kotlin.math.abs(err) > 2.0f) 0.08f else if (startupSamples < 200) 0.04f else 0.001f
            dcOffset += err * adapt
            if (startupSamples < 200) startupSamples++
        }
        val rawAcMv = sampleMv - dcOffset

        // Giới hạn biên độ AC sinh lý của ECG [-2.5 mV, +2.5 mV]
        // Ngăn chặn hoàn toàn hiện tượng sốc điện cực / phóng tĩnh điện làm bão hòa bộ lọc IIR!
        val acMv = rawAcMv.coerceIn(-2.5f, 2.5f)

        // 2. Lọc bẫy Notch 50 Hz (Fs = 360 Hz, Q = 8.0)
        val yNotch = b0_notch * acMv + z1_notch
        z1_notch = b1_notch * acMv - a1_notch * yNotch + z2_notch
        z2_notch = b2_notch * acMv - a2_notch * yNotch

        // 3. Lọc dải thông Butterworth 0.5 - 45 Hz (SOS tại 360 Hz) qua Direct Form II Transposed
        // Section 0 (Lowpass ~45 Hz)
        val y0 = b0_0 * yNotch + z1_0
        z1_0 = b1_0 * yNotch - a1_0 * y0 + z2_0
        z2_0 = b2_0 * yNotch - a2_0 * y0

        // Section 1 (Highpass ~0.5 Hz)
        val filteredMv = b0_1 * y0 + z1_1
        z1_1 = b1_1 * y0 - a1_1 * filteredMv + z2_1
        z2_1 = b2_1 * y0 - a2_1 * filteredMv

        // 4. Lưu mẫu vào bộ đệm cửa sổ AI, bộ đệm hiển thị đồ thị và lịch sử (Ring buffer nguyên thủy O(1))
        if (windowBuffer.size >= windowSize) {
            windowBuffer.removeFirst()
        }
        windowBuffer.addLast(filteredMv)

        displayRing[displayWritePos] = filteredMv
        displayWritePos = (displayWritePos + 1) % displayCapacity
        if (displaySize < displayCapacity) displaySize++

        if (isRecordingSessionWaveform && sessionWaveformBuffer.size < sessionWaveformCapacity) {
            val norm = (0.5f + filteredMv / 0.90f).coerceIn(0.02f, 0.98f)
            sessionWaveformBuffer.add(norm)
        }

        sampleHistory[historyWritePos] = filteredMv
        historyWritePos = (historyWritePos + 1) % historyCapacity
        if (historySize < historyCapacity) {
            historySize++
        } else {
            for (i in pendingPeaks.indices) {
                pendingPeaks[i] = pendingPeaks[i] - 1
            }
            while (pendingPeaks.isNotEmpty() && pendingPeaks.first() < 0) {
                pendingPeaks.removeFirst()
            }
        }

        // 5. Cập nhật khung bao động (Envelope tracking)
        updateEnvelope(filteredMv)

        // Đánh giá Realtime SQI: Phát hiện các cú sốc/nhảy đột ngột do rung tay hoặc trượt ngón tay
        val sampleDelta = kotlin.math.abs(sampleMv - prevRawSampleForSqi)
        prevRawSampleForSqi = sampleMv
        if (sampleDelta > 0.65f) {
            motionSpikeCounter++
        }
        sqiSampleCounter++
        if (sqiSampleCounter >= 180) { // Mỗi 0.5s ở 360 Hz
            val spikeRatio = motionSpikeCounter.toFloat() / sqiSampleCounter
            val envelopeSpan = envelopeMax - envelopeMin
            val score = when {
                spikeRatio > 0.12f || envelopeSpan > 4.0f -> 25
                spikeRatio > 0.05f || envelopeSpan > 2.8f -> 45
                spikeRatio > 0.02f -> 70
                else -> 95
            }
            currentSqiScore = (currentSqiScore * 0.7f + score * 0.3f).toInt().coerceIn(10, 100)
            isMotionArtifact = currentSqiScore < 45
            if (isMotionArtifact) {
                noisySegmentsCount++
            }
            totalCheckedSegments++
            motionSpikeCounter = 0
            sqiSampleCounter = 0
        }

        // 5.5. Nhận diện đồ thị phẳng (Flatline trong đúng 3 giây):
        // Dùng rawEnvelope (không kẹp sàn 0.35f) để nhận diện chính xác khi da quá khô hoặc mất tiếp xúc -> 1080 mẫu (3.0s ở 360 Hz)
        if (startupSamples >= 80) {
            val sampleAbs = kotlin.math.abs(filteredMv)
            val rawSpan = rawEnvelopeMax - rawEnvelopeMin
            if (sampleAbs < 0.035f && rawSpan < 0.075f) {
                flatlineSampleCounter++
                // 360 mẫu/giây * 3.0 giây = 1080 mẫu liên tục phẳng lì
                if (flatlineSampleCounter >= 1080) {
                    isFlatlineDetected = true
                }
            } else if (sampleAbs > 0.045f) {
                flatlineSampleCounter = (flatlineSampleCounter - 3).coerceAtLeast(0)
                if (flatlineSampleCounter == 0) {
                    isFlatlineDetected = false
                }
            }
        }

        // 6. Tính Năng lượng Đạo hàm Pan-Tompkins tại 360 Hz (O(1) running sum, không cấp phát Iterator):
        // Đạo hàm bước 4 mẫu (~11 ms): d[n] = x[n] - x[n-4]
        val deriv = filteredMv - prevFiltered4
        val energy = deriv * deriv
        if (energyCount == 16) {
            runningEnergySum -= energyRing[energyWritePos]
        } else {
            energyCount++
        }
        energyRing[energyWritePos] = energy
        runningEnergySum += energy
        energyWritePos = (energyWritePos + 1) and 15
        val mwi = (runningEnergySum / energyCount).coerceAtLeast(0.0f)

        // 7. Phát hiện đỉnh QRS (bỏ qua 120 mẫu đầu ~0.33s để bộ lọc ổn định sau khi tiếp xúc)
        if (startupSamples >= 120) {
            detectRPeakPanTompkins(mwi, timestampMs)
        }

        // 8. Khi đã có đủ POST_R_SAMPLES (110 mẫu ~306 ms) sau đỉnh R, trích xuất beat 200 điểm [R-90, R+110)
        while (pendingPeaks.isNotEmpty()) {
            val headPeakIdx = pendingPeaks.first()
            val availablePost = historySize - 1 - headPeakIdx
            if (availablePost >= POST_R_SAMPLES) {
                pendingPeaks.removeFirst()
                segmentBeatAroundPendingPeak(headPeakIdx)
            } else {
                break
            }
        }

        prevFiltered4 = prevFiltered3
        prevFiltered3 = prevFiltered2
        prevFiltered2 = prevFiltered1
        prevFiltered1 = filteredMv
    }

    private fun updateEnvelope(sample: Float) {
        rawEnvelopeMin = min(rawEnvelopeMin * 0.995f + sample * 0.005f, sample)
        rawEnvelopeMax = max(rawEnvelopeMax * 0.995f + sample * 0.005f, sample)

        envelopeMin = min(envelopeMin * 0.995f + sample * 0.005f, sample)
        envelopeMax = max(envelopeMax * 0.995f + sample * 0.005f, sample)

        val span = envelopeMax - envelopeMin
        if (span < 0.35f) {
            val center = (envelopeMax + envelopeMin) / 2f
            envelopeMin = center - 0.175f
            envelopeMax = center + 0.175f
        }
    }

    /**
     * Phát hiện phức hợp QRS dựa trên thuật toán Pan-Tompkins với cơ chế chống nhận diện nhầm sóng T (Anti T-Wave Oversensing)
     * và bảo vệ ngưỡng năng lượng chống nhiễm độc do sốc tín hiệu (Threshold Poisoning Protection).
     */
    private fun detectRPeakPanTompkins(mwi: Float, timestampMs: Long) {
        val clampedMwi = mwi.coerceIn(0.0f, 0.06f)
        val energyThresh = max(0.0010f, runningNoiseEnergy + 0.40f * (runningPeakEnergy - runningNoiseEnergy))
        
        // Tính thời gian trôi qua chính xác dựa trên số lượng mẫu 360 Hz (tránh jitter do batch nhận dữ liệu)
        val samplesSinceLast = if (lastPeakSampleIndex > 0L) totalSamples360Hz - lastPeakSampleIndex else 180L
        val sampleBasedTimeSinceLastMs = (samplesSinceLast * 1000.0 / 360.0).toLong()

        // 1. Thời kỳ trơ sinh lý tuyệt đối (Absolute Refractory Period): < 220 ms (< 80 mẫu ở 360 Hz)
        // Trong khoảng 220ms sau phức hợp QRS, cơ tim đang khử cực/tái cực sớm, không thể có nhịp tim sinh lý mới.
        if (samplesSinceLast < 80L) {
            return
        }

        // 2. Vùng sóng T sinh lý (T-Wave Vulnerable Zone): từ 220 ms đến 460 ms (80 đến 165 mẫu tại 360 Hz)
        // Ở dải nhịp tim nghỉ 50-100 BPM, sóng T kéo dài và đạt đỉnh trong khoảng 250 - 450 ms sau đỉnh R.
        // Để loại bỏ hoàn toàn hiện tượng nhận nhầm sóng T thành đỉnh R (T-Wave Oversensing):
        val isTWaveZone = samplesSinceLast in 80L..165L
        val currentEnergyThresh = if (isTWaveZone) {
            // Trong vùng sóng T, yêu cầu năng lượng dốc đứng phải vượt trội (ngưỡng cao >= 80% dải năng lượng)
            runningNoiseEnergy + 0.80f * (runningPeakEnergy - runningNoiseEnergy)
        } else {
            energyThresh
        }

        val minDeviationRequired = if (isTWaveZone) {
            // Trong vùng sóng T, biên độ phải vượt ít nhất 75% đỉnh QRS trước đó và >= 0.22 mV
            max(0.22f, lastPeakDeviation * 0.75f)
        } else {
            // Ngoài vùng sóng T: Ngưỡng biên độ lệch tối thiểu >= 0.18 mV (hoặc 50% đỉnh trước) để miễn nhiễm với sóng P và nhiễu run cơ
            max(0.18f, lastPeakDeviation * 0.50f)
        }

        if (mwi > currentEnergyThresh) {
            // Cửa sổ tìm đỉnh cực đại: 36 mẫu (~100 ms tại 360 Hz)
            val searchStart = max(0, historySize - 36)
            val searchEnd = historySize - 1
            if (searchStart >= searchEnd) return

            var sumLocal = 0.0f
            val countLocal = searchEnd - searchStart + 1
            for (idx in searchStart..searchEnd) {
                sumLocal += historyGet(idx)
            }
            val localBase = sumLocal / countLocal
            var bestIdx = searchEnd
            var maxDeviation = 0.0f

            for (idx in searchStart..searchEnd) {
                val dev = kotlin.math.abs(historyGet(idx) - localBase)
                if (dev > maxDeviation) {
                    maxDeviation = dev
                    bestIdx = idx
                }
            }

            // Đảm bảo biên độ lệch tối thiểu của đỉnh QRS
            if (maxDeviation >= minDeviationRequired) {
                val peakOffset = (historySize - 1 - bestIdx).coerceAtLeast(0)
                val candidatePeakSampleIndex = totalSamples360Hz - peakOffset
                val actualSamplesSinceLast = if (lastPeakSampleIndex > 0L) {
                    candidatePeakSampleIndex - lastPeakSampleIndex
                } else {
                    180L
                }
                if (lastPeakSampleIndex > 0L && actualSamplesSinceLast < 80L) {
                    return
                }

                // Cập nhật nhịp tim BPM tức thời từ khoảng R-R theo đỉnh R thực
                if (lastPeakSampleIndex > 0L) {
                    val interval = (actualSamplesSinceLast * 1000.0 / 360.0).toLong()
                    // Khoảng RR sinh lý hợp lệ: 400 ms (150 BPM) đến 2000 ms (30 BPM)
                    if (interval in 400..2000) {
                        // Kiểm tra bảo vệ chống Double-Counting:
                        // Nếu đã có lịch sử RR và khoảng này đột ngột ngắn < 60% trung vị trước đó (dấu hiệu điển hình của việc bắt nhầm sóng T/P)
                        val isLikelyDoubleCount = if (rrIntervals.size >= 3) {
                            val sortedPrev = rrIntervals.sorted()
                            val prevMedian = sortedPrev[sortedPrev.size / 2]
                            prevMedian >= 500 && interval < (prevMedian * 0.60).toLong()
                        } else {
                            false
                        }

                        if (!isLikelyDoubleCount) {
                            if (rrIntervals.size >= 8) rrIntervals.removeFirst()
                            rrIntervals.addLast(interval)
                            sessionRrIntervals.add(interval)

                            // Sử dụng trung vị (Median) các khoảng R-R để loại trừ ngoại lai
                            val sorted = rrIntervals.sorted()
                            val medianInterval = sorted[sorted.size / 2]
                            if (medianInterval > 0) {
                                val instantBpm = (60000.0 / medianInterval).toInt().coerceIn(35, 180)
                                currentBpm = if (currentBpm <= 0) {
                                    instantBpm
                                } else {
                                    (0.70f * currentBpm + 0.30f * instantBpm).toInt().coerceIn(35, 180)
                                }
                            }
                        }
                    }
                }

                runningPeakEnergy = (runningPeakEnergy * 0.85f + clampedMwi * 0.15f).coerceIn(0.008f, 0.06f)
                lastPeakDeviation = (lastPeakDeviation * 0.80f + maxDeviation * 0.20f).coerceIn(0.08f, 0.60f)
                lastPeakTimeMs = timestampMs
                lastPeakSampleIndex = candidatePeakSampleIndex
                if (pendingPeaks.isEmpty() || bestIdx - pendingPeaks.last() >= 80) {
                    pendingPeaks.addLast(bestIdx)
                }
                flatlineSampleCounter = 0
                isFlatlineDetected = false
            } else {
                // Năng lượng vượt nhưng biên độ không đạt chuẩn (ví dụ sóng T hoặc nhiễu): cập nhật noise energy với giới hạn an toàn
                val maxNoise = min(0.008f, runningPeakEnergy * 0.45f)
                runningNoiseEnergy = (runningNoiseEnergy * 0.99f + clampedMwi * 0.01f).coerceIn(0.0005f, maxNoise)
            }
        } else {
            // Cập nhật nền năng lượng nhiễu / sóng T chậm rãi với giá trị clampedMwi an toàn
            val maxNoise = min(0.008f, runningPeakEnergy * 0.45f)
            runningNoiseEnergy = (runningNoiseEnergy * 0.995f + clampedMwi * 0.005f).coerceIn(0.0005f, maxNoise)
            if (sampleBasedTimeSinceLastMs > 2200L) {
                // Nếu quá 2.2s không thấy đỉnh, hạ dần ngưỡng peak để nhạy hơn
                runningPeakEnergy = max(0.005f, runningPeakEnergy * 0.98f)
            }
        }
    }

    /**
     * Phân đoạn nhịp tim quanh đỉnh QRS (R-Peak Aligned Beat Segmentation):
     * - Cửa sổ cố định [R - 90, R + 110) = 200 mẫu, đỉnh R luôn nằm tại index 90
     *   (KHỚP với ai_pipeline/build_aami_interpatient_dataset.py: half_pre = 90, half_post = 110).
     * - Nếu thiếu mẫu ở biên (đầu phiên đo / nhịp kế tiếp tới sớm) -> lặp lại mẫu biên (edge padding)
     *   thay vì đệm 0, tránh tạo bước nhảy giả sau chuẩn hóa Min-Max.
     * - Tự động phát hiện và ĐẢO HƯỚNG SÓNG nếu sóng R bị âm (Auto-Polarity Inversion).
     * - Chuẩn hóa [0.0, 1.0] thành tensor 200 điểm chuẩn 1D-CNN.
     */
    private fun segmentBeatAroundPendingPeak(peakIdx: Int) {
        if (peakIdx < 0 || historySize == 0) return

        // Yêu cầu tối thiểu POST_R_SAMPLES (hoặc >= 60 mẫu) sau đỉnh R để bao trọn phức hợp QRS + đoạn ST + T
        val availablePost = historySize - 1 - peakIdx
        if (availablePost < 60) return

        val beatLen = windowSize
        val startIdx = peakIdx - PRE_R_SAMPLES
        val lastIdx = historySize - 1

        val rawSegment = FloatArray(beatLen)
        for (i in 0 until beatLen) {
            val src = (startIdx + i).coerceIn(0, lastIdx)
            rawSegment[i] = historyGet(src)
        }

        // Ước tính đường cơ sở trước phức hợp QRS (PR baseline)
        val baseStart = (rawSegment[0] + rawSegment[1] + rawSegment[2] + rawSegment[3] + rawSegment[4]) / 5f

        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE
        for (v in rawSegment) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }

        val span = maxVal - minVal

        // 1. SQI: Kiểm tra biên độ sinh lý [0.03 mV .. 12.0 mV]
        if (span < 0.03f || span > 12.0f) {
            isSignalQualityGood = false
            newBeatReady = false


            return
        }

        // 2. Chỉ đảo cực tính khi sóng R âm áp đảo rõ rệt so với biên độ dương (tránh lật nhầm PVC hai pha)
        val negDev = baseStart - minVal
        val posDev = maxVal - baseStart
        val isInverted = negDev > posDev * 1.15f && negDev > 0.08f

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

        // 3. Chuẩn hóa Min-Max [0.0, 1.0] thành tensor 200 điểm chuẩn 1D-CNN (y hệt pipeline huấn luyện)
        val beat200 = FloatArray(windowSize)
        for (i in 0 until windowSize) {
            beat200[i] = ((processedSegment[i] - pMin) / pSpan).coerceIn(0.0f, 1.0f)
        }

        isSignalQualityGood = true
        latestSegmentedBeat = beat200
        newBeatReady = true

        // Kích hoạt callback đẩy nhịp trực tiếp sang HeartRateSensorManager với vị trí đỉnh R thực
        val peakPos = (sessionWaveformBuffer.size - availablePost).coerceAtLeast(0)
        onBeatSegmented?.invoke(beat200)
        onBeatSegmentedWithIndex?.invoke(beat200, peakPos)
    }

    /**
     * Lấy nhịp tim ước tính từ sóng R-R
     */
    @Synchronized
    fun getEstimatedBpm(): Int = currentBpm

    /**
     * Lấy nhịp tim trung bình chuẩn xác của toàn bộ phiên đo 30s từ chuỗi khoảng NN sinh lý
     */
    @Synchronized
    fun getSessionAverageBpm(): Int {
        val validIntervals = sessionRrIntervals.filter { it in 400..1800 }
        if (validIntervals.isEmpty()) {
            return if (currentBpm in 35..180) currentBpm else 0
        }
        val sorted = validIntervals.sorted()
        val median = sorted[sorted.size / 2].toDouble()
        val clean = validIntervals.filter { 
            val ratio = it.toDouble() / median
            ratio in 0.70..1.30 
        }.ifEmpty { validIntervals }
        val meanRr = clean.average()
        return if (meanRr > 0) {
            (60000.0 / meanRr).toInt().coerceIn(35, 180)
        } else {
            if (currentBpm in 35..180) currentBpm else 0
        }
    }

    /**
     * Lấy danh sách 360 điểm sóng chuẩn hóa về [0.0, 1.0] để vẽ đồ thị UI trong cửa sổ 3.0 giây thời gian thực (1080 mẫu tại 360 Hz).
     * Áp dụng kỹ thuật giảm mẫu bảo tồn đỉnh cực trị (Peak-Preserving Decimation 3:1) giúp các đỉnh R và đáy S
     * luôn sắc nét, không bị suy giảm biên độ hay làm phẳng sóng.
     * Thang đo điện áp tối ưu 1.20 mV giúp hiển thị trọn vẹn phức bộ P-QRS-T không bị chạm mép.
     */
    @Synchronized
    fun getDisplayPoints(): List<Float> {
        val fixedVoltageSpan = 1.20f
        val targetPoints = 360
        val decimationFactor = 3

        if (displaySize < 3) {
            return List(targetPoints) { 0.5f }
        }

        val result = ArrayList<Float>(targetPoints)
        val validBuckets = (displaySize / decimationFactor).coerceAtMost(targetPoints)
        val paddingCount = targetPoints - validBuckets

        // Đệm đầu đồ thị bằng đường cơ sở 0.5f khi bắt đầu đo (tạo hiệu ứng sóng cuộn vào tự nhiên từ phải sang trái)
        repeat(paddingCount) {
            result.add(0.5f)
        }

        // Lấy các mẫu từ ring buffer theo thứ tự thời gian từ cũ đến mới
        val baseSampleIdx = (displayWritePos - (validBuckets * decimationFactor) + displayCapacity) % displayCapacity

        for (b in 0 until validBuckets) {
            val sampleStart = (baseSampleIdx + b * decimationFactor) % displayCapacity
            var bestSample = displayRing[sampleStart]
            var maxDev = kotlin.math.abs(bestSample)

            for (k in 1 until decimationFactor) {
                val sIdx = (sampleStart + k) % displayCapacity
                val s = displayRing[sIdx]
                val dev = kotlin.math.abs(s)
                if (dev > maxDev) {
                    maxDev = dev
                    bestSample = s
                }
            }

            val norm = (0.5f + bestSample / fixedVoltageSpan).coerceIn(0.06f, 0.94f)
            result.add(norm)
        }

        return result
    }

    /**
     * Lấy mảng 200 điểm chuẩn hóa cho TFLite Model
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

    /**
     * Lấy điểm chất lượng tín hiệu Realtime SQI [0..100]
     */
    @Synchronized
    fun getSignalQualityScore(): Int = currentSqiScore

    /**
     * Kiểm tra có nhiễu rung tay / cử động mạnh thời gian thực hay không
     */
    @Synchronized
    fun isMotionArtifactPresent(): Boolean = isMotionArtifact

    /**
     * Tỷ lệ các phân đoạn bị nhiễu nặng trong phiên đo [0.0..1.0]
     */
    @Synchronized
    fun getNoiseRatioInSession(): Float {
        return if (totalCheckedSegments > 0) noisySegmentsCount.toFloat() / totalCheckedSegments else 0.0f
    }

    /**
     * Tính toán chỉ số biến thiên nhịp tim HRV (RMSSD, SDNN, Mức độ Stress) từ chuỗi khoảng R-R trong phiên.
     * Sử dụng phương pháp lọc khoảng nhịp sinh lý (Normal-to-Normal intervals) và mô hình hóa chỉ số Stress liên tục.
     */
    @Synchronized
    fun getHrvResult(): HrvResult {
        val validIntervals = sessionRrIntervals.filter { it in 400..1800 }

        if (validIntervals.size < 4) {
            return HrvResult(
                rmssdMs = 0,
                sdnnMs = 0,
                stressLevel = "Chưa đủ nhịp R-R",
                stressScore = 0,
                isValid = false
            )
        }

        // Lọc các khoảng RR ngoại lai nằm ngoài +/- 30% so với trung vị (loại trừ nhịp ngoại tâm thu / nhiễu)
        val sortedRrs = validIntervals.sorted()
        val medianRr = sortedRrs[sortedRrs.size / 2].toDouble()
        val cleanRrs = validIntervals.filter { 
            val ratio = it.toDouble() / medianRr
            ratio in 0.70..1.30 
        }.ifEmpty { validIntervals }

        // 1. Tính RMSSD (Root Mean Square of Successive Differences)
        var sumDiffSq = 0.0
        val diffCount = cleanRrs.size - 1
        if (diffCount > 0) {
            for (i in 0 until diffCount) {
                val diff = (cleanRrs[i + 1] - cleanRrs[i]).toDouble()
                sumDiffSq += diff * diff
            }
        }
        val calculatedRmssd = if (diffCount > 0) {
            kotlin.math.sqrt(sumDiffSq / diffCount).toInt().coerceIn(5, 180)
        } else {
            0
        }

        // 2. Tính SDNN (Standard Deviation of NN intervals)
        val meanRr = cleanRrs.average()
        var sumSqDev = 0.0
        for (rr in cleanRrs) {
            val dev = rr - meanRr
            sumSqDev += dev * dev
        }
        val calculatedSdnn = kotlin.math.sqrt(sumSqDev / cleanRrs.size).toInt().coerceIn(5, 200)

        // 3. Đánh giá Mức độ Căng thẳng (Stress Score 1-100 & Stress Level) kết hợp liên tục giữa HRV và BPM
        val effBpm = if (currentBpm in 45..150) currentBpm else (60000.0 / meanRr).toInt().coerceIn(45, 150)
        val score = calculateStressScore(calculatedRmssd, effBpm)
        val level = getStressLevelLabel(score)

        return HrvResult(
            rmssdMs = calculatedRmssd,
            sdnnMs = calculatedSdnn,
            stressLevel = level,
            stressScore = score,
            isValid = true
        )
    }

    private fun calculateStressScore(rmssdMs: Int, bpm: Int): Int {
        // RMSSD nghịch biến với Stress: RMSSD càng cao -> đối giao cảm càng mạnh -> Stress càng thấp
        // Chuẩn hóa RMSSD trong dải lâm sàng 15ms .. 65ms
        val rmssdNormalized = ((65f - rmssdMs) / 50f).coerceIn(0f, 1f)
        val stressFromHrv = 20f + rmssdNormalized * 65f // [20 .. 85]

        // BPM thuận biến với Stress: BPM càng cao -> tim đập nhanh -> stress tăng
        // Chuẩn hóa BPM trong dải 55 .. 100
        val bpmNormalized = ((bpm - 55f) / 45f).coerceIn(0f, 1f)
        val stressFromBpm = 15f + bpmNormalized * 75f // [15 .. 90]

        // Trọng số: 70% từ độ biến thiên nhịp tim HRV, 30% từ nhịp tim BPM
        val combinedScore = (0.70f * stressFromHrv + 0.30f * stressFromBpm).toInt()
        return combinedScore.coerceIn(15, 95)
    }

    private fun getStressLevelLabel(score: Int): String {
        return when {
            score <= 35 -> "Thấp (Thư giãn)"
            score <= 60 -> "Bình thường"
            score <= 75 -> "Căng thẳng vừa"
            else -> "Căng thẳng cao"
        }
    }

    /**
     * Kiểm tra có đang bị hiện tượng đồ thị thẳng / phẳng lì (Flatline do đeo lỏng / da khô) hay không
     */
    @Synchronized
    fun getRrFeatures(): FloatArray? {
        val raw = sessionRrIntervals
        if (raw.size < AfibFeatureExtractor.MIN_RR_COUNT) return null

        // Lọc khử ngoại lai đột biến đơn lẻ (Spike rejection) trước khi trích xuất đặc trưng AFib:
        // Loại trừ các khoảng R-R bất thường do gián đoạn tiếp xúc điện cực ngón tay
        val sorted = raw.sorted()
        val median = sorted[sorted.size / 2]
        val sanitized = ArrayList<Long>(raw.size)
        for (v in raw) {
            if (v < median * 0.55 || v > median * 1.85) {
                sanitized.add(v.coerceIn((median * 0.65).toLong(), (median * 1.50).toLong()))
            } else {
                sanitized.add(v)
            }
        }
        return AfibFeatureExtractor.extractFeatures(sanitized)
    }

    @Synchronized
    fun getSessionRrIntervals(): List<Long> {
        return ArrayList(sessionRrIntervals)
    }

    @Synchronized
    fun isFlatlineDetected(): Boolean = isFlatlineDetected

    @Synchronized
    fun startSessionWaveformRecording() {
        sessionWaveformBuffer.clear()
        isRecordingSessionWaveform = true
    }

    @Synchronized
    fun stopSessionWaveformRecording() {
        isRecordingSessionWaveform = false
    }

    @Synchronized
    fun getSessionWaveformDownsampled(step: Int = 2): FloatArray {
        val size = sessionWaveformBuffer.size
        if (size == 0) return FloatArray(0)
        val outLen = (size + step - 1) / step
        val result = FloatArray(outLen)
        var writeIdx = 0
        var i = 0
        while (i < size && writeIdx < outLen) {
            result[writeIdx++] = sessionWaveformBuffer[i]
            i += step
        }
        return result
    }

    @Synchronized
    fun getSessionWaveformSize(): Int = sessionWaveformBuffer.size

    fun resetFlatline() {
        flatlineSampleCounter = 0
        isFlatlineDetected = false
    }
}
