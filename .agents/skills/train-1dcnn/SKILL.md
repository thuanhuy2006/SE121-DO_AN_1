---
name: train-1dcnn
description: Xây dựng và huấn luyện mô hình 1D-CNN phân loại 5 lớp nhịp tim AAMI (N, S, V, F, Q) với input (200, 1), chia inter-patient theo bệnh nhân. Dùng khi cần huấn luyện lại hoặc thay đổi kiến trúc model.
---

# Skill: Train 1D CNN

## Description
Xây dựng kiến trúc 1D-CNN (4 khối Conv1D 48/96/128/144 + GlobalAveragePooling + Dense 64 + Dropout 0.35 + Softmax 5 lớp) và huấn luyện trên tập dữ liệu đã chuẩn bị. Chế độ `inter-patient` đánh giá bằng `StratifiedGroupKFold` 5-fold theo `patient_id`, lưu dự đoán ngoài fold vào `data/oof_ecg_1d_cnn.npz` (`oof` trên nhịp gốc và `oof_noisy` trên bản DS1 có nhiễu đồng hồ), rồi huấn luyện lại trên toàn bộ DS1 và tự động gọi `export_and_quantize` (DEFAULT). Khi huấn luyện, 75% số nhịp được thêm nhiễu thật của Galaxy Watch 7 (`watch_noise.py`). Sau đó phải chạy lại `create_additional_models.py` rồi `train_beat_context.py`, vì tầng 2 học trên xác suất của cả hai CNN.

## Implementation
```bash
python ai_pipeline/train_1d_cnn.py
python ai_pipeline/create_additional_models.py   # nếu cần cả bản nhẹ; tầng 2 cần OOF của cả hai CNN
python ai_pipeline/train_beat_context.py
python ai_pipeline/evaluate.py --tflite ai_pipeline/ecg_1d_cnn.tflite --context
```
Giữ model đủ nhỏ để `.tflite` < 2 MB và latency < 15 ms trên Exynos W1000.

## Inputs
- `dataset_path` (String): Đường dẫn file CSV (inter-patient: 200 cột + `label` + `patient_id` + `session_id` + `peak_sample`; Kaggle: 187 cột + nhãn, tự nội suy lên 200).
- `mode` (String): `"inter-patient"` (mặc định, chuẩn AAMI) hoặc `"intra-patient"`.
- `epochs` (Int): Số lượng epochs huấn luyện (mặc định CLI: 10).
- `--no-cv`: bỏ qua 5-fold để huấn luyện nhanh. Khi đó không có OOF mới nên không huấn luyện lại được tầng 2.

## Output
- `model_saved_path` (String): Đường dẫn file mô hình Keras (`.keras`).
- Báo cáo precision/recall từng lớp của 5-fold trên DS1, in ra màn hình.