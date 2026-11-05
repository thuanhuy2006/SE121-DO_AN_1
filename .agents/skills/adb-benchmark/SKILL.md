---
name: adb-benchmark
description: Đo latency suy luận và bộ nhớ thực tế của model .tflite trên Galaxy Watch 7 qua ADB Wireless bằng TFLite benchmark_model. Dùng để xác nhận ràng buộc < 15 ms/inference trước khi phát hành model mới.
---

# Skill: ADB Benchmark

## Description
Gửi file model sang Galaxy Watch qua ADB Wireless và chạy công cụ `benchmark_model` chính thức của TensorFlow Lite để đo thời gian suy luận (latency) và RAM thực tế.

## Implementation
```bash
adb pair <device_ip>:<pair_port>        # lần đầu
adb connect <device_ip>:<port>
adb -s <device_ip>:<port> push <tflite_path> /data/local/tmp/model.tflite
# benchmark_model (android_arm64) tải từ: https://www.tensorflow.org/lite/performance/measurement
adb -s <device_ip>:<port> push benchmark_model /data/local/tmp/
adb -s <device_ip>:<port> shell chmod +x /data/local/tmp/benchmark_model
adb -s <device_ip>:<port> shell /data/local/tmp/benchmark_model \
    --graph=/data/local/tmp/model.tflite --num_threads=2 \
    --num_runs=<num_iterations> --warmup_runs=10 --report_peak_memory_footprint=true
```
Đọc `avg` trong dòng `Inference timings in us` (đổi sang ms) và `Peak memory footprint`.
Đối chiếu thêm với `latencyMs` do `TfliteEcgClassifier.classify()` trả về trong app (`adb logcat`).

## Inputs
- `device_ip` (String): Địa chỉ IP:port kết nối ADB của Galaxy Watch.
- `tflite_path` (String): Đường dẫn file model `.tflite`.
- `num_iterations` (Int): Số lần chạy thử nghiệm lặp lại (mặc định: 100).

## Output
- `avg_latency_ms` (Float): Thời gian suy luận trung bình mỗi nhịp tim (ms) — yêu cầu < 15 ms.
- `peak_memory_mb` (Float): Lượng RAM tiêu thụ đỉnh điểm trong quá trình chạy (MB).