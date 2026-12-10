"""
watch_noise.py
--------------
Nhiễu thật của Galaxy Watch 7 khi đo ECG ở đầu ngón tay, dùng để tăng cường dữ liệu huấn luyện.

MIT-BIH là Holter ở bệnh viện: biên độ QRS 1-4 mV, nhiễu nhanh chỉ khoảng 0,005 lần QRS. Trên đồng hồ, QRS chỉ
0,3-0,8 mV với nhiễu nền khoảng 0,02 mV, tức 0,03-0,06 lần QRS, dồn vào dải 18-45 Hz cùng điện lưới 50/100 Hz.
Model chỉ học trên MIT-BIH thì gặp sóng như vậy là bỏ sót ngoại tâm thu thất và nhầm sang rung nhĩ.

Phổ dưới đây đo trên sóng thô 500 Hz của các phiên đồng hồ (trừ đi nhịp mẫu của chính phiên), chỉ giữ tỉ lệ công
suất theo dải tần, không lưu dữ liệu ECG. Mức nhiễu tính đúng như SignalStability.kt đo run cơ:
1,4826 * trung vị |sóng - trung bình 25 ms|, chia cho biên độ QRS (đỉnh-đáy trong ±36 mẫu quanh đỉnh R).
"""
from functools import lru_cache

import numpy as np
from scipy.signal import resample_poly

from preprocess import filter_ecg_causal

SENSOR_FS = 500
# (Hz từ, Hz đến, tỉ lệ công suất); 49-51, 99-101, 149-151 Hz là điện lưới
WATCH_NOISE_BANDS = (
    (3, 8, 0.0474), (8, 13, 0.0456), (13, 18, 0.0399), (18, 25, 0.0418), (25, 35, 0.1084), (35, 45, 0.0523),
    (45, 49, 0.0345), (49, 51, 0.1700), (51, 55, 0.0330), (55, 75, 0.0686), (75, 95, 0.0396), (95, 99, 0.0157),
    (99, 101, 0.1366), (101, 105, 0.0210), (105, 145, 0.0472), (145, 149, 0.0041), (149, 151, 0.0042),
    (151, 155, 0.0033), (155, 250, 0.0862),
)
# Tăng cường khi huấn luyện CNN: 75% số nhịp thêm nhiễu đồng hồ, mức ngẫu nhiên 0..0,08 lần QRS
AUGMENT_SHARE = 0.75
AUGMENT_MAX_RATIO = 0.08
# Bản DS1 có nhiễu cho tầng 2: mỗi phiên 30 s một mức 0..0,07
MAX_SESSION_RATIO = 0.07
TRAIN_BANK_SEED = 1
SESSION_NOISE_SEED = 7
MAD_TO_SIGMA = 1.4826


def fast_level(y: np.ndarray) -> float:
    """Mức nhiễu nhanh của một đoạn sóng, cùng công thức SignalStability.kt."""
    return float(MAD_TO_SIGMA * np.median(np.abs(y - np.convolve(y, np.ones(9) / 9, "same"))))


@lru_cache(maxsize=4)
def noise_bank(seed: int, minutes: int = 30) -> np.ndarray:
    """Nhiễu đồng hồ đã qua đúng luồng của đồng hồ (500 -> 360 Hz, lọc nhân quả), chuẩn hóa để mức nhiễu nhanh = 1."""
    rng = np.random.default_rng(seed)
    n = minutes * 60 * SENSOR_FS
    freqs = np.fft.rfftfreq(n, 1 / SENSOR_FS)
    density = np.zeros_like(freqs)
    for lo, hi, share in WATCH_NOISE_BANDS:
        density[(freqs >= lo) & (freqs < hi)] = share / (hi - lo)
    raw = np.fft.irfft(np.fft.rfft(rng.normal(size=n)) * np.sqrt(density), n)
    filtered = filter_ecg_causal(resample_poly(raw, 18, 25)).astype(np.float64)[720:]  # bỏ 2 s quá độ của bộ lọc
    bank = (filtered / fast_level(filtered)).astype(np.float32)
    bank.setflags(write=False)
    return bank


def qrs_span(X: np.ndarray) -> np.ndarray:
    """Biên độ QRS của nhịp đã cắt [R-90, R+110): đỉnh-đáy trong ±36 mẫu quanh đỉnh R."""
    seg = X[:, 54:127]
    return seg.max(axis=1) - seg.min(axis=1)


def add_watch_noise(X: np.ndarray, ratios: np.ndarray, rng: np.random.Generator, bank: np.ndarray = None) -> np.ndarray:
    """Thêm nhiễu đồng hồ để mức nhiễu / biên độ QRS của từng nhịp bằng `ratios`, rồi Min-Max lại về [0, 1]."""
    if bank is None:
        bank = noise_bank(TRAIN_BANK_SEED)
    n, length = X.shape
    start = rng.integers(0, len(bank) - length, size=n)
    noise = bank[start[:, None] + np.arange(length)[None]]
    out = X + noise * (np.asarray(ratios, dtype=np.float32) * qrs_span(X))[:, None]
    lo = out.min(axis=1, keepdims=True)
    span = out.max(axis=1, keepdims=True) - lo
    return ((out - lo) / np.where(span > 1e-6, span, 1.0)).astype(np.float32)


def augment_with_watch_noise(X: np.ndarray, rng: np.random.Generator) -> np.ndarray:
    """Tăng cường khi huấn luyện: AUGMENT_SHARE số nhịp nhận nhiễu đồng hồ mức 0..AUGMENT_MAX_RATIO."""
    out = X.copy()
    pick = rng.random(len(X)) < AUGMENT_SHARE
    if pick.any():
        out[pick] = add_watch_noise(out[pick], rng.uniform(0, AUGMENT_MAX_RATIO, pick.sum()), rng)
    return out


def session_keys(df) -> np.ndarray:
    """Số thứ tự phiên 30 s (bệnh nhân + phiên) của từng nhịp trong CSV inter-patient."""
    return df.groupby(["patient_id", "session_id"], sort=False).ngroup().values


def session_noise_ratios(session_keys: np.ndarray, seed: int = SESSION_NOISE_SEED) -> np.ndarray:
    """Mỗi phiên một mức nhiễu 0..MAX_SESSION_RATIO (như đo thật: nhiễu đi theo cả phiên, không theo từng nhịp)."""
    _, group = np.unique(np.asarray(session_keys), return_inverse=True)
    return np.random.default_rng(seed).uniform(0, MAX_SESSION_RATIO, group.max() + 1)[group]


def noisy_session_copy(beats: np.ndarray, session_keys: np.ndarray, seed: int = SESSION_NOISE_SEED) -> np.ndarray:
    """Bản có nhiễu đồng hồ của các nhịp DS1, lặp lại được: train_1d_cnn.py lưu xác suất trên bản này cho tầng 2,
    train_beat_context.py tính lại đúng bản này để lấy đặc trưng ngữ cảnh."""
    beats = np.asarray(beats, dtype=np.float32)
    lo = beats.min(axis=1, keepdims=True)
    span = beats.max(axis=1, keepdims=True) - lo
    beats = (beats - lo) / np.where(span > 1e-6, span, 1.0)
    rng = np.random.default_rng(seed + 1)
    return add_watch_noise(beats, session_noise_ratios(session_keys, seed), rng)
