"""
watch_rpeak.py
--------------
Bản Python của bộ phát hiện đỉnh R chạy trên Galaxy Watch
(wear_os/.../sensor/EcgSignalProcessor.kt: process360HzSample + detectRPeakPanTompkins).

Mục đích: train lại model AFib trên đúng chuỗi R-R mà đồng hồ sẽ tạo ra (có thể sót hoặc
thừa nhịp), thay vì đỉnh R chuẩn do chuyên gia chú thích trong AFDB / MIT-BIH.

Chuỗi xử lý (giữ đồng bộ với Kotlin, mọi hằng số lấy nguyên từ file .kt):
  tín hiệu mV ở 360 Hz -> DC blocker thích nghi -> kẹp ±2.5 mV -> notch 50 Hz
  -> Butterworth 0.5-45 Hz (2 section SOS, DF-II transposed)
  -> năng lượng đạo hàm 4 mẫu, trung bình trượt 16 mẫu
  -> ngưỡng thích nghi + thời kỳ trơ 80 mẫu + vùng sóng T 80..165 mẫu
  -> khoảng RR chấp nhận trong [330, 2000] ms (giống sessionRrIntervals)

Khác biệt đã biết so với đồng hồ:
  - Đồng hồ nhận 500 Hz và nội suy tuyến tính xuống 360 Hz; ở đây tín hiệu được resample
    thẳng từ tần số gốc của bản ghi (250 Hz AFDB, 360 Hz MIT-BIH) lên 360 Hz.
  - Đồng hồ dùng Float32; ở đây dùng float64. Sai khác số học rất nhỏ.

Có numba (pip install numba) thì vòng lặp được biên dịch, nhanh hơn ~100 lần.
"""

import numpy as np
from scipy.signal import resample_poly
from math import gcd

WATCH_FS = 360

try:
    from numba import njit
except ImportError:  # chạy được nhưng chậm
    def njit(*args, **kwargs):
        if args and callable(args[0]):
            return args[0]
        return lambda f: f


