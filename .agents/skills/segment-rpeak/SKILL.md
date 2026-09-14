# Skill: Segment R-Peak

## Description
Xác định vị trí các đỉnh R trên tín hiệu ECG đã lọc và cắt thành các phân đoạn nhịp có độ dài cố định (187 điểm) quanh đỉnh R.

## Inputs
- `clean_signal` (List[Float]): Chuỗi tín hiệu ECG đã qua lọc nhiễu.
- `sampling_rate` (Int): Tần số lấy mẫu (mặc định: 360).
- `window_size` (Int): Tổng số điểm của 1 nhịp tim sau khi cắt (mặc định: 187).

## Output
- `segments` (List[List[Float]]): Danh sách các mảng nhịp tim 1D chuẩn hóa shape (N, 187).