# Skill: Filter ECG Signal

## Description
Lọc nhiễu tần số cao, nhiễu mạng điện 50/60 Hz và khử trôi đường đẳng điện (baseline wander) bằng bộ lọc số Butterworth Bandpass.

## Inputs
- `raw_signal` (List[Float]): Mảng tín hiệu thô nhận từ BioActive Sensor.
- `sampling_rate` (Int): Tần số lấy mẫu của thiết bị (mặc định: 360).
- `lowcut` (Float): Tần số cắt dưới (mặc định: 0.5 Hz).
- `highcut` (Float): Tần số cắt trên (mặc định: 45.0 Hz).

## Output
- `filtered_signal` (List[Float]): Chuỗi tín hiệu sạch cùng độ dài với tín hiệu đầu vào.