"""
create_additional_models.py
---------------------------
Huấn luyện và xuất mô hình ecg_tiny_cnn.tflite (Low Power < 50 KB) trên dữ liệu ECG MIT-BIH
chuẩn AAMI EC57 Inter-patient 360 Hz [R-90, R+110) từ build_aami_interpatient_dataset.py.
Cách huấn luyện và kiểm định chéo dùng chung với train_1d_cnn.py.
"""

import os
import shutil
import sys

import tensorflow as tf
from tensorflow.keras import layers, models

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from train_1d_cnn import load_data, load_session_keys, train_inter_patient

DS1_PATH = "ai_pipeline/data/mitbih_aami_ds1_train.csv"
MAX_TINY_KB = 50
EPOCHS = 12


def build_tiny_ecg_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc ECG Tiny-CNN siêu nhẹ (< 50 KB):
    Chuyên phục vụ chế độ tiết kiệm năng lượng (Low Power Mode) trên Exynos W1000,
    giữ nguyên chuẩn đầu ra 5 nhóm AAMI [0: N, 1: S, 2: V, 3: F, 4: Q].
    """
    model = models.Sequential([
        layers.Input(shape=input_shape, name="tiny_input"),
        layers.Conv1D(16, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(24, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(32, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.GlobalAveragePooling1D(),

        layers.Dense(24, activation='relu'),
        layers.Dropout(0.2),
        layers.Dense(num_classes, activation='softmax', name="tiny_classification")
    ])
    return model


def convert_to_tflite(model, output_path: str):
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    tflite_bytes = converter.convert()

    size_kb = len(tflite_bytes) / 1024.0
    if size_kb > MAX_TINY_KB:
        raise RuntimeError(f"Model {output_path} ({size_kb:.2f} KB) vượt ngưỡng Tiny-CNN {MAX_TINY_KB} KB")

    os.makedirs(os.path.dirname(os.path.abspath(output_path)), exist_ok=True)
    with open(output_path, "wb") as f:
        f.write(tflite_bytes)

    print(f"  ✓ Đã xuất {output_path} ({size_kb:.2f} KB)")
    return output_path


def main():
    print("=== Huấn luyện ECG Tiny-CNN trên tập AAMI Inter-patient DS1 (360 Hz) ===")
    if not os.path.exists(DS1_PATH):
        raise FileNotFoundError(
            f"Không tìm thấy {DS1_PATH}. Vui lòng chạy `python ai_pipeline/build_aami_interpatient_dataset.py` trước "
            "(không fallback sang Kaggle 125 Hz để tránh lệch phân phối)."
        )
    X, y, patient_ids = load_data(DS1_PATH)
    model = train_inter_patient(build_tiny_ecg_model, "ecg_tiny_cnn", X, y, patient_ids, EPOCHS,
                                os.path.dirname(os.path.abspath(DS1_PATH)), sessions=load_session_keys(DS1_PATH))

    tiny_tflite_path = "ai_pipeline/ecg_tiny_cnn.tflite"
    convert_to_tflite(model, tiny_tflite_path)

    for dst in ("mobile_app/src/main/assets/models/ecg_tiny_cnn.tflite", "wear_os/src/main/assets/ecg_tiny_cnn.tflite"):
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copy2(tiny_tflite_path, dst)
        print(f"  ✓ Đã đồng bộ: {dst} ({os.path.getsize(dst) / 1024:.2f} KB)")


if __name__ == "__main__":
    main()
