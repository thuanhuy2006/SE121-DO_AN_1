package com.example.doan1.sensor

/**
 * Bộ xử lý tín hiệu ECG thời gian thực cho Galaxy Watch (Wear OS)
 *
 * Quy trình xử lý theo chuẩn GEMINI.md:
 * Raw ECG Stream (500 Hz) -> Butterworth Bandpass Filter (0.5 - 45 Hz)
 *                         -> Downsample 4x (125 Hz)
 *                         -> Min-Max Normalize [0.0, 1.0]
 *                         -> Window (187 points) cho TFLite 1D-CNN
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

    // Đơn giản hóa bộ phát hiện R-Peak để tính BPM
    private var lastPeakTimeMs = 0L
    private var currentBpm = 0
    private val rrIntervals = ArrayDeque<Long>(5)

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
        repeat(windowSize) { windowBuffer.add(0.5f) }
        lastPeakTimeMs = 0L
        currentBpm = 0
        rrIntervals.clear()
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

        // 3. Đưa mẫu vào bộ đệm cửa sổ
        if (windowBuffer.size >= windowSize) {
            windowBuffer.removeFirst()
        }
        windowBuffer.addLast(filteredMv)

        // 4. Phát hiện đỉnh R đơn giản để ước tính nhịp tim BPM
        detectPeak(filteredMv, timestampMs)
        return true
    }

    private fun detectPeak(filteredMv: Float, timestampMs: Long) {
        // Ngưỡng phát hiện sóng R (mV) sau lọc
        if (filteredMv > 0.4f && (timestampMs - lastPeakTimeMs) > 300L) { // Max 200 BPM (>=300ms)
            if (lastPeakTimeMs > 0L) {
                val interval = timestampMs - lastPeakTimeMs
                if (interval in 300..1800) { // Hợp lệ cho dải 33 - 200 BPM
                    if (rrIntervals.size >= 5) rrIntervals.removeFirst()
                    rrIntervals.addLast(interval)
                    val avgInterval = rrIntervals.average()
                    if (avgInterval > 0) {
                        currentBpm = (60000.0 / avgInterval).toInt().coerceIn(40, 180)
                    }
                }
            }
            lastPeakTimeMs = timestampMs
        }
    }

    /**
     * Lấy nhịp tim ước tính từ sóng R-R
     */
    @Synchronized
    fun getEstimatedBpm(): Int = currentBpm

    /**
     * Lấy danh sách điểm sóng chuẩn hóa về [0.0, 1.0] để vẽ đồ thị UI
     */
    @Synchronized
    fun getDisplayPoints(): List<Float> {
        val points = windowBuffer.toList()
        return normalize(points)
    }

    /**
     * Lấy mảng 187 điểm chuẩn hóa cho TFLite Model
     * Nếu tín hiệu quá phẳng (biên độ < 0.05 mV), trả về null
     */
    @Synchronized
    fun getModelInputWindow(): FloatArray? {
        val points = windowBuffer.toList()
        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE
        for (p in points) {
            if (p < minVal) minVal = p
            if (p > maxVal) maxVal = p
        }
        val range = maxVal - minVal
        if (range < 0.05f) {
            return null
        }
        val normalized = FloatArray(windowSize)
        for (i in 0 until windowSize) {
            normalized[i] = ((points[i] - minVal) / range).coerceIn(0.0f, 1.0f)
        }
        return normalized
    }

    private fun normalize(points: List<Float>): List<Float> {
        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE
        for (p in points) {
            if (p < minVal) minVal = p
            if (p > maxVal) maxVal = p
        }
        val range = maxVal - minVal
        if (range < 0.0001f) {
            return List(points.size) { 0.5f }
        }
        return points.map { ((it - minVal) / range).coerceIn(0.05f, 0.95f) }
    }
}
