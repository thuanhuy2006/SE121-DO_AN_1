# Gemini System Prompt & Project Context: ECG 1D-CNN on Wear OS

## 1. Project Overview

Dự án phát triển ứng dụng chẩn đoán rối loạn nhịp tim từ tín hiệu Raw ECG (Lead I) trên Galaxy Watch 7 (Wear OS) sử dụng mô hình 1D-CNN tối ưu hóa bằng TensorFlow Lite.

## 2. Core Architectural Principles

- **Model Constraints:** Mô hình 1D-CNN phải tối ưu cho vi xử lý Exynos W1000, sử dụng TFLite INT8/FP16 Quantization, kích thước model < 2 MB, latency < 15ms/inference.
- **Data Flow:** Raw ECG Stream (BioActive Sensor 500 Hz) -> Fractional Resampler (360 Hz) -> Notch Filter 50 Hz & Butterworth Bandpass Filter (0.5 - 45 Hz) -> Peak Segmentation (200 points) -> TFLite Inference -> UI Alert/Logging.
- **Safety & Disclaimers:** Không sử dụng nhãn chẩn đoán mang tính khẳng định y khoa tuyệt đối khi chưa có kiểm duyệt lâm sàng.

## 3. Tool Calling & Agent Capabilities

Gemini Agent trong repo này có nhiệm vụ:

1. Phân tích và viết script tiền xử lý tín hiệu ECG (SciPy/NumPy).
2. Tối ưu kiến trúc 1D-CNN và tự động xuất file `.tflite`.
3. Quản lý luồng kiểm thử hiệu năng suy luận (Inference Profiling) qua ADB.
