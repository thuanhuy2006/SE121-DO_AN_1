"""
Trích xuất 12 đặc trưng nhịp điệu R-R cho mô hình phát hiện Rung nhĩ (AFib) mức nhịp điệu.

QUAN TRỌNG: Module này là "nguồn chân lý" (single source of truth) cho công thức đặc trưng.
Hàm Kotlin `EcgSignalProcessor.getRrFeatures()` / `AfibFeatureExtractor.kt` trên Wear OS PHẢI
cài đặt y hệt từng bước (lọc RR, thứ tự đặc trưng, cách xử lý biên) để tránh lệch phân phối.

Đầu vào: chuỗi khoảng R-R tính bằng mili-giây (ms) trong 1 phiên đo ~30 s.
- Chỉ giữ RR trong [RR_MIN_MS, RR_MAX_MS] = [360, 2000] ms — khớp bộ lọc sinh lý trên watch.
- Cần tối thiểu MIN_RR_COUNT khoảng RR hợp lệ, nếu không trả về None.
"""
import math
from typing import Optional, Sequence

import numpy as np

RR_MIN_MS = 360
RR_MAX_MS = 2000
MIN_RR_COUNT = 15
SAMPEN_M = 2
SAMPEN_R_FACTOR = 0.2
SAMPEN_MAX = 3.0
HIST_BINS = 16

FEATURE_NAMES = [
    "mean_rr",        # 0  ms
    "sdnn",           # 1  ms
    "rmssd",          # 2  ms
    "cv_rr",          # 3  sdnn / mean_rr
    "nrmssd",         # 4  rmssd / mean_rr
    "pnn50",          # 5  tỷ lệ |ΔRR| > 50 ms
    "sd1",            # 6  Poincaré SD1 (ms)
    "sd2",            # 7  Poincaré SD2 (ms)
    "sd1_sd2",        # 8  SD1 / SD2
    "sample_entropy", # 9  SampEn(m=2, r=0.2·SD)
    "tpr",            # 10 Turning Point Ratio
    "shannon_entropy" # 11 Entropy histogram 16 bin, chuẩn hóa [0, 1]
]
NUM_FEATURES = len(FEATURE_NAMES)


def filter_rr(rr_ms: Sequence[float]) -> np.ndarray:
    rr = np.asarray(rr_ms, dtype=np.float64)
    return rr[(rr >= RR_MIN_MS) & (rr <= RR_MAX_MS)]


def _sample_entropy(x: np.ndarray, m: int, r: float) -> float:
    """SampEn chuẩn (Richman & Moorman). Xử lý biên cố định để Kotlin tái hiện chính xác."""
    n = len(x)
    if n <= m + 1 or r <= 0.0:
        return 0.0
    b = 0  # số cặp khớp độ dài m
    a = 0  # số cặp khớp độ dài m+1
    # Chỉ xét n - m template để B và A dùng cùng tập chỉ số
    for i in range(n - m):
        for j in range(i + 1, n - m):
            match = True
            for k in range(m):
                if abs(x[i + k] - x[j + k]) > r:
                    match = False
                    break
            if match:
                b += 1
                if abs(x[i + m] - x[j + m]) <= r:
                    a += 1
    if b == 0:
        return 0.0
    if a == 0:
        return SAMPEN_MAX
    return min(-math.log(a / b), SAMPEN_MAX)


def extract_rr_features(rr_ms: Sequence[float]) -> Optional[np.ndarray]:
    rr = filter_rr(rr_ms)
    n = len(rr)
    if n < MIN_RR_COUNT:
        return None

    mean_rr = float(np.mean(rr))
    sdnn = float(math.sqrt(np.mean((rr - mean_rr) ** 2)))  # độ lệch chuẩn tổng thể (ddof=0)

    diff = np.diff(rr)
    rmssd = float(math.sqrt(np.mean(diff ** 2)))
    cv_rr = sdnn / mean_rr
    nrmssd = rmssd / mean_rr
    pnn50 = float(np.sum(np.abs(diff) > 50.0)) / len(diff)

    # Poincaré: SD1² = ½·Var(ΔRR), SD2² = 2·SDNN² − SD1²  (dùng phương sai ddof=0)
    diff_mean = float(np.mean(diff))
    var_diff = float(np.mean((diff - diff_mean) ** 2))
    sd1 = math.sqrt(0.5 * var_diff)
    sd2 = math.sqrt(max(2.0 * sdnn * sdnn - sd1 * sd1, 0.0))
    sd1_sd2 = sd1 / sd2 if sd2 > 1e-6 else 0.0

    sampen = _sample_entropy(rr, SAMPEN_M, SAMPEN_R_FACTOR * sdnn)

    turning = 0
    for i in range(1, n - 1):
        if (rr[i] > rr[i - 1] and rr[i] > rr[i + 1]) or (rr[i] < rr[i - 1] and rr[i] < rr[i + 1]):
            turning += 1
    tpr = turning / (n - 2)

    rr_min = float(np.min(rr))
    rr_max = float(np.max(rr))
    if rr_max - rr_min < 1e-6:
        shannon = 0.0
    else:
        width = (rr_max - rr_min) / HIST_BINS
        counts = [0] * HIST_BINS
        for v in rr:
            idx = int((v - rr_min) / width)
            if idx >= HIST_BINS:
                idx = HIST_BINS - 1
            counts[idx] += 1
        shannon = 0.0
        for c in counts:
            if c > 0:
                p = c / n
                shannon -= p * math.log(p)
        shannon /= math.log(HIST_BINS)

    return np.array([
        mean_rr, sdnn, rmssd, cv_rr, nrmssd, pnn50,
        sd1, sd2, sd1_sd2, sampen, tpr, shannon
    ], dtype=np.float32)


if __name__ == "__main__":
    rng = np.random.default_rng(0)
    sinus = 850 + rng.normal(0, 20, 35)
    afib = rng.uniform(450, 1100, 45)
    np.set_printoptions(precision=4, suppress=True)
    print("Sinus:", extract_rr_features(sinus))
    print("AFib :", extract_rr_features(afib))
