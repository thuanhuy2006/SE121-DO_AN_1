"""
beat_context_features.py
------------------------
Đặc trưng đặt một nhịp vào bối cảnh cả phiên đo 30 giây, dùng cho beat_context.tflite (tầng 2).

1D-CNN chỉ nhìn hình dạng từng nhịp riêng lẻ nên không thể nhận ra nhịp trên thất (S): hình dạng nhịp S gần như
nhịp thường, khác biệt nằm ở chỗ nó đến SỚM. CNN cũng hay nhầm người có QRS lạ bẩm sinh (bloc nhánh) thành
ngoại tâm thu thất. So sánh mỗi nhịp với nhịp trội của chính người đo giải quyết cả hai.

QUAN TRỌNG: đây là nguồn chuẩn cho công thức. `BeatContextFeatures.kt` trên Wear OS PHẢI cài đặt y hệt
(test vàng chung: TestBeatContextGolden trong test_filter.py và BeatContextFeaturesTest.kt).
"""
from typing import Optional

import numpy as np

FS = 360
MIN_BEATS = 8
# Khoảng R-R ngoài dải này (200 ms .. 2 s) là do bỏ sót nhịp hoặc hở tiếp xúc, coi như không biết
RR_MIN_SAMPLES = 72
RR_MAX_SAMPLES = 720
MIN_VALID_RR = 6
LOCAL_RR_BEFORE = 5
LOCAL_RR_AFTER = 4

# Các vùng trong cửa sổ 200 mẫu có đỉnh R tại 90
P_WAVE = slice(20, 72)
QRS = slice(65, 120)
ST_T = slice(120, 200)

FEATURE_NAMES = [
    "rr_pre",          # 0  R-R trước / trung vị phiên (< 1 là nhịp đến sớm)
    "rr_post",         # 1  R-R sau / trung vị phiên (> 1 là nghỉ bù)
    "rr_pre_local",    # 2  R-R trước / trung vị quanh nhịp đó
    "rr_post_local",   # 3
    "rr_post_pre",     # 4  R-R sau / R-R trước
    "rr_irregularity", # 5  trung vị |ΔR-R| / trung vị R-R (cao khi rung nhĩ)
    "corr_beat",       # 6  tương quan với nhịp trội, cả cửa sổ
    "corr_qrs",        # 7  tương quan vùng QRS
    "corr_p",          # 8  tương quan vùng sóng P
    "diff_qrs",        # 9  chênh lệch trung bình vùng QRS
    "diff_p",          # 10 chênh lệch vùng sóng P sau khi bỏ mức nền
    "diff_st_t",       # 11 chênh lệch vùng ST-T
    "width",           # 12 độ rộng phức bộ
    "width_ratio",     # 13 độ rộng / trung vị phiên
    "rr_median_s",     # 14 trung vị R-R (giây)
    "p_n", "p_s", "p_v", "p_f", "p_q",       # 15-19 xác suất từ 1D-CNN
    "dp_n", "dp_s", "dp_v", "dp_f", "dp_q",  # 20-24 xác suất trừ trung vị của phiên
]
NUM_FEATURES = len(FEATURE_NAMES)


def _corr(x: np.ndarray, t: np.ndarray) -> np.ndarray:
    a = x - x.mean(axis=1, keepdims=True)
    b = t - t.mean()
    return (a * b).sum(axis=1) / np.sqrt((a * a).sum(axis=1) * (b * b).sum() + 1e-9)


def _width(beats: np.ndarray) -> np.ndarray:
    """Số mẫu lệch khỏi đường nền quá 30% biên độ phức bộ, theo đơn vị 100 ms."""
    d = np.abs(beats - np.median(beats, axis=1, keepdims=True))
    threshold = 0.3 * d[:, 60:130].max(axis=1, keepdims=True)
    return (d[:, 50:140] > threshold).sum(axis=1) / 36.0


def normalize_session_polarity(beats: np.ndarray) -> tuple:
    """
    Lật cả phiên (1 - x) khi hơn 60% số nhịp có đỉnh R nằm ở nửa dưới (điện cực đảo chiều, đeo tay phải).
    Quyết định theo cả phiên chứ không theo từng nhịp: lật riêng từng nhịp sẽ làm ngoại tâm thu thất
    âm trông như nhịp thường.
    """
    inverted = len(beats) > 0 and float((beats[:, 90] < 0.5).mean()) > 0.60
    return (1.0 - beats if inverted else beats), inverted


def extract_context_features(peaks, beats, probs) -> Optional[np.ndarray]:
    """
    peaks: vị trí đỉnh R (mẫu 360 Hz) của mọi nhịp trong một phiên, tăng dần
    beats: (n, 200) đã Min-Max và đã chuẩn hóa cực tính theo phiên
    probs: (n, 5) xác suất softmax của 1D-CNN
    Trả (n, 25), hoặc None khi phiên quá ngắn để có nhịp nền mà so sánh.
    """
    peaks = np.asarray(peaks, dtype=np.int64)
    beats = np.asarray(beats, dtype=np.float64)
    probs = np.asarray(probs, dtype=np.float64)
    n = len(peaks)
    if n < MIN_BEATS:
        return None

    rr = np.diff(peaks).astype(np.float64)
    valid = (rr >= RR_MIN_SAMPLES) & (rr <= RR_MAX_SAMPLES)
    if valid.sum() < MIN_VALID_RR:
        return None
    med = float(np.median(rr[valid]))
    filled = np.where(valid, rr, med)
    pre = np.concatenate([[med], filled])
    post = np.concatenate([filled, [med]])

    local = np.empty(n)
    for i in range(n):
        lo, hi = max(0, i - LOCAL_RR_BEFORE), min(n - 1, i + LOCAL_RR_AFTER)
        window = rr[lo:hi][valid[lo:hi]]
        local[i] = np.median(window) if len(window) else med
    irregularity = float(np.median(np.abs(np.diff(rr[valid])))) / med

    # Nhịp trội: trung vị từng điểm của nửa số nhịp giống nhau nhất
    c0 = _corr(beats, np.median(beats, axis=0))
    template = np.median(beats[c0 >= np.median(c0)], axis=0)

    p_wave = beats[:, P_WAVE] - beats[:, P_WAVE].mean(axis=1, keepdims=True)
    p_template = template[P_WAVE] - template[P_WAVE].mean()
    width = _width(beats)

    features = np.stack([
        pre / med,
        post / med,
        pre / local,
        post / local,
        post / pre,
        np.full(n, irregularity),
        _corr(beats, template),
        _corr(beats[:, QRS], template[QRS]),
        _corr(beats[:, P_WAVE], template[P_WAVE]),
        np.abs(beats[:, QRS] - template[QRS]).mean(axis=1),
        np.abs(p_wave - p_template).mean(axis=1),
        np.abs(beats[:, ST_T] - template[ST_T]).mean(axis=1),
        width,
        width / max(float(np.median(width)), 1e-6),
        np.full(n, med / FS),
    ], axis=1)
    features = np.clip(features, -5.0, 5.0)
    return np.concatenate([features, probs, probs - np.median(probs, axis=0)], axis=1).astype(np.float32)
