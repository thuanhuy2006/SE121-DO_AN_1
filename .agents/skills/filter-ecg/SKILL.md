---
name: filter-ecg
description: Lọc tín hiệu ECG thô bằng Notch 50 Hz + Butterworth Bandpass 0.5–45 Hz tại 360 Hz (khử nhiễu điện lưới, baseline wander, EMG). Dùng khi cần tiền xử lý tín hiệu ECG trong ai_pipeline hoặc kiểm tra hệ số lọc của EcgSignalProcessor.kt.
---

# Skill: Filter ECG Signal

## Description
Lọc nhiễu nguồn điện 50 Hz (Notch, Q = 8.0), khử trôi đường đẳng điện (baseline wander) và nhiễu tần số cao bằng bộ lọc số Butterworth Bandpass bậc 2 (0.5–45 Hz).

## Implementation
- Python: `ai_pipeline/preprocess.py` → `filter_ecg(signal, fs=360)` (zero-phase `filtfilt`).
- Wear OS: `wear_os/.../sensor/EcgSignalProcessor.kt` (IIR causal, Direct Form II Transposed, hệ số tính sẵn từ SciPy).
- Nếu đổi tham số lọc, tính lại hệ số bằng `scipy.signal.iirnotch` / `butter(..., output='sos')` ở fs = 360 và cập nhật Kotlin.
- Kiểm thử: `python -m unittest ai_pipeline/test_filter.py`.

## Inputs
- `raw_signal` (List[Float]): Mảng tín hiệu thô nhận từ BioActive Sensor (đã resample về 360 Hz).
- `sampling_rate` (Int): Tần số lấy mẫu (mặc định: 360).
- `lowcut` (Float): Tần số cắt dưới (mặc định: 0.5 Hz).
- `highcut` (Float): Tần số cắt trên (mặc định: 45.0 Hz).

## Output
- `filtered_signal` (List[Float]): Chuỗi tín hiệu sạch cùng độ dài với tín hiệu đầu vào.