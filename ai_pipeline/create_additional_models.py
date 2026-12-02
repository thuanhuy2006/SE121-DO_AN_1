"""
create_additional_models.py
---------------------------
Huấn luyện và xuất mô hình ecg_tiny_cnn.tflite (Low Power < 50 KB) trên dữ liệu ECG MIT-BIH
chuẩn AAMI EC57 Inter-patient 360 Hz [R-90, R+110) từ build_aami_interpatient_dataset.py.
"""

import os
import shutil
import sys
import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models
from sklearn.model_selection import StratifiedGroupKFold
from sklearn.utils.class_weight import compute_class_weight

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

DS1_PATH = "ai_pipeline/data/mitbih_aami_ds1_train.csv"
WINDOW_SIZE = 200
MAX_TINY_KB = 50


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


def augment_beats(X: np.ndarray, y: np.ndarray, rng: np.random.Generator, max_shift: int = 6) -> tuple:
    """
    Tăng cường dữ liệu mô phỏng jitter Pan-Tompkins (±max_shift mẫu),
    biến thiên biên độ và nhiễu EMG nhẹ trên tập train; chuẩn hóa lại về [0, 1].
    """
    n, length = X.shape[0], X.shape[1]
    X_aug = np.empty_like(X, dtype=np.float32)
    shifts = rng.integers(-max_shift, max_shift + 1, size=n)
    scales = rng.uniform(0.9, 1.1, size=(n, 1)).astype(np.float32)
    noise = rng.normal(0.0, 0.015, size=(n, length)).astype(np.float32)

    for i in range(n):
        s = int(shifts[i])
        row = X[i, :, 0] if X.ndim == 3 else X[i]
        if s > 0:
            shifted = np.concatenate([np.repeat(row[0], s), row[:-s]])
        elif s < 0:
            k = -s
            shifted = np.concatenate([row[k:], np.repeat(row[-1], k)])
        else:
            shifted = row
        val = shifted * scales[i, 0] + noise[i]
        if X.ndim == 3:
            X_aug[i, :, 0] = val
        else:
            X_aug[i] = val

    flat = X_aug[:, :, 0] if X_aug.ndim == 3 else X_aug
    flat = normalize_beats_minmax(flat)
    X_aug = flat.reshape(X.shape)
    return X_aug, y.copy()


def load_aami_ds1_data():
    """Nạp toàn bộ tập DS1 chuẩn AAMI 360 Hz [R-90, R+110) kèm patient_id."""
    if not os.path.exists(DS1_PATH):
        raise FileNotFoundError(
            f"Không tìm thấy {DS1_PATH}. Vui lòng chạy `python ai_pipeline/build_aami_interpatient_dataset.py` trước "
            "(không fallback sang Kaggle 125 Hz để tránh lệch phân phối)."
        )

    print(f"Đang nạp dữ liệu AAMI DS1 360 Hz từ {DS1_PATH}...")
    df = pd.read_csv(DS1_PATH)
    feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
    X = normalize_beats_minmax(df[feature_cols].values.astype(np.float32)).reshape(-1, WINDOW_SIZE, 1)
    y = df['label'].values.astype(np.int32)
    patient_ids = df['patient_id'].astype(str).values
    print(f"  ✓ Nạp {len(X)} nhịp từ {len(np.unique(patient_ids))} bệnh nhân, phân bố: {dict(zip(*np.unique(y, return_counts=True)))}")
    return X, y, patient_ids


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
    tf.keras.utils.set_random_seed(42)
    rng = np.random.default_rng(42)

    X, y, patient_ids = load_aami_ds1_data()

    sgkf = StratifiedGroupKFold(n_splits=5, shuffle=True, random_state=42)
    train_idx, val_idx = next(sgkf.split(X, y, groups=patient_ids))
    X_tr, y_tr = X[train_idx], y[train_idx]
    X_val, y_val = X[val_idx], y[val_idx]

    overlap = set(patient_ids[train_idx]) & set(patient_ids[val_idx])
    assert len(overlap) == 0, f"Phát hiện rò rỉ bệnh nhân: {overlap}"
    print(f"  ✓ Train: {len(X_tr)} mẫu ({len(np.unique(patient_ids[train_idx]))} BN) | Val: {len(X_val)} mẫu ({len(np.unique(patient_ids[val_idx]))} BN)")

    # Ghép dữ liệu gốc + dữ liệu tăng cường (jitter ±6 mẫu + scale + nhiễu EMG nhẹ)
    X_aug, y_aug = augment_beats(X_tr, y_tr, rng=rng, max_shift=6)
    X_tr_full = np.concatenate([X_tr, X_aug], axis=0)
    y_tr_full = np.concatenate([y_tr, y_aug], axis=0)
    perm = rng.permutation(len(X_tr_full))
    X_tr_full, y_tr_full = X_tr_full[perm], y_tr_full[perm]

    classes = np.unique(y_tr)
    weights = np.sqrt(compute_class_weight(class_weight='balanced', classes=classes, y=y_tr))
    class_weights = dict(zip(classes, weights))

    tiny_model = build_tiny_ecg_model(input_shape=(WINDOW_SIZE, 1), num_classes=5)
    tiny_model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=1.5e-3),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    callbacks = [
        tf.keras.callbacks.EarlyStopping(monitor='val_loss', patience=5, restore_best_weights=True, verbose=1),
        tf.keras.callbacks.ReduceLROnPlateau(monitor='val_loss', factor=0.5, patience=2, min_lr=1e-5, verbose=1)
    ]
    hist = tiny_model.fit(
        X_tr_full, y_tr_full,
        validation_data=(X_val, y_val),
        epochs=18,
        batch_size=128,
        class_weight=class_weights,
        callbacks=callbacks,
        verbose=1
    )
    print(f"  -> ECG Tiny-CNN Best Val Accuracy: {max(hist.history['val_accuracy']) * 100:.2f}%")

    tiny_tflite_path = "ai_pipeline/ecg_tiny_cnn.tflite"
    convert_to_tflite(tiny_model, tiny_tflite_path)

    for dst in ("mobile_app/src/main/assets/models/ecg_tiny_cnn.tflite", "wear_os/src/main/assets/ecg_tiny_cnn.tflite"):
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copy2(tiny_tflite_path, dst)
        print(f"  ✓ Đã đồng bộ: {dst} ({os.path.getsize(dst) / 1024:.2f} KB)")


if __name__ == "__main__":
    main()
