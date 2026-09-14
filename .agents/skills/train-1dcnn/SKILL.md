# Skill: Train 1D CNN

## Description
Xây dựng kiến trúc 1D CNN và huấn luyện mô hình phân loại nhịp tim trên tập dữ liệu đã chuẩn bị.

## Inputs
- `dataset_path` (String): Đường dẫn tới file dữ liệu huấn luyện (CSV/Numpy).
- `epochs` (Int): Số lượng epochs huấn luyện (mặc định: 30).
- `batch_size` (Int): Kích thước batch (mặc định: 64).
- `learning_rate` (Float): Tốc độ học (mặc định: 0.001).

## Output
- `model_saved_path` (String): Đường dẫn file mô hình Keras (`.keras` hoặc `.h5`).
- `metrics` (Dict): Chỉ số đánh giá `{"val_loss": Float, "val_accuracy": Float}`.