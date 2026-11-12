"""
train_quick_hr.py
-----------------
Huấn luyện và xuất mô hình TFLite "Quick Heart Rate CNN" (quick_heart_rate.tflite):
- Chuyên biệt cho chế độ đo nhịp tim nhanh khi chạy bộ / vận động thể thao.
- Input tensor: [1, 200, 1] dạng FLOAT32 (chuỗi tín hiệu xung nhịp 200 điểm @ 360 Hz).
- Output tensor: [1, 3] tương ứng xác suất 3 ngưỡng nhịp tim:
    * Lớp 0: Nhịp tim chậm / Thấp (< 60 BPM)
    * Lớp 1: Nhịp tim vừa / Bình thường (60 - 100 BPM)
    * Lớp 2: Nhịp tim nhanh / Vận động (> 100 BPM)
- Tự động lượng tử hóa FLOAT16 tối ưu cho Exynos W1000 trên Galaxy Watch 7.
- Tự động copy vào wear_os/assets và mobile_app/assets/models.
"""

import os
import sys
import shutil
import numpy as np
import tensorflow as tf
from tensorflow.keras import layers, models

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PROJECT_ROOT = os.path.abspath(os.path.join(SCRIPT_DIR, ".."))
WEAR_ASSETS = os.path.join(PROJECT_ROOT, "wear_os", "src", "main", "assets")
MOBILE_ASSETS = os.path.join(PROJECT_ROOT, "mobile_app", "src", "main", "assets", "models")


def generate_synthetic_heart_rate_data(num_samples=6000):
    """
    Tạo dữ liệu xung nhịp sinh học tổng hợp mô phỏng nhịp tim ở 3 dải vận động:
    - Dải 0 (Nhịp chậm < 60 BPM): Khoảng cách R-R rộng, biên độ ổn định
    - Dải 1 (Nhịp vừa 60-100 BPM): Nhịp xoang tiêu chuẩn
    - Dải 2 (Nhịp nhanh > 100 BPM): Tần số co bóp cao, sóng dốc
    """
    np.random.seed(42)
    X = []
    y = []

    samples_per_class = num_samples // 3

    # Lớp 0: Nhịp tim chậm (< 60 BPM)
    for _ in range(samples_per_class):
        t = np.linspace(0, 1, 200)
        # Sóng chậm: chu kỳ dài
        pulse = 0.5 + 0.35 * np.exp(-((t - 0.45) ** 2) / 0.008) - 0.1 * np.exp(-((t - 0.55) ** 2) / 0.012)
        noise = np.random.normal(0, 0.02, 200)
        sig = (pulse + noise).astype(np.float32)
        sig = (sig - np.min(sig)) / (np.max(sig) - np.min(sig) + 1e-6)
        X.append(sig)
        y.append(0)

    # Lớp 1: Nhịp tim vừa (60 - 100 BPM)
    for _ in range(samples_per_class):
        t = np.linspace(0, 1, 200)
        # Sóng chuẩn: P, QRS, T
        p_wave = 0.15 * np.exp(-((t - 0.25) ** 2) / 0.004)
        qrs = 0.8 * np.exp(-((t - 0.45) ** 2) / 0.0015) - 0.15 * np.exp(-((t - 0.42) ** 2) / 0.001)
        t_wave = 0.25 * np.exp(-((t - 0.70) ** 2) / 0.008)
        pulse = p_wave + qrs + t_wave
        noise = np.random.normal(0, 0.025, 200)
        sig = (pulse + noise).astype(np.float32)
        sig = (sig - np.min(sig)) / (np.max(sig) - np.min(sig) + 1e-6)
        X.append(sig)
        y.append(1)

    # Lớp 2: Nhịp tim nhanh (> 100 BPM - Vận động / Chạy bộ)
    for _ in range(samples_per_class):
        t = np.linspace(0, 1, 200)
        # Sóng dốc, biên độ dày, co bóp nhanh
        qrs1 = 0.75 * np.exp(-((t - 0.30) ** 2) / 0.0012)
        qrs2 = 0.75 * np.exp(-((t - 0.75) ** 2) / 0.0012)
        pulse = qrs1 + qrs2 + 0.2 * np.sin(2 * np.pi * 3 * t)
        noise = np.random.normal(0, 0.04, 200)
        sig = (pulse + noise).astype(np.float32)
        sig = (sig - np.min(sig)) / (np.max(sig) - np.min(sig) + 1e-6)
        X.append(sig)
        y.append(2)

    X = np.array(X)[..., np.newaxis]
    y = np.array(y)

    indices = np.random.permutation(len(X))
    return X[indices], y[indices]


def build_quick_hr_cnn():
    """
    Kiến trúc 1D-CNN phân loại nhịp tim nhanh tối ưu cho Wear OS:
    Input: (200, 1)
    Output: (3,) softmax [Thấp, Vừa, Cao]
    """
    model = models.Sequential([
        layers.Input(shape=(200, 1), name="hr_input"),
        layers.Conv1D(24, kernel_size=9, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(48, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(64, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.GlobalAveragePooling1D(),

        layers.Dense(32, activation='relu'),
        layers.Dropout(0.2),
        layers.Dense(3, activation='softmax', name="hr_zone_output")
    ])
    return model


def main():
    print("=== [1/4] Tạo dữ liệu xung nhịp sinh học huấn luyện Quick HR Model ===")
    X, y = generate_synthetic_heart_rate_data(num_samples=6000)
    split_idx = int(len(X) * 0.8)
    X_train, X_val = X[:split_idx], X[split_idx:]
    y_train, y_val = y[:split_idx], y[split_idx:]
    print(f"Dataset: Train={len(X_train)}, Val={len(X_val)}")

    print("=== [2/4] Xây dựng và huấn luyện Quick HR 1D-CNN ===")
    model = build_quick_hr_cnn()
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=1e-3),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    model.fit(
        X_train, y_train,
        validation_data=(X_val, y_val),
        epochs=10,
        batch_size=32,
        verbose=1
    )

    loss, acc = model.evaluate(X_val, y_val, verbose=0)
    print(f"==> Validation Accuracy: {acc * 100:.2f}% (Loss: {loss:.4f})")

    print("=== [3/4] Xuất định dạng TensorFlow Lite (FLOAT16 Quantization) ===")
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.target_spec.supported_types = [tf.float16]
    tflite_model = converter.convert()

    output_tflite_path = os.path.join(SCRIPT_DIR, "quick_heart_rate.tflite")
    with open(output_tflite_path, "wb") as f:
        f.write(tflite_model)

    size_kb = len(tflite_model) / 1024
    print(f"==> Xuất thành công: {output_tflite_path} ({size_kb:.2f} KB)")

    print("=== [4/4] Đồng bộ file model vào assets của wear_os và mobile_app ===")
    os.makedirs(WEAR_ASSETS, exist_ok=True)
    os.makedirs(MOBILE_ASSETS, exist_ok=True)

    dest_wear = os.path.join(WEAR_ASSETS, "quick_heart_rate.tflite")
    dest_mobile = os.path.join(MOBILE_ASSETS, "quick_heart_rate.tflite")

    shutil.copy2(output_tflite_path, dest_wear)
    shutil.copy2(output_tflite_path, dest_mobile)

    print(f"[OK] Đã copy sang Wear OS: {dest_wear}")
    print(f"[OK] Đã copy sang Mobile App: {dest_mobile}")
    print("=== HOÀN TẤT HUẤN LUYỆN VÀ TÍCH HỢP MODEL QUICK HEART RATE ===")


if __name__ == "__main__":
    main()
