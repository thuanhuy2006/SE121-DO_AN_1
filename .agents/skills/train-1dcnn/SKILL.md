---
name: train-1dcnn
description: Xây dựng và huấn luyện mô hình 1D-CNN phân loại 5 lớp nhịp tim AAMI (N, S, V, F, Q) với input (200, 1), chia inter-patient theo bệnh nhân. Dùng khi cần huấn luyện lại hoặc thay đổi kiến trúc model.
---

# Skill: Train 1D CNN

## Description
Xây dựng kiến trúc 1D-CNN (4 khối Conv1D 48/96/128/144 + GlobalAveragePooling + Dense 64 + Dropout 0.35 + Softmax 5 lớp) và huấn luyện trên tập dữ liệu đã chuẩn bị. Chế độ `inter-patient` dùng `StratifiedGroupKFold` theo `patient_id` để tránh rò rỉ bệnh nhân; class weight = `sqrt(balanced)`; EarlyStopping + ReduceLROnPlateau. Sau khi train tự động gọi `export_and_quantize` (DEFAULT).

## Implementation
```bash
python ai_pipeline/train_1d_cnn.py --data ai_pipeline/data/mitbih_aami_ds1_train.csv \
    --model-out ai_pipeline/ecg_model.keras --mode inter-patient --epochs 18 --batch-size 128
```
Giữ model đủ nhỏ để `.tflite` < 2 MB và latency < 15 ms trên Exynos W1000.

## Inputs
- `dataset_path` (String): Đường dẫn file CSV (inter-patient: 200 cột + `label` + `patient_id`; Kaggle: 187 cột + nhãn, tự nội suy lên 200).
- `mode` (String): `"inter-patient"` (mặc định, chuẩn AAMI) hoặc `"intra-patient"`.
- `epochs` (Int): Số lượng epochs huấn luyện (mặc định CLI: 18).
- `batch_size` (Int): Kích thước batch (mặc định: 128).
- `learning_rate` (Float): Tốc độ học Adam (mặc định: 0.001).

## Output
- `model_saved_path` (String): Đường dẫn file mô hình Keras (`.keras`).
- `metrics` (Dict): Chỉ số đánh giá `{"val_loss": Float, "val_accuracy": Float}`.