import numpy as np
from scipy.signal import butter, filtfilt

def butter_bandpass(lowcut=0.5, highcut=45.0, fs=360, order=3):
    nyq = 0.5 * fs
    low = lowcut / nyq
    high = highcut / nyq
    b, a = butter(order, [low, high], btype='band')
    return b, a

def filter_ecg(signal: np.ndarray, fs: int = 360) -> np.ndarray:
    """Loại bỏ nhiễu trôi đường đẳng điện và nhiễu tần số cao."""
    b, a = butter_bandpass(fs=fs)
    default_padlen = 3 * max(len(a), len(b)) - 1
    if len(signal) <= default_padlen:
        padlen = max(0, len(signal) - 1)
        return filtfilt(b, a, signal, padlen=padlen)
    return filtfilt(b, a, signal)

def normalize_signal(signal: np.ndarray) -> np.ndarray:
    """Chuẩn hóa Min-Max về đoạn [0, 1]."""
    min_v, max_v = np.min(signal), np.max(signal)
    if max_v - min_v == 0:
        return signal
    return (signal - min_v) / (max_v - min_v)