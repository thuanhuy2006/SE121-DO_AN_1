# Skill: ADB Benchmark

## Description
Gửi file model và tập dữ liệu kiểm thử mẫu sang Galaxy Watch qua ADB Wireless để đo thời gian suy luận (latency) thực tế.

## Inputs
- `device_ip` (String): Địa chỉ IP kết nối ADB của Galaxy Watch.
- `tflite_path` (String): Đường dẫn file model `.tflite`.
- `num_iterations` (Int): Số lần chạy thử nghiệm lặp lại (mặc định: 100).

## Output
- `avg_latency_ms` (Float): Thời gian suy luận trung bình mỗi nhịp tim (ms).
- `peak_memory_mb` (Float): Lượng RAM tiêu thụ đỉnh điểm trong quá trình chạy (MB).