@njit(cache=True)
def _detect_core(x):
    """x: tín hiệu mV ở 360 Hz (float64). Trả về (filtered, peaks_1based, rr_ms_accepted, n_peaks, n_rr)."""
    n = x.shape[0]
    filtered = np.zeros(n)
    peaks = np.zeros(n // 80 + 2, dtype=np.int64)
    rr_out = np.zeros(n // 80 + 2)
    n_peaks = 0
    n_rr = 0

    # Hệ số lọc (khớp EcgSignalProcessor.kt)
    b0n, b1n, b2n, a1n, a2n = 0.94823069, -1.21902188, 0.94823069, -1.21902188, 0.89646139
    b00, b10, b20, a10, a20 = 0.09586325, 0.19172650, 0.09586325, -0.95546650, 0.34142599
    b01, b11, b21, a11, a21 = 1.0, -2.0, 1.0, -1.98766278, 0.98774006
    z1n = z2n = z10 = z20 = z11 = z21 = 0.0

    dc = 0.0
    dc_init = False
    startup = 0

    pf1 = pf2 = pf3 = pf4 = 0.0
    ering = np.zeros(16)
    epos = 0
    ecount = 0
    esum = 0.0
    peak_e = 0.015
    noise_e = 0.001
    last_peak = 0  # 1-based, 0 = chưa có
    last_dev = 0.15
    history_size = 0

    for i in range(n):
        total = i + 1
        s = x[i]
        if not dc_init:
            dc = s
            dc_init = True
            startup = 0
            z1n = z2n = z10 = z20 = z11 = z21 = 0.0
        else:
            err = s - dc
            if abs(err) > 2.0:
                adapt = 0.08
            elif startup < 200:
                adapt = 0.04
            else:
                adapt = 0.001
            dc += err * adapt
            if startup < 200:
                startup += 1
        ac = s - dc
        if ac > 2.5:
            ac = 2.5
        elif ac < -2.5:
            ac = -2.5

        yn = b0n * ac + z1n
        z1n = b1n * ac - a1n * yn + z2n
        z2n = b2n * ac - a2n * yn

        y0 = b00 * yn + z10
        z10 = b10 * yn - a10 * y0 + z20
        z20 = b20 * yn - a20 * y0

        f = b01 * y0 + z11
        z11 = b11 * y0 - a11 * f + z21
        z21 = b21 * y0 - a21 * f
        filtered[i] = f
        if history_size < 600:
            history_size += 1

        deriv = f - pf4
        energy = deriv * deriv
        if ecount == 16:
            esum -= ering[epos]
        else:
            ecount += 1
        ering[epos] = energy
        esum += energy
        epos = (epos + 1) & 15
        mwi = esum / ecount
        if mwi < 0.0:
            mwi = 0.0

        if startup >= 120:
            cm = mwi
            if cm > 0.06:
                cm = 0.06
            ethr = noise_e + 0.40 * (peak_e - noise_e)
            if ethr < 0.0010:
                ethr = 0.0010
            since = total - last_peak if last_peak > 0 else 180
            since_ms = since * 1000.0 / 360.0
            if since >= 80:
                twave = 80 <= since <= 165
                if twave:
                    thr = noise_e + 0.80 * (peak_e - noise_e)
                    mindev = max(0.22, last_dev * 0.75)
                else:
                    thr = ethr
                    mindev = max(0.18, last_dev * 0.50)

                if mwi > thr:
                    # cửa sổ 36 mẫu cuối cùng trong lịch sử (bao gồm mẫu hiện tại)
                    hs = history_size
                    s_start = hs - 36 if hs - 36 > 0 else 0
                    s_end = hs - 1
                    if s_start < s_end:
                        off = i - s_end  # chỉ số tuyệt đối = off + chỉ số lịch sử
                        acc = 0.0
                        for k in range(s_start, s_end + 1):
                            acc += filtered[off + k]
                        base = acc / (s_end - s_start + 1)
                        best = s_end
                        maxdev = 0.0
                        for k in range(s_start, s_end + 1):
                            d = abs(filtered[off + k] - base)
                            if d > maxdev:
                                maxdev = d
                                best = k
                        if maxdev >= mindev:
                            peak_offset = s_end - best
                            if peak_offset < 0:
                                peak_offset = 0
                            cand = total - peak_offset
                            actual = cand - last_peak if last_peak > 0 else 180
                            if not (last_peak > 0 and actual < 80):
                                if last_peak > 0:
                                    interval = int(actual * 1000.0 / 360.0)
                                    if 330 <= interval <= 2000:
                                        rr_out[n_rr] = interval
                                        n_rr += 1
                                pe = peak_e * 0.85 + cm * 0.15
                                peak_e = min(max(pe, 0.008), 0.06)
                                ld = last_dev * 0.80 + maxdev * 0.20
                                last_dev = min(max(ld, 0.08), 0.60)
                                last_peak = cand
                                peaks[n_peaks] = cand
                                n_peaks += 1
                        else:
                            max_noise = min(0.008, peak_e * 0.45)
                            ne = noise_e * 0.99 + cm * 0.01
                            noise_e = min(max(ne, 0.0005), max_noise)
                else:
                    max_noise = min(0.008, peak_e * 0.45)
                    ne = noise_e * 0.995 + cm * 0.005
                    noise_e = min(max(ne, 0.0005), max_noise)
                    if since_ms > 2200.0:
                        peak_e = max(0.005, peak_e * 0.98)

        pf4 = pf3
        pf3 = pf2
        pf2 = pf1
        pf1 = f

    return filtered, peaks, rr_out, n_peaks, n_rr


def resample_to_watch(signal_mv, fs):
    """Đưa tín hiệu về 360 Hz như đồng hồ."""
    x = np.asarray(signal_mv, dtype=np.float64)
    x = np.nan_to_num(x, nan=0.0)
    fs_i = int(round(fs))
    if fs_i == WATCH_FS:
        return x
    g = gcd(WATCH_FS, fs_i)
    return resample_poly(x, WATCH_FS // g, fs_i // g)


def detect_session(signal_mv_360):
    """
    Chạy bộ phát hiện như MỘT phiên đo mới trên đồng hồ (trạng thái khởi tạo lại từ đầu).
    Trả về (peaks_0based, rr_ms) ở 360 Hz; rr_ms chỉ gồm các khoảng được đồng hồ chấp nhận.
    """
    x = np.ascontiguousarray(signal_mv_360, dtype=np.float64)
    if x.shape[0] < 200:
        return np.zeros(0, dtype=np.int64), np.zeros(0)
    _, peaks, rr, n_peaks, n_rr = _detect_core(x)
    # đồng hồ đếm chỉ số từ 1, đổi về 0-based
    return peaks[:n_peaks] - 1, rr[:n_rr].copy()
