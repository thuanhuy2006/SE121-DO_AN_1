# Skill: Export TFLite

## Description
Chuyển đổi mô hình Keras sang định dạng `.tflite` kết hợp lượng tử hóa (Quantization) để tối ưu kích thước và tốc độ cho Galaxy Watch.

## Inputs
- `keras_model_path` (String): Đường dẫn file mô hình nguồn.
- `output_tflite_path` (String): Đường dẫn lưu file `.tflite` đích.
- `quantization` (String): Kiểu tối ưu hóa (`"DEFAULT"`, `"FLOAT16"`, hoặc `"INT8"`).

## Output
- `file_size_kb` (Float): Kích thước file `.tflite` sau khi nén.
- `is_success` (Boolean): Trạng thái chuyển đổi.