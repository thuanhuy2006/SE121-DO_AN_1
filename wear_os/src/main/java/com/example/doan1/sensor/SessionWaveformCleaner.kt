package com.example.doan1.sensor

/**
 * Làm sạch sóng đã qua bộ lọc thời gian thực, khi đã có sẵn cả đoạn (đồ thị, bản đồ nhiễu, nhịp đưa vào model cuối phiên).
 *
 * Bộ lọc thời gian thực chỉ chặn hẹp quanh đúng 50 Hz. Điện lưới thật ở 50,1-50,25 Hz và có khi cao hơn cả QRS, nên phần lọt
 * qua đủ lớn để bị tính là run tay. Ở đây có thể lọc xuôi rồi ngược (không lệch pha, đỉnh R đứng nguyên chỗ) nên lọc rộng hơn được.
 *
 * Chọn trên DS1 ghép nhiễu thật của đồng hồ, kiểm định chéo theo bệnh nhân: sóng sạch mỗi phiên tăng, tỉ lệ báo nhầm nhịp thất
 * không tăng. Hệ số và thứ tự bước PHẢI khớp clean_session_waveform trong ai_pipeline/preprocess.py.
 */
object SessionWaveformCleaner {
    // Notch 50 Hz, Q = 4, Fs = 360 Hz (b2 = b0, a1 = b1)
    private const val NOTCH_B0 = 0.90129243f
    private const val NOTCH_B1 = -1.15867921f
    private const val NOTCH_A2 = 0.80258485f
    // Butterworth thông thấp 40 Hz, bậc 2, Fs = 360 Hz (b2 = b0)
    private const val LOWPASS_B0 = 0.08042366f
    private const val LOWPASS_B1 = 0.16084732f
    private const val LOWPASS_A1 = -1.05332992f
    private const val LOWPASS_A2 = 0.37502456f
    /** Nối dài mỗi đầu bằng ảnh đối xứng qua mẫu ở mép, để bộ lọc không giật ở hai đầu đoạn sóng */
    private const val EDGE_SAMPLES = 300

    /** Khử điện lưới và nhiễu nhanh hơn 40 Hz; đường nền giữ nguyên để còn đo được độ trôi */
    fun denoise(waveform: FloatArray): FloatArray {
        if (waveform.size < 2) return waveform.copyOf()
        val edge = minOf(EDGE_SAMPLES, waveform.size - 1)
        val last = waveform.size - 1
        val extended = FloatArray(waveform.size + 2 * edge) { i ->
            when (val k = i - edge) {
                in waveform.indices -> waveform[k]
                else -> if (k < 0) 2 * waveform[0] - waveform[-k] else 2 * waveform[last] - waveform[2 * last - k]
            }
        }
        filterBothWays(extended, NOTCH_B0, NOTCH_B1, NOTCH_B0, NOTCH_B1, NOTCH_A2)
        filterBothWays(extended, LOWPASS_B0, LOWPASS_B1, LOWPASS_B0, LOWPASS_A1, LOWPASS_A2)
        return extended.copyOfRange(edge, edge + waveform.size)
    }

    /** Trừ đường nền (trung vị trượt 600 ms, cùng đường nền dùng để đo độ trôi) */
    fun removeBaseline(waveform: FloatArray): FloatArray {
        if (waveform.isEmpty()) return waveform
        val baseline = SignalStability.baselineOf(waveform)
        return FloatArray(waveform.size) { waveform[it] - SignalStability.baselineAt(baseline, it) }
    }

    fun clean(waveform: FloatArray): FloatArray = removeBaseline(denoise(waveform))

    private fun filterBothWays(x: FloatArray, b0: Float, b1: Float, b2: Float, a1: Float, a2: Float) {
        filterInPlace(x, b0, b1, b2, a1, a2)
        x.reverse()
        filterInPlace(x, b0, b1, b2, a1, a2)
        x.reverse()
    }

    /** Biquad có độ lợi 1 ở tần số 0, bắt đầu từ trạng thái đã ổn định ở mẫu đầu nên không có quá độ */
    private fun filterInPlace(x: FloatArray, b0: Float, b1: Float, b2: Float, a1: Float, a2: Float) {
        var z1 = (1f - b0) * x[0]
        var z2 = (b2 - a2) * x[0]
        for (i in x.indices) {
            val input = x[i]
            val output = b0 * input + z1
            z1 = b1 * input - a1 * output + z2
            z2 = b2 * input - a2 * output
            x[i] = output
        }
    }
}
