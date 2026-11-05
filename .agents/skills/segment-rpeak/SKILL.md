---
name: segment-rpeak
description: Phát hiện đỉnh R và cắt từng nhịp tim thành cửa sổ cố định 200 điểm [R-90, R+110) tại 360 Hz, chuẩn hóa Min-Max [0,1]. Dùng khi tạo dataset huấn luyện hoặc chỉnh logic phân đoạn nhịp trên Wear OS.
---

# Skill: Segment R-Peak

## Description
Xác định vị trí các đỉnh R trên tín hiệu ECG đã lọc và cắt thành các phân đoạn nhịp có độ dài cố định **200 điểm** quanh đỉnh R: **90 điểm trước** và **110 điểm sau** đỉnh R (đỉnh R luôn ở index 90), sau đó chuẩn hóa Min-Max về [0, 1].

## Implementation
- Python (dataset): `ai_pipeline/build_aami_interpatient_dataset.py` → `half_pre = 90`, `half_post = 110` (đỉnh R lấy từ annotation MIT-BIH).
- Wear OS (realtime): `EcgSignalProcessor.kt` → Pan-Tompkins + `segmentBeatAroundPendingPeak()` với `PRE_R_SAMPLES = 90`, `POST_R_SAMPLES = 110`.
- **Hai phía PHẢI luôn khớp nhau**, nếu không mô hình sẽ bị lệch phân phối giữa train và inference.
- Dữ liệu Kaggle gốc (187 điểm) được nội suy tuyến tính lên 200 bằng `preprocess.resample_to_length`.

## Inputs
- `clean_signal` (List[Float]): Chuỗi tín hiệu ECG đã qua lọc nhiễu.
- `sampling_rate` (Int): Tần số lấy mẫu (mặc định: 360).
- `window_size` (Int): Tổng số điểm của 1 nhịp tim sau khi cắt (mặc định: 200).
- `pre_r` (Int): Số điểm trước đỉnh R (mặc định: 90).

## Output
- `segments` (List[List[Float]]): Danh sách các mảng nhịp tim 1D chuẩn hóa [0, 1], shape (N, 200).