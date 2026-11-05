"""
create_additional_models.py
---------------------------
Tạo, huấn luyện trên dữ liệu ECG MIT-BIH thực tế và xuất các mô hình TFLite phục vụ tính năng
chuyển đổi mô hình động (Dynamic Model Switcher):
1. ecg_1d_cnn.tflite: Mô hình gốc phân loại 5 nhóm nhịp tim AAMI (N, S, V, F, Q).
2. heart_rate_cnn.tflite: Mô hình 1D-CNN kernel rộng phân tích xung nhịp & tần số theo 5 nhóm AAMI.
3. ecg_tiny_cnn.tflite: Mô hình 1D-CNN siêu nén tiết kiệm pin cho Wear OS / Exynos W1000 (< 50 KB).
"""

import os
import sys
import shutil
import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models
from sklearn.model_selection import train_test_split
from sklearn.utils.class_weight import compute_class_weight

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')


def build_heart_rate_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc Heart Rate 1D-CNN với receptive field rộng (kernel 9-7-5)
    tương thích 5 nhóm phân loại chuẩn AAMI [0: N, 1: S, 2: V, 3: F, 4: Q].
    """
    model = models.Sequential([
        layers.Input(shape=input_shape, name="pulse_input"),
        layers.Conv1D(32, kernel_size=9, padding='same', activation='relu', name="conv_pulse_1"),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(64, kernel_size=7, padding='same', activation='relu', name="conv_pulse_2"),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(96, kernel_size=5, padding='same', activation='relu', name="conv_pulse_3"),
        layers.BatchNormalization(momentum=0.9),
        layers.GlobalAveragePooling1D(),

        layers.Dense(48, activation='relu'),
        layers.Dropout(0.3),
        layers.Dense(num_classes, activation='softmax', name="rate_classification")
    ])
    return model


def build_tiny_ecg_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc ECG Tiny-CNN siêu nhẹ (< 50 KB):
    Chuyên phục vụ chế độ tiết kiệm năng lượng (Low Power Mode) trên Exynos W1000,
    giữ nguyên chuẩn đầu ra 5 nhóm AAMI [0: N, 1: S, 2: V, 3: F, 4: Q].
    """
    model = models.Sequential([
        layers.Input(shape=input_shape, name="tiny_input"),
        layers.Conv1D(16, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(24, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(32, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.GlobalAveragePooling1D(),

        layers.Dense(24, activation='relu'),
        layers.Dropout(0.2),
        layers.Dense(num_classes, activation='softmax', name="tiny_classification")
    ])
    return model


def normalize_beats_minmax(X: np.ndarray) -> np.ndarray:
    """Chuẩn hóa Min-Max [0, 1] trên từng cửa sổ 200 mẫu, đồng nhất với EcgSignalProcessor.kt."""
    mins = np.min(X, axis=1, keepdims=True)
    maxs = np.max(X, axis=1, keepdims=True)
    ranges = np.where((maxs - mins) > 1e-6, maxs - mins, 1.0)
    return ((X - mins) / ranges).astype(np.float32)


def load_real_ecg_training_data(max_per_class: int = 5000):
    """
    Nạp dữ liệu ECG thực tế từ mitbih_aami_ds1_train.csv hoặc mitbih_train.csv.
    Cân bằng số mẫu tối đa mỗi lớp để huấn luyện nhanh và tránh lệch lớp N.
    """
    ds1_path = "ai_pipeline/data/mitbih_aami_ds1_train.csv"
    kaggle_path = "ai_pipeline/data/mitbih_train.csv"

    if os.path.exists(ds1_path):
        print(f"Đang nạp dữ liệu ECG thực tế từ {ds1_path}...")
        df = pd.read_csv(ds1_path)
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        X = df[feature_cols].values.astype(np.float32)
        y = df['label'].values.astype(np.int32)
    elif os.path.exists(kaggle_path):
        print(f"Đang nạp dữ liệu ECG thực tế từ {kaggle_path}...")
        df_raw = pd.read_csv(kaggle_path, header=None)
        X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
        y = df_raw.iloc[:, -1].values.astype(np.int32)

        if X_raw.shape[1] != 200:
            x_old = np.linspace(0.0, 1.0, X_raw.shape[1])
            x_new = np.linspace(0.0, 1.0, 200)
            indices = np.clip(np.searchsorted(x_old, x_new), 1, X_raw.shape[1] - 1)
            x0 = x_old[indices - 1]
            x1 = x_old[indices]
            weight = ((x_new - x0) / (x1 - x0)).astype(np.float32)
            X = X_raw[:, indices - 1] * (1.0 - weight) + X_raw[:, indices] * weight
        else:
            X = X_raw
    else:
        raise FileNotFoundError(
            "Không tìm thấy dữ liệu huấn luyện ECG thực tế tại ai_pipeline/data/."
        )

    rng = np.random.default_rng(42)
    selected_indices = []
    for cls in np.unique(y):
        cls_idx = np.where(y == cls)[0]
        if len(cls_idx) > max_per_class:
            cls_idx = rng.choice(cls_idx, size=max_per_class, replace=False)
        selected_indices.append(cls_idx)

    selected_indices = np.concatenate(selected_indices)
    rng.shuffle(selected_indices)

    X = normalize_beats_minmax(X[selected_indices]).reshape(-1, 200, 1)
    y = y[selected_indices]
    print(f"  ✓ Đã chuẩn bị {len(X)} nhịp tim thực tế (shape={X.shape}), phân bố nhãn: {dict(zip(*np.unique(y, return_counts=True)))}")
    return X, y


def convert_to_tflite(model, output_path):
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    tflite_bytes = converter.convert()

    os.makedirs(os.path.dirname(os.path.abspath(output_path)), exist_ok=True)
    with open(output_path, "wb") as f:
        f.write(tflite_bytes)

    size_kb = len(tflite_bytes) / 1024
    print(f"  ✓ Đã xuất {output_path} ({size_kb:.2f} KB)")
    return output_path


def main():
    print("=== Huấn luyện & Xuất các mô hình TFLite trên dữ liệu ECG thực tế ===")
    tf.random.set_seed(42)
    np.random.seed(42)

    X, y = load_real_ecg_training_data(max_per_class=6000)
    X_train, X_val, y_train, y_val = train_test_split(
        X, y, test_size=0.15, stratify=y, random_state=42
    )

    classes = np.unique(y_train)
    weights = np.sqrt(compute_class_weight(class_weight='balanced', classes=classes, y=y_train))
    class_weights = dict(zip(classes, weights))

    # 1. Heart Rate 1D-CNN
    print("\n1. Huấn luyện mô hình Heart Rate 1D-CNN...")
    hr_model = build_heart_rate_model()
    hr_model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=1e-3),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    hr_callbacks = [
        tf.keras.callbacks.EarlyStopping(
            monitor='val_loss', patience=4, restore_best_weights=True
        )
    ]
    hr_hist = hr_model.fit(
        X_train, y_train,
        validation_data=(X_val, y_val),
        epochs=10,
        batch_size=128,
        class_weight=class_weights,
        callbacks=hr_callbacks,
        verbose=1
    )
    print(f"  -> Heart Rate 1D-CNN Val Accuracy: {max(hr_hist.history['val_accuracy']) * 100:.2f}%")

    hr_tflite_path = "ai_pipeline/heart_rate_cnn.tflite"
    convert_to_tflite(hr_model, hr_tflite_path)

    # 2. ECG Tiny-CNN
    print("\n2. Huấn luyện mô hình ECG Tiny-CNN...")
    tiny_model = build_tiny_ecg_model()
    tiny_model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=1.5e-3),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    tiny_callbacks = [
        tf.keras.callbacks.EarlyStopping(
            monitor='val_loss', patience=4, restore_best_weights=True
        )
    ]
    tiny_hist = tiny_model.fit(
        X_train, y_train,
        validation_data=(X_val, y_val),
        epochs=10,
        batch_size=128,
        class_weight=class_weights,
        callbacks=tiny_callbacks,
        verbose=1
    )
    print(f"  -> ECG Tiny-CNN Val Accuracy: {max(tiny_hist.history['val_accuracy']) * 100:.2f}%")

    tiny_tflite_path = "ai_pipeline/ecg_tiny_cnn.tflite"
    convert_to_tflite(tiny_model, tiny_tflite_path)

    # 3. Đồng bộ mô hình vào assets của mobile_app và wear_os
    mobile_assets_dir = "mobile_app/src/main/assets/models"
    os.makedirs(mobile_assets_dir, exist_ok=True)

    wear_assets_dir = "wear_os/src/main/assets"
    os.makedirs(wear_assets_dir, exist_ok=True)

    models_to_copy = [
        ("ai_pipeline/ecg_1d_cnn.tflite", "ecg_1d_cnn.tflite"),
        (hr_tflite_path, "heart_rate_cnn.tflite"),
        (tiny_tflite_path, "ecg_tiny_cnn.tflite")
    ]

    print("\n3. Đồng bộ models vào assets của mobile_app và wear_os:")
    for src, fname in models_to_copy:
        if os.path.exists(src):
            dst_mobile = os.path.join(mobile_assets_dir, fname)
            shutil.copy2(src, dst_mobile)
            print(f"  ✓ Mobile App: {dst_mobile} ({os.path.getsize(dst_mobile)/1024:.2f} KB)")

            dst_wear = os.path.join(wear_assets_dir, fname)
            shutil.copy2(src, dst_wear)
            print(f"  ✓ Wear OS   : {dst_wear} ({os.path.getsize(dst_wear)/1024:.2f} KB)")
        else:
            print(f"  ⚠️ Không tìm thấy {src}")

    print("\nHoàn tất huấn luyện và đóng gói các mô hình AI!")


if __name__ == "__main__":
    main()
