import os
import sys
import numpy as np
import pandas as pd
import tensorflow as tf

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

# Ngân sách dung lượng model cho Galaxy Watch 7 (khớp .githooks/pre-commit & .gemini/hooks)
MAX_TFLITE_KB = 2048
WINDOW_SIZE = 200

# Các vị trí cần đồng bộ file ecg_1d_cnn.tflite:
# - wear_os assets: model mặc định đóng gói trong app đồng hồ
# - mobile_app assets/models: model mà companion app gửi OTA sang đồng hồ
# - ai_pipeline: bản lưu tham chiếu
DEFAULT_OUTPUT_PATHS = [
    "wear_os/src/main/assets/ecg_1d_cnn.tflite",
    "mobile_app/src/main/assets/models/ecg_1d_cnn.tflite",
    "ai_pipeline/ecg_1d_cnn.tflite",
]

DEFAULT_CALIBRATION_CSV = "ai_pipeline/data/mitbih_aami_ds1_train.csv"


def _load_calibration_samples(csv_path: str, num_samples: int = 500) -> np.ndarray:
    """Nạp tập mẫu hiệu chỉnh (representative dataset) shape (N, 200, 1) cho lượng tử hóa INT8."""
    if not os.path.exists(csv_path):
        raise FileNotFoundError(
            f"Không tìm thấy dữ liệu hiệu chỉnh INT8 tại: {csv_path}. "
            "Hãy chạy build_aami_interpatient_dataset.py hoặc truyền --calib <csv>."
        )

    df = pd.read_csv(csv_path)
    if 'label' in df.columns:
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        X = df[feature_cols].values.astype(np.float32)
    else:
        # CSV Kaggle không header: 187 cột đặc trưng + 1 cột nhãn
        df = pd.read_csv(csv_path, header=None)
        X = df.iloc[:, :-1].values.astype(np.float32)

    if X.shape[1] != WINDOW_SIZE:
        x_old = np.linspace(0.0, 1.0, X.shape[1])
        x_new = np.linspace(0.0, 1.0, WINDOW_SIZE)
        X = np.apply_along_axis(lambda r: np.interp(x_new, x_old, r), axis=1, arr=X).astype(np.float32)

    rng = np.random.default_rng(42)
    idx = rng.choice(len(X), size=min(num_samples, len(X)), replace=False)
    return X[idx].reshape(-1, WINDOW_SIZE, 1)


def export_and_quantize(keras_model_path: str = "ai_pipeline/ecg_model.keras",
                        output_tflite_paths: list = None,
                        quantization: str = "DEFAULT",
                        calibration_csv: str = DEFAULT_CALIBRATION_CSV):
    """
    Chuyển Keras -> TFLite.
    - DEFAULT : Dynamic-range quantization (trọng số INT8, tính toán float).
    - FLOAT16 : Trọng số FP16.
    - INT8    : Full-integer quantization (trọng số + activation INT8) dùng representative dataset.
                Tensor vào/ra vẫn giữ FLOAT32 để tương thích TfliteEcgClassifier.kt ([1,200,1] -> [1,5]).
    """
    quantization = quantization.upper()
    if quantization not in ("DEFAULT", "FLOAT16", "INT8"):
        raise ValueError(f"Kiểu lượng tử hóa không hợp lệ: {quantization} (DEFAULT | FLOAT16 | INT8)")

    if output_tflite_paths is None:
        output_tflite_paths = DEFAULT_OUTPUT_PATHS

    if not os.path.exists(keras_model_path):
        raise FileNotFoundError(f"Không tìm thấy file mô hình Keras tại: {keras_model_path}. Hãy chạy train_1d_cnn.py trước.")

    print(f"Đang nạp mô hình Keras từ: {keras_model_path}...")
    model = tf.keras.models.load_model(keras_model_path)

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]

    if quantization == "FLOAT16":
        converter.target_spec.supported_types = [tf.float16]
    elif quantization == "INT8":
        calib = _load_calibration_samples(calibration_csv)
        print(f"Dùng {len(calib)} mẫu hiệu chỉnh từ {calibration_csv} cho INT8...")

        def representative_dataset():
            for sample in calib:
                yield [sample[np.newaxis, ...].astype(np.float32)]

        converter.representative_dataset = representative_dataset
        converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]

    print(f"Đang chuyển đổi và lượng tử hóa sang định dạng TFLite ({quantization})...")
    tflite_model = converter.convert()

    size_kb = len(tflite_model) / 1024
    if size_kb > MAX_TFLITE_KB:
        raise RuntimeError(
            f"Model {size_kb:.2f} KB vượt ngân sách {MAX_TFLITE_KB} KB cho Galaxy Watch 7 — không ghi file."
        )

    for path in output_tflite_paths:
        output_dir = os.path.dirname(os.path.abspath(path))
        os.makedirs(output_dir, exist_ok=True)
        with open(path, "wb") as f:
            f.write(tflite_model)
        print(f" Xuất file thành công: {path}")
        print(f"   Kích thước: {size_kb:.2f} KB (Ràng buộc: < {MAX_TFLITE_KB} KB)")

    return True


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser(description="Xuất mô hình Keras sang TFLite cho Wear OS")
    parser.add_argument("keras_path", nargs="?", default="ai_pipeline/ecg_model.keras")
    parser.add_argument("quantization", nargs="?", default="DEFAULT", help="DEFAULT | FLOAT16 | INT8")
    parser.add_argument("--calib", default=DEFAULT_CALIBRATION_CSV, help="CSV dùng làm representative dataset (INT8)")
    args = parser.parse_args()

    export_and_quantize(keras_model_path=args.keras_path,
                        quantization=args.quantization,
                        calibration_csv=args.calib)