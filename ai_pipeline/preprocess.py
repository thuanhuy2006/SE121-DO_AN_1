import numpy as np
from scipy.signal import butter, filtfilt, iirnotch, lfilter, sosfilt

def butter_bandpass(lowcut=0.5, highcut=45.0, fs=360, order=2):
    nyq = 0.5 * fs
    low = lowcut / nyq
    high = highcut / nyq
    b, a = butter(order, [low, high], btype='band')
    return b, a

def notch_filter(freq=50.0, q=8.0, fs=360):
    b, a = iirnotch(w0=freq, Q=q, fs=fs)
    return b, a

def filter_ecg(signal: np.ndarray, fs: int = 360) -> np.ndarray:
    """Loại bỏ nhiễu nguồn điện 50Hz và nhiễu dải thông 0.5 - 45 Hz (zero-phase filtfilt)."""
    # Notch 50 Hz
    b_notch, a_notch = notch_filter(freq=50.0, q=8.0, fs=fs)
    s_notch = filtfilt(b_notch, a_notch, signal)
    
    # Bandpass 0.5 - 45 Hz
    b_band, a_band = butter_bandpass(lowcut=0.5, highcut=45.0, fs=fs, order=2)
    default_padlen = 3 * max(len(a_band), len(b_band)) - 1
    if len(s_notch) <= default_padlen:
        padlen = max(0, len(s_notch) - 1)
        return filtfilt(b_band, a_band, s_notch, padlen=padlen)
    return filtfilt(b_band, a_band, s_notch)

def filter_ecg_causal(signal: np.ndarray, fs: int = 360) -> np.ndarray:
    """
    Lọc nhân quả (causal IIR) khớp 1:1 với EcgSignalProcessor.kt trên Galaxy Watch 7:
    - Notch 50 Hz (Q = 8.0) bằng lfilter
    - Butterworth Bandpass 0.5 - 45 Hz (order=2, SOS) bằng sosfilt
    """
    arr = np.asarray(signal, dtype=np.float64)
    if arr.size == 0:
        return arr.astype(np.float32)
    # Khử DC khởi tạo bằng mẫu đầu để giảm quá độ ban đầu, tương tự hasDcInitialized trên Watch
    ac = arr - arr[0]
    b_notch, a_notch = notch_filter(freq=50.0, q=8.0, fs=fs)
    s_notch = lfilter(b_notch, a_notch, ac)
    sos = butter(2, [0.5, 45.0], btype="band", fs=fs, output="sos")
    filtered = sosfilt(sos, s_notch)
    return filtered.astype(np.float32)

def session_baseline(waveform: np.ndarray) -> np.ndarray:
    """Đường nền: trung vị trượt 600 ms mỗi 0,1 giây, nội suy lại từng mẫu (SignalStability.baselineOf trên đồng hồ)."""
    coarse = waveform[::6]
    centers = np.minimum(np.arange((len(coarse) + 5) // 6) * 6, len(coarse) - 19).clip(min=18)
    points = np.array([np.sort(w := coarse[c - 18:c + 19])[len(w) // 2] for c in centers])
    return np.interp(np.arange(len(waveform)), np.arange(len(points)) * 36, points)


def clean_session_waveform(filtered: np.ndarray, fs: int = 360) -> np.ndarray:
    """
    Làm sạch sóng cả phiên sau bộ lọc nhân quả, PHẢI khớp SessionWaveformCleaner.kt: notch 50 Hz (Q = 4) và thông thấp 40 Hz
    lọc xuôi rồi ngược, rồi trừ đường nền. Đồng hồ cắt nhịp đưa vào model cuối phiên từ sóng này.
    """
    y = np.asarray(filtered, dtype=np.float64)
    padlen = min(300, len(y) - 1)
    y = filtfilt(*iirnotch(50.0, 4.0, fs), y, padlen=padlen)
    y = filtfilt(*butter(2, 40.0, btype="low", fs=fs), y, padlen=padlen)
    return y - session_baseline(y)


# Căn đỉnh R: PHẢI khớp hằng số cùng tên trong EcgSignalProcessor.kt
PEAK_SEARCH_RADIUS = 27
PEAK_SWITCH_RATIO = 1.5
ENERGY_WINDOW = 36


def qrs_energy(filtered: np.ndarray) -> np.ndarray:
    """Năng lượng độ dốc trung bình trong 100 ms gần nhất, như bộ dò QRS trên đồng hồ."""
    slope = np.zeros_like(filtered, dtype=np.float64)
    slope[4:] = filtered[4:] - filtered[:-4]
    total = np.cumsum(np.concatenate([[0.0], slope * slope]))
    energy = np.zeros_like(slope)
    energy[ENERGY_WINDOW - 1:] = (total[ENERGY_WINDOW:] - total[:-ENERGY_WINDOW]) / ENERGY_WINDOW
    return energy


def align_r_peaks(filtered: np.ndarray, annotations) -> np.ndarray:
    """
    Dời các mốc nhịp của một phiên về đúng đỉnh R mà đồng hồ sẽ chọn trên tín hiệu đã lọc.

    Mốc MIT-BIH nằm ở đầu phức bộ và chưa tính độ trễ bộ lọc nhân quả. Nếu cắt nhịp ngay tại mốc, model học trên
    các nhịp lệch 5-15 mẫu so với nhịp nó nhận được trên đồng hồ.
    Dấu của đỉnh theo đa số 8 nhịp gần nhất, chỉ đổi khi phía kia lớn hơn PEAK_SWITCH_RATIO lần.
    """
    y = np.asarray(filtered, dtype=np.float64)
    energy = qrs_energy(y)
    recent_negative = []
    peaks = []
    for mark in annotations:
        start = max(int(mark) - 5, 0)
        center = start + int(np.argmax(energy[start:int(mark) + 60])) - 20
        lo = max(center - PEAK_SEARCH_RADIUS, 0)
        hi = min(center + PEAK_SEARCH_RADIUS, len(y) - 1)
        segment = y[lo:hi + 1] - y[max(center - 90, 0):hi + 1].mean()
        top, bottom = int(np.argmax(segment)), int(np.argmin(segment))
        up, down = segment[top], -segment[bottom]
        if sum(recent_negative) * 2 > len(recent_negative):
            negative = up <= PEAK_SWITCH_RATIO * down
        else:
            negative = down > PEAK_SWITCH_RATIO * up
        recent_negative = (recent_negative + [bool(negative)])[-8:]
        peaks.append(lo + (bottom if negative else top))
    return np.array(peaks, dtype=np.int64)


def normalize_signal(signal: np.ndarray) -> np.ndarray:
    """Chuẩn hóa Min-Max về đoạn [0, 1]."""
    min_v, max_v = np.min(signal), np.max(signal)
    if max_v - min_v == 0:
        return signal
    return (signal - min_v) / (max_v - min_v)

def resample_to_length(signal: np.ndarray, target_len: int = 200) -> np.ndarray:
    """Nội suy tuyến tính độ dài mẫu (187 điểm -> target_len=200 điểm)."""
    orig_len = signal.shape[-1]
    if orig_len == target_len:
        return signal
    x_old = np.linspace(0.0, 1.0, orig_len)
    x_new = np.linspace(0.0, 1.0, target_len)
    if signal.ndim == 1:
        return np.interp(x_new, x_old, signal).astype(np.float32)
    else:
        # Vector hóa cho ma trận 2D (N, orig_len)
        return np.apply_along_axis(lambda r: np.interp(x_new, x_old, r), axis=1, arr=signal).astype(np.float32)