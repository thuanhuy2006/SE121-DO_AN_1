---
name: export-tflite
description: Chuyển mô hình Keras sang .tflite với lượng tử hóa DEFAULT / FLOAT16 / INT8 và đồng bộ vào assets của wear_os và mobile_app. Dùng sau khi train xong hoặc khi cần giảm kích thước/latency model.
---

# Skill: Export TFLite

## Description
Chuyển đổi mô hình Keras sang định dạng `.tflite` kết hợp lượng tử hóa (Quantization) để tối ưu kích thước và tốc độ cho Galaxy Watch 7. Từ chối ghi file nếu model > 2048 KB.

| Chế độ | Ý nghĩa |
|---|---|
| `DEFAULT` | Dynamic-range: trọng số INT8, tính toán float |
| `FLOAT16` | Trọng số FP16 |
| `INT8` | Full-integer (trọng số + activation INT8) dùng representative dataset; tensor vào/ra vẫn FLOAT32 |

## Implementation
```bash
python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras INT8 --calib ai_pipeline/data/mitbih_aami_ds1_train.csv
```
Mặc định ghi vào:
- `wear_os/src/main/assets/ecg_1d_cnn.tflite`
- `mobile_app/src/main/assets/models/ecg_1d_cnn.tflite`
- `ai_pipeline/ecg_1d_cnn.tflite`

Hợp đồng tensor với `TfliteEcgClassifier.kt`: input `float32 [1, 200, 1]`, output `float32 [1, 5]` softmax.

## Inputs
- `keras_model_path` (String): Đường dẫn file mô hình nguồn.
- `output_tflite_paths` (List[String]): Danh sách đường dẫn lưu file `.tflite` (mặc định 3 vị trí ở trên).
- `quantization` (String): `"DEFAULT"`, `"FLOAT16"`, hoặc `"INT8"`.
- `calibration_csv` (String): CSV dùng làm representative dataset cho INT8.

## Output
- `file_size_kb` (Float): Kích thước file `.tflite` sau khi nén.
- `is_success` (Boolean): Trạng thái chuyển đổi.