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