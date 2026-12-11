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

        // --- Tham số bộ dò QRS (đơn vị mẫu tại 360 Hz). Mọi ngưỡng đều tương đối theo biên độ của chính
        // người đo, chỉ có MIN_QRS_DEVIATION_MV là mức sàn tuyệt đối để không đếm nhiễu nền thành nhịp. ---
        /** Cửa sổ tích phân năng lượng: 100 ms, đủ ôm cả QRS hẹp lẫn QRS giãn rộng */
        private const val ENERGY_WINDOW = 36
        /** Thời gian trơ tuyệt đối sau một đỉnh R: 200 ms */
        private const val REFRACTORY_SAMPLES = 72
        /**
         * Trong 403 ms sau đỉnh R, phức bộ có độ dốc thấp hơn hẳn QRS trước bị coi là sóng T. Sóng T của nhịp thất tới muộn
         * (370-400 ms): với 360 ms, bộ dò làm mượt đếm nó thành 43 nhịp giả ở bản ghi DS1 119; 403 ms còn 2, đổi lại độ nhạy
         * dò nhịp S/V trên DS1 giảm 98,8 -> 98,3% / 99,5 -> 99,3%.
         */
        private const val T_WAVE_ZONE_SAMPLES = 145
        private const val T_WAVE_SLOPE_RATIO = 0.40f
        /** Thời gian học biên độ ban đầu: 3 giây; các nhịp trong đoạn này được quét lại sau khi học xong */
        private const val LEARNING_SAMPLES = 1080
        /** Không thấy nhịp nào trong 2,5 giây thì học lại biên độ (ví dụ ngưỡng bị nhiễu chạm tay đẩy cao) */
        private const val RELEARN_AFTER_SAMPLES = 900
        private const val THRESHOLD_FRACTION = 0.15f
        /**
         * Run cơ kéo dài làm năng lượng nền 3 giây tăng gần bằng QRS: ngưỡng được nâng theo tỉ số đó, tối đa 45% mức QRS.
         * Sóng sạch có nền gần 0 nên ngưỡng giữ 15% như cũ. Chọn trên DS1 có ghép nhiễu cơ mô phỏng: ở QRS/nhiễu = 10,
         * tỉ lệ nhịp dò đúng tăng từ 61% lên 96%, còn trên DS1 sạch độ nhạy nhịp thất chỉ giảm 99,6% -> 99,5%.
         */
        private const val NOISE_THRESHOLD_GAIN = 1.0f
        private const val MAX_THRESHOLD_FRACTION = 0.45f
        /**
         * Đạo hàm lấy trên trung bình 9 mẫu (25 ms), cách nhau 6 mẫu: QRS vẫn dốc rõ còn run cơ 20-45 Hz bị triệt phần lớn.
         * Chỉ dùng để tìm nhịp; sóng lưu lại và nhịp đưa vào model không bị làm mượt.
         */
        private const val DERIVATIVE_SMOOTHING = 9
        private const val DERIVATIVE_LAG = 6
        /** Độ trễ của năng lượng so với QRS: nửa cửa sổ năng lượng cộng độ trễ của đạo hàm làm mượt */
        private const val ENERGY_DELAY = ENERGY_WINDOW / 2 + DERIVATIVE_LAG / 2 + (DERIVATIVE_SMOOTHING - 1) / 2
        private const val MIN_QRS_DEVIATION_MV = 0.10f
        /** Nửa bề rộng vùng tìm đỉnh chính quanh tâm năng lượng: 75 ms, khớp PEAK_SEARCH_RADIUS trong preprocess.py */
        const val PEAK_SEARCH_RADIUS = 27
        /**
         * Tâm nhịp lấy theo chiều (dương/âm) chiếm đa số trong 8 nhịp gần nhất, chỉ đổi khi chiều kia lớn hơn 1,5 lần.
         * Với người có R và S gần bằng nhau, đỉnh không nhảy qua lại (mỗi lần nhảy làm R-R lệch ~30 ms), còn nhịp thất
         * hướng ngược hẳn vẫn được lấy đúng đỉnh của nó. Khớp PEAK_SWITCH_RATIO trong preprocess.py
         */
        const val PEAK_SWITCH_RATIO = 1.5f
        /** Nhắc người đo khi nhiễu chiếm quá nửa chừng này giây gần nhất */
        private const val RECENT_PROBLEM_SECONDS = 2
    }

    // Callback thông báo ngay lập tức khi trích xuất được 1 nhịp tim (beat) hoàn chỉnh
    var onBeatSegmented: ((FloatArray) -> Unit)? = null
    var onBeatSegmentedWithIndex: ((FloatArray, Int) -> Unit)? = null

    // Bộ đệm lưu trữ toàn bộ mẫu sóng 360 Hz (đơn vị mV) của phiên đo: 30 giây, đo thêm tối đa tới 60 giây (+3 giây dự phòng)
    private val sessionWaveformCapacity = (MeasurementSessionRules.MAX_RECORDING_SECONDS + 3) * 360
    private val sessionWaveformBuffer = FloatArray(sessionWaveformCapacity)
    /** true ở mẫu ghi lúc ngón tay hở khỏi phím; bản đồ nhiễu coi các đoạn này là không sạch */
    private val sessionLeadOffMask = BooleanArray(sessionWaveformCapacity)
    private var sessionWaveformSize = 0
    /** Chỉ số mẫu 360 Hz (tính từ reset) của phần tử đầu tiên trong sessionWaveformBuffer */
    private var sessionWaveformStartSample = 0L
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

    private var isLeadOff = false
    /** Dòng nhịp vừa bị ngắt quãng: khoảng R-R kế tiếp không đáng tin nên không ghi nhận */
    private var isRhythmInterrupted = false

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

    // Bộ phát hiện R-Peak Pan-Tompkins tại 360 Hz (tổng trượt O(1) của bình phương đạo hàm)
    private val energyRing = FloatArray(ENERGY_WINDOW)
    private var energyWritePos = 0
    private var runningEnergySum = 0.0
    private var totalSamples360Hz = 0L
    /** Vị trí đỉnh R gần nhất, tính theo số mẫu 360 Hz từ lúc reset; -1 nếu chưa có */
    private var lastPeakSampleIndex = -1L
    private var lastPeakSlope = 0.0f

    /** Mức năng lượng của các QRS gần đây (lấy trung vị nên một cú nhiễu không kéo lệch ngưỡng) */
    private val recentQrsEnergies = ArrayDeque<Float>(8)
    private var signalEnergyLevel = 0.0f
    /** Đỉnh năng lượng của các phức bộ bị loại (sóng T, nhiễu ngắn) */
    private var noiseEnergyLevel = 0.0f
    /** Trung vị năng lượng 3 giây gần nhất: gần 0 khi sóng sạch, cao khi run cơ kéo dài */
    private var backgroundEnergyLevel = 0.0f
    private val recentPeakIsNegative = ArrayDeque<Boolean>(8)
    /** Vị trí các đỉnh R vừa nhận (mẫu 360 Hz tính từ đầu), để xét nhiễu lúc chờ ổn định theo biên độ QRS thật */
    private val recentPeaks = ArrayDeque<Long>(8)
    private var isDetectorTrained = false
    private var nextDetectorSample = 0L
    private var lastLearnSample = 0L
    /** Bộ dò chỉ học từ mẫu này trở đi, để nhiễu chạm tay trước phiên không đẩy lệch ngưỡng */
    private var detectorStartSample = 0L

    // Phức bộ đang vượt ngưỡng, chờ năng lượng hạ xuống mới chốt để đỉnh R không bị lấy sớm
    private var isInsideComplex = false
    private var complexStart = 0L
    private var complexMaxIndex = 0L
    private var complexMaxEnergy = 0.0f
    private var currentBpm = 0
    private val rrIntervals = ArrayDeque<Long>(8)

    // Bộ lưu vết các khoảng RR trong toàn bộ phiên đo 30s để tính HRV (RMSSD, SDNN, Stress)
    private val sessionRrIntervals = ArrayList<RrInterval>()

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

    // Bộ đệm vòng nguyên thủy (Primitive Ring Buffer) lưu lịch sử 4 giây để trích xuất beat quanh đỉnh R mà không tốn CPU dịch mảng
    private val historyCapacity = 1440
    private val sampleHistory = FloatArray(historyCapacity)
    private val energyHistory = FloatArray(historyCapacity)
    private var historySize = 0
    private val pendingPeaks = ArrayDeque<Long>(4)
    private var isSignalQualityGood = true

    /** Chỉ số mẫu cũ nhất còn trong lịch sử (tính theo số mẫu 360 Hz từ lúc reset) */
    private val oldestHistorySample: Long get() = totalSamples360Hz - historySize

    private fun physicalIndex(sampleIndex: Long): Int = (sampleIndex % historyCapacity).toInt()

    private fun sampleAt(sampleIndex: Long): Float =
        sampleHistory[physicalIndex(sampleIndex.coerceIn(oldestHistorySample, totalSamples360Hz - 1))]

    private fun energyAt(sampleIndex: Long): Float =
        energyHistory[physicalIndex(sampleIndex.coerceIn(oldestHistorySample, totalSamples360Hz - 1))]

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
        isLeadOff = false
        isRhythmInterrupted = false

        displayRing.fill(0.0f)
        displayWritePos = 0
        displaySize = 0

        energyRing.fill(0.0f)
        energyWritePos = 0
        runningEnergySum = 0.0
        totalSamples360Hz = 0L
        nextDetectorSample = 0L
        lastLearnSample = 0L
        resetMeasurements()

        prevRawSampleForSqi = 0.0f
        flatlineSampleCounter = 0
        isFlatlineDetected = false
        detectorStartSample = 0L

        envelopeMin = -0.25f
        envelopeMax = 0.45f
        rawEnvelopeMin = 0.0f
        rawEnvelopeMax = 0.0f
        sampleHistory.fill(0.0f)
        energyHistory.fill(0.0f)
        historySize = 0
        pendingPeaks.clear()
        isSignalQualityGood = true
        sessionWaveformSize = 0
        sessionWaveformStartSample = 0L
        isRecordingSessionWaveform = false
    }

    /** Quên mọi thứ bộ dò nhịp và bộ chấm chất lượng đã học; bộ lọc và lịch sử sóng giữ nguyên */
    private fun resetMeasurements() {
        lastPeakSampleIndex = -1L
        lastPeakSlope = 0.0f
        recentQrsEnergies.clear()
        recentPeakIsNegative.clear()
        recentPeaks.clear()
        signalEnergyLevel = 0.0f
        noiseEnergyLevel = 0.0f
        backgroundEnergyLevel = 0.0f
        isDetectorTrained = false
        isInsideComplex = false
        isRhythmInterrupted = false
        pendingPeaks.clear()
        currentBpm = 0
        rrIntervals.clear()
        sessionRrIntervals.clear()

        motionSpikeCounter = 0
        sqiSampleCounter = 0
        currentSqiScore = 95
        isMotionArtifact = false
        noisySegmentsCount = 0
        totalCheckedSegments = 0
    }

    /**
     * Nạp 1 mẫu ECG thô từ cảm biến BioActive Samsung ở tần số 500 Hz.
     * Tự động nội suy thời gian thực thành dòng dữ liệu chuẩn 360 Hz.
     * Trả về true nếu có ít nhất 1 mẫu 360 Hz vừa được sinh ra.
     */
    @Synchronized
    fun processSample(rawSample: Float): Boolean {
        // Cảm biến BioActive Samsung trả về đơn vị mV. Coerce để bảo vệ chống nhiễu ESD
        val scaledMv = rawSample.coerceIn(-250.0f, 250.0f)
        if (isLeadOff) {
            // Vừa chạm lại: khởi tạo lại mức DC và bộ lọc để cú nhảy điện cực không bị nhận thành QRS
            isLeadOff = false
            hasDcInitialized = false
            currRawSample = scaledMv
            prevRawSampleForSqi = scaledMv
        }
        return feedSample(scaledMv)
    }

    private fun feedSample(sampleMv: Float): Boolean {
        prevRawSample = currRawSample
        currRawSample = sampleMv
        resampleAcc += 360
        var hasNewSample = false

        while (resampleAcc >= 500) {
            resampleAcc -= 500
            val frac = (360.0f - resampleAcc) / 360.0f
            val resampledMv = prevRawSample + frac * (currRawSample - prevRawSample)
            process360HzSample(resampledMv)
            hasNewSample = true
        }

        return hasNewSample
    }

    /**
     * Mẫu cảm biến gửi khi ngón tay hở khỏi phím. Không có ECG nhưng vẫn phải tính thời gian, nếu không các nhịp
     * trước và sau chỗ hở bị nối sát nhau và sinh khoảng R-R giả.
     */
    @Synchronized
    fun processLeadOffSample() {
        if (!isLeadOff) {
            isLeadOff = true
            isRhythmInterrupted = true
            isInsideComplex = false
            // Nhịp sát chỗ hở chưa đủ 306 ms sau đỉnh R thì bỏ, không đưa nửa nhịp vào model
            pendingPeaks.clear()
        }
        feedSample(dcOffset)
    }

    /**
     * Xử lý 1 mẫu đã ở tần số 360 Hz:
     * DC Blocker -> Notch 50 Hz -> Butterworth 0.5-45 Hz -> Pan-Tompkins -> Segmentation
     */
    private fun process360HzSample(sampleMv: Float) {
        val sampleIndex = totalSamples360Hz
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

        // 4. Lưu mẫu vào bộ đệm hiển thị đồ thị và lịch sử (Ring buffer nguyên thủy O(1)).
        // Lúc hở điện cực không vẽ: đồ thị dừng lại rồi chạy tiếp khi chạm lại, thay vì hiện một đoạn đi ngang.
        if (!isLeadOff) {
            displayRing[displayWritePos] = filteredMv
            displayWritePos = (displayWritePos + 1) % displayCapacity
            if (displaySize < displayCapacity) displaySize++
        }

        if (isRecordingSessionWaveform && sessionWaveformSize < sessionWaveformCapacity) {
            // Lưu nguyên biên độ mV; việc co giãn để vẽ là của phía hiển thị
            sessionLeadOffMask[sessionWaveformSize] = isLeadOff
            sessionWaveformBuffer[sessionWaveformSize++] = filteredMv
        }

        val historyPos = physicalIndex(sampleIndex)
        sampleHistory[historyPos] = filteredMv
        if (historySize < historyCapacity) historySize++
        totalSamples360Hz++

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
        if (startupSamples >= 80 && !isLeadOff) {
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

        // 6. Năng lượng đạo hàm Pan-Tompkins trên sóng làm mượt 25 ms, bình phương, trung bình trượt 100 ms.
        // Bỏ qua 120 mẫu đầu (~0.33s) để bộ lọc ổn định sau khi tiếp xúc.
        val deriv = if (startupSamples >= 120) smoothedDerivative(sampleIndex) else 0.0f
        val energy = deriv * deriv
        runningEnergySum += energy.toDouble() - energyRing[energyWritePos]
        energyRing[energyWritePos] = energy
        energyWritePos = (energyWritePos + 1) % ENERGY_WINDOW
        energyHistory[historyPos] = (runningEnergySum / ENERGY_WINDOW).toFloat().coerceAtLeast(0.0f)

        // 7. Phát hiện đỉnh QRS
        runQrsDetector()

        // 8. Khi đã có đủ POST_R_SAMPLES (110 mẫu ~306 ms) sau đỉnh R, trích xuất beat 200 điểm [R-90, R+110)
        while (pendingPeaks.isNotEmpty() && totalSamples360Hz - 1 - pendingPeaks.first() >= POST_R_SAMPLES) {
            segmentBeatAroundPeak(pendingPeaks.removeFirst())
        }
    }

    private fun smoothedDerivative(n: Long): Float {
        var sum = 0.0f
        for (q in 0 until DERIVATIVE_SMOOTHING) sum += sampleAt(n - q) - sampleAt(n - q - DERIVATIVE_LAG)
        return sum / DERIVATIVE_SMOOTHING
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
     * Bộ dò QRS kiểu Pan-Tompkins với ngưỡng hoàn toàn thích nghi theo biên độ của người đo:
     * 1. Học mức năng lượng QRS trong 3 giây đầu rồi quét lại chính 3 giây đó, không bỏ nhịp.
     * 2. Phức bộ vượt ngưỡng chỉ được chốt khi năng lượng đã hạ, sau đó mới tìm đỉnh R.
     * 3. Trong 403 ms sau một QRS, phức bộ có độ dốc dưới 40% QRS trước là sóng T.
     * 4. Run cơ kéo dài thì nâng ngưỡng theo mức năng lượng nền.
     * 5. Quá lâu không có nhịp thì quét ngược với ngưỡng thấp hơn; quá 2,5 giây thì học lại từ đầu.
     */
    private fun runQrsDetector() {
        val newest = totalSamples360Hz - 1
        if (!isDetectorTrained) {
            if (newest - detectorStartSample < LEARNING_SAMPLES) return
            learnEnergyLevels(newest)
            isDetectorTrained = true
            nextDetectorSample = (newest - LEARNING_SAMPLES).coerceAtLeast(oldestHistorySample)
        }
        while (nextDetectorSample <= newest) {
            stepQrsDetector(nextDetectorSample)
            nextDetectorSample++
        }
    }

    private fun detectionThreshold(): Float {
        val floor = min(max(noiseEnergyLevel, backgroundEnergyLevel), 0.5f * signalEnergyLevel)
        val fraction = if (signalEnergyLevel > 0f) {
            (THRESHOLD_FRACTION + NOISE_THRESHOLD_GAIN * backgroundEnergyLevel / signalEnergyLevel).coerceAtMost(MAX_THRESHOLD_FRACTION)
        } else {
            THRESHOLD_FRACTION
        }
        return floor + fraction * (signalEnergyLevel - floor)
    }

    private fun updateBackgroundEnergy(n: Long) {
        val from = max(n - LEARNING_SAMPLES + 1, oldestHistorySample)
        val energies = FloatArray(((n - from) / 4 + 1).toInt()) { energyAt(from + it * 4L) }
        energies.sort()
        backgroundEnergyLevel = energies[energies.size / 2]
    }

    /** Lấy đỉnh năng lượng của từng nửa giây trong 3 giây gần nhất; giá trị lớn thứ hai bền với một cú nhiễu đơn lẻ. */
    private fun learnEnergyLevels(newest: Long) {
        val windowMaxima = FloatArray(LEARNING_SAMPLES / 180)
        for (w in windowMaxima.indices) {
            val from = newest - LEARNING_SAMPLES + 1 + w * 180L
            for (i in from until from + 180L) {
                windowMaxima[w] = max(windowMaxima[w], energyAt(i))
            }
        }
        windowMaxima.sort()
        recentQrsEnergies.clear()
        signalEnergyLevel = windowMaxima[windowMaxima.size - 2]
        noiseEnergyLevel = 0.0f
        updateBackgroundEnergy(newest)
        lastLearnSample = newest
    }

    private fun stepQrsDetector(n: Long) {
        val energy = energyAt(n)
        if (n % 180L == 0L && n > lastLearnSample) updateBackgroundEnergy(n)
        if (isInsideComplex) {
            if (energy > complexMaxEnergy) {
                complexMaxEnergy = energy
                complexMaxIndex = n
            }
            // Cần thêm vài mẫu sau cực đại để vùng tìm đỉnh R có đủ dữ liệu
            val hasDecayed = energy < 0.5f * complexMaxEnergy && n - complexMaxIndex >= 12
            if (hasDecayed || n - complexStart >= 108) {
                isInsideComplex = false
                evaluateComplex(complexMaxIndex, complexMaxEnergy)
            }
            return
        }

        if (energy > detectionThreshold()) {
            isInsideComplex = true
            complexStart = n
            complexMaxIndex = n
            complexMaxEnergy = energy
            return
        }

        val reference = max(lastPeakSampleIndex, lastLearnSample - LEARNING_SAMPLES)
        val sinceReference = n - reference
        if (lastPeakSampleIndex >= 0 && rrIntervals.size >= 3) {
            val typicalRr = medianRecentRrMs() * 0.36
            if (sinceReference > 1.5 * typicalRr && sinceReference % 36L == 0L) searchBackForMissedBeat(n)
        }
        if (n - max(lastPeakSampleIndex, lastLearnSample) >= RELEARN_AFTER_SAMPLES && n - LEARNING_SAMPLES >= oldestHistorySample) {
            learnEnergyLevels(n)
            searchBackForMissedBeat(n)
        }
    }

    /** Nhịp có năng lượng thấp (thường là nhịp thất rộng, dốc thoai thoải) vẫn phải được đếm nếu nằm đúng khoảng trống. */
    private fun searchBackForMissedBeat(n: Long) {
        val from = max(lastPeakSampleIndex + REFRACTORY_SAMPLES + ENERGY_WINDOW / 2, oldestHistorySample + PRE_R_SAMPLES)
        var bestIndex = -1L
        var bestEnergy = 0.5f * detectionThreshold()
        for (i in from..(n - 12)) {
            val e = energyAt(i)
            if (e > bestEnergy) {
                bestEnergy = e
                bestIndex = i
            }
        }
        if (bestIndex >= 0) evaluateComplex(bestIndex, bestEnergy)
    }

    /** Quyết định phức bộ là QRS, sóng T hay nhiễu, rồi cập nhật ngưỡng và chuỗi R-R. */
    private fun evaluateComplex(energyPeakIndex: Long, energyPeak: Float) {
        val center = energyPeakIndex - ENERGY_DELAY
        val from = center - PEAK_SEARCH_RADIUS
        val to = center + PEAK_SEARCH_RADIUS
        // Đường cơ sở lấy cả đoạn 250 ms trước QRS: nếu chỉ lấy trong vùng tìm đỉnh, QRS giãn rộng tự kéo lệch cơ sở của nó
        var sum = 0.0f
        for (i in (center - PRE_R_SAMPLES)..to) sum += sampleAt(i)
        val base = sum / (PRE_R_SAMPLES + PEAK_SEARCH_RADIUS + 1)
        var highestIndex = center
        var lowestIndex = center
        var highest = 0.0f
        var lowest = 0.0f
        var slope = 0.0f
        for (i in from..to) {
            val value = sampleAt(i)
            if (value - base > highest) {
                highest = value - base
                highestIndex = i
            }
            if (value - base < lowest) {
                lowest = value - base
                lowestIndex = i
            }
            slope = max(slope, kotlin.math.abs(value - sampleAt(i - 4)))
        }
        val isMostlyNegative = recentPeakIsNegative.count { it } * 2 > recentPeakIsNegative.size
        val isNegativePeak = if (isMostlyNegative) {
            highest <= PEAK_SWITCH_RATIO * -lowest
        } else {
            -lowest > PEAK_SWITCH_RATIO * highest
        }
        val peakIndex = if (isNegativePeak) lowestIndex else highestIndex
        val deviation = max(highest, -lowest)

        val sinceLast = if (lastPeakSampleIndex >= 0) peakIndex - lastPeakSampleIndex else Long.MAX_VALUE
        if (sinceLast < REFRACTORY_SAMPLES) return
        val isTWave = sinceLast <= T_WAVE_ZONE_SAMPLES && slope < T_WAVE_SLOPE_RATIO * lastPeakSlope
        if (isTWave || deviation < MIN_QRS_DEVIATION_MV) {
            noiseEnergyLevel = 0.875f * noiseEnergyLevel + 0.125f * energyPeak
            return
        }
        if (recentPeakIsNegative.size >= 8) recentPeakIsNegative.removeFirst()
        recentPeakIsNegative.addLast(isNegativePeak)
        acceptPeak(peakIndex, energyPeak, slope)
    }

    private fun acceptPeak(peakIndex: Long, energyPeak: Float, slope: Float) {
        if (lastPeakSampleIndex >= 0 && !isRhythmInterrupted) {
            val interval = ((peakIndex - lastPeakSampleIndex) * 1000.0 / 360.0).toLong()
            // Khoảng RR sinh lý thống nhất: 330 ms (~182 BPM) đến 2000 ms (30 BPM)
            // Không drop các khoảng ngắn đột ngột để bảo toàn PVC/PAC sớm và nhịp AFib nhanh
            if (interval in 330..2000) {
                if (rrIntervals.size >= 8) rrIntervals.removeFirst()
                rrIntervals.addLast(interval)
                sessionRrIntervals.add(RrInterval(sessionPosition(lastPeakSampleIndex), sessionPosition(peakIndex), interval))
                val instantBpm = (60000.0 / medianRecentRrMs()).toInt().coerceIn(30, 185)
                currentBpm = if (currentBpm <= 0) {
                    instantBpm
                } else {
                    (0.70f * currentBpm + 0.30f * instantBpm).toInt().coerceIn(30, 185)
                }
            }
        }

        if (recentQrsEnergies.size >= 8) recentQrsEnergies.removeFirst()
        recentQrsEnergies.addLast(energyPeak)
        val sortedEnergies = recentQrsEnergies.sorted()
        // Khi mới có ít nhịp, giữ mức đã học làm một phiếu để nhịp đầu tiên không quyết định một mình
        signalEnergyLevel = if (recentQrsEnergies.size < 4) {
            (sortedEnergies + signalEnergyLevel).sorted()[(recentQrsEnergies.size + 1) / 2]
        } else {
            sortedEnergies[sortedEnergies.size / 2]
        }

        isRhythmInterrupted = false
        lastPeakSampleIndex = peakIndex
        lastPeakSlope = slope
        pendingPeaks.addLast(peakIndex)
        if (recentPeaks.size >= 8) recentPeaks.removeFirst()
        recentPeaks.addLast(peakIndex)
        flatlineSampleCounter = 0
        isFlatlineDetected = false
    }

    /** Vị trí tính từ đầu phiên đo, dùng chung cho nhịp đã cắt và khoảng R-R */
    private fun sessionPosition(sampleIndex: Long) = (sampleIndex - sessionWaveformStartSample).toInt().coerceAtLeast(0)

    private fun medianRecentRrMs(): Long {
        val sorted = rrIntervals.sorted()
        return sorted[sorted.size / 2]
    }

    /**
     * Phân đoạn nhịp tim quanh đỉnh QRS (R-Peak Aligned Beat Segmentation):
     * - Cửa sổ cố định [R - 90, R + 110) = 200 mẫu, đỉnh R luôn nằm tại index 90
     *   (KHỚP với ai_pipeline/build_aami_interpatient_dataset.py: half_pre = 90, half_post = 110).
     * - Nếu thiếu mẫu ở biên (đầu phiên đo / nhịp kế tiếp tới sớm) -> lặp lại mẫu biên (edge padding)
     *   thay vì đệm 0, tránh tạo bước nhảy giả sau chuẩn hóa Min-Max.
     * - GIỮ NGUYÊN chiều sóng: dữ liệu huấn luyện không đảo cực, mà nhịp thất hướng xuống là dấu hiệu quan trọng.
     * - Chuẩn hóa [0.0, 1.0] thành tensor 200 điểm chuẩn 1D-CNN.
     */
    private fun segmentBeatAroundPeak(peakIndex: Long) {
        val rawSegment = FloatArray(windowSize)
        for (i in 0 until windowSize) {
            rawSegment[i] = sampleAt(peakIndex - PRE_R_SAMPLES + i)
        }

        var minVal = Float.MAX_VALUE
        // Lưu ý: Float.MIN_VALUE là số DƯƠNG nhỏ nhất (1.4e-45), không dùng làm giá trị khởi tạo cho max
        var maxVal = -Float.MAX_VALUE
        for (v in rawSegment) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }

        val span = maxVal - minVal

        // 1. SQI: Kiểm tra biên độ sinh lý [0.03 mV .. 12.0 mV]
        if (span < 0.03f || span > 12.0f) {
            isSignalQualityGood = false
            return
        }

        // 2. Chuẩn hóa Min-Max [0.0, 1.0] thành tensor 200 điểm chuẩn 1D-CNN (y hệt pipeline huấn luyện)
        val beat200 = FloatArray(windowSize) { ((rawSegment[it] - minVal) / span).coerceIn(0.0f, 1.0f) }

        isSignalQualityGood = true

        // Kích hoạt callback đẩy nhịp trực tiếp sang HeartRateSensorManager với vị trí đỉnh R thực
        val peakPos = sessionPosition(peakIndex)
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
        val validIntervals = sessionRrIntervals.map { it.ms }.filter { it in 330..2000 }
        if (validIntervals.isEmpty()) {
            return if (currentBpm in 30..185) currentBpm else 0
        }
        val sorted = validIntervals.sorted()
        val median = sorted[sorted.size / 2].toDouble()
        val clean = validIntervals.filter { 
            val ratio = it.toDouble() / median
            ratio in 0.70..1.30 
        }.ifEmpty { validIntervals }
        val meanRr = clean.average()
        return if (meanRr > 0) {
            (60000.0 / meanRr).toInt().coerceIn(30, 185)
        } else {
            if (currentBpm in 30..185) currentBpm else 0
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

    @Synchronized
    fun isSignalQualityGood(): Boolean = isSignalQualityGood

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
        val validIntervals = sessionRrIntervals.map { it.ms }.filter { it in 330..2000 }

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

    @Synchronized
    fun getSessionRr(): List<RrInterval> = ArrayList(sessionRrIntervals)

    @Synchronized
    fun getSessionRrIntervals(): List<Long> = sessionRrIntervals.map { it.ms }

    /**
     * Kiểm tra có đang bị hiện tượng đồ thị thẳng / phẳng lì (Flatline do đeo lỏng / da khô) hay không
     */
    @Synchronized
    fun isFlatlineDetected(): Boolean = isFlatlineDetected

    /**
     * Bắt đầu phiên đo từ mẫu kế tiếp. Bộ lọc chạy tiếp để sóng không bị giật lại từ đầu, còn bộ dò nhịp và điểm chất lượng
     * bắt đầu mới, nên những gì xảy ra lúc chờ ổn định không ảnh hưởng tới kết quả.
     */
    @Synchronized
    fun startSessionWaveformRecording() {
        resetMeasurements()
        detectorStartSample = totalSamples360Hz
        sessionWaveformSize = 0
        sessionWaveformStartSample = totalSamples360Hz
        isRecordingSessionWaveform = true
    }

    /** Đường nền đã yên đủ để bắt đầu đếm 30 giây hay chưa */
    @Synchronized
    fun isBaselineCalm(): Boolean {
        if (historySize < SignalStability.CALM_WINDOW_SAMPLES) return false
        val from = totalSamples360Hz - SignalStability.CALM_WINDOW_SAMPLES
        return SignalStability.isCalm(FloatArray(SignalStability.CALM_WINDOW_SAMPLES) { sampleAt(from + it) })
    }

    /** Xét 2 giây sóng gần nhất lúc chờ ổn định: trôi nền, run cơ và mức nhiễu; null khi chưa đủ 2,6 giây sóng hoặc chưa có nhịp để so */
    @Synchronized
    fun settlingSignalCheck(): SignalCheck? {
        if (historySize < SignalStability.CALM_WINDOW_SAMPLES) return null
        val from = totalSamples360Hz - SignalStability.CALM_WINDOW_SAMPLES
        return SignalStability.settlingCheck(
            FloatArray(SignalStability.CALM_WINDOW_SAMPLES) { sampleAt(from + it) },
            recentPeaks.filter { it >= from }.map { (it - from).toInt() }
        )
    }

    /**
     * Tìm các đoạn trôi nền trong phiên và bỏ mọi khoảng R-R chạm vào đó, để nhịp tim, HRV và rung nhĩ chỉ tính trên sóng sạch.
     *
     * @param peaks vị trí đỉnh R của các nhịp đã cắt trong phiên
     */
    @Synchronized
    fun excludeNoisyStretches(peaks: List<Int>): NoiseMap {
        val noise = SignalStability.noiseMap(sessionWaveformBuffer.copyOf(sessionWaveformSize), peaks, sessionLeadOffMask.copyOf(sessionWaveformSize))
        sessionRrIntervals.removeAll { !noise.isCleanBetween(it.fromPeak, it.toPeak) }
        return noise
    }

    /** Bản đồ nhiễu của phần phiên đã ghi, không đụng tới chuỗi R-R; dùng trong lúc đo để nhắc người đo và quyết định đo thêm */
    @Synchronized
    fun sessionNoiseMap(peaks: List<Int>): NoiseMap =
        SignalStability.noiseMap(sessionWaveformBuffer.copyOf(sessionWaveformSize), peaks, sessionLeadOffMask.copyOf(sessionWaveformSize))

    /** Loại nhiễu chiếm 2 giây gần nhất của phiên */
    @Synchronized
    fun recentSignalProblem(peaks: List<Int>): SignalProblem = sessionNoiseMap(peaks).recentProblem(RECENT_PROBLEM_SECONDS)

    @Synchronized
    fun stopSessionWaveformRecording() {
        isRecordingSessionWaveform = false
    }

    /** Sóng toàn phiên đơn vị mV, không cắt đỉnh. */
    @Synchronized
    fun getSessionWaveformDownsampled(step: Int = 2): FloatArray {
        val size = sessionWaveformSize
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
    fun getSessionWaveformSize(): Int = sessionWaveformSize

    @Synchronized
    fun resetFlatline() {
        flatlineSampleCounter = 0
        isFlatlineDetected = false
    }
}
