"""
train_1d_cnn.py
---------------
Huấn luyện mạng 1D-CNN trên dữ liệu ECG 200 điểm tối ưu hóa cho Galaxy Watch 7 (Exynos W1000).
Hỗ trợ 2 chế độ:
  1. Inter-patient (Khuyến nghị - Chuẩn AAMI EC57 / De Chazal 2004):
     - Huấn luyện trên tập DS1 (22 bệnh nhân).
     - Phân chia Validation theo StratifiedGroupKFold trên `patient_id` (0% rò rỉ bệnh nhân),
       hỗ trợ đánh giá nhiều fold (--cv-folds) và tăng cường dữ liệu jitter Pan-Tompkins.
  2. Intra-patient / Kaggle (Chế độ tương thích ngược):
     - Huấn luyện trên mitbih_train.csv với Stratified train_test_split.
"""

import os
import sys
import argparse
import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models
from sklearn.metrics import f1_score
from sklearn.model_selection import StratifiedGroupKFold, train_test_split
from sklearn.utils.class_weight import compute_class_weight

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from preprocess import resample_to_length

try:
    from export_tflite import export_and_quantize
except ImportError:
    export_and_quantize = None


def build_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc 1D-CNN 4 khối tích chập tối ưu cho NPU/CPU Exynos W1000:
    - Kích thước model sau lượng tử hóa: < 300 KB (< 2 MB quy chuẩn).
    - Độ trễ suy luận: ~7-8 ms / lần suy luận.
    """
    model = models.Sequential([
        layers.Input(shape=input_shape),

        layers.Conv1D(48, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(96, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(128, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(144, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.GlobalAveragePooling1D(),

        layers.Dense(64, activation='relu'),
        layers.Dropout(0.35),
        layers.Dense(num_classes, activation='softmax')
    ])
    return model


def normalize_beats_minmax(X: np.ndarray) -> np.ndarray:
    mins = np.min(X, axis=1, keepdims=True)
    maxs = np.max(X, axis=1, keepdims=True)
    ranges = np.where((maxs - mins) > 1e-6, maxs - mins, 1.0)
    return ((X - mins) / ranges).astype(np.float32)


def augment_beats(X: np.ndarray, y: np.ndarray, rng: np.random.Generator, max_shift: int = 6) -> tuple:
    """Tăng cường dữ liệu: dịch R-peak ±max_shift mẫu (edge-pad), scale 0.9-1.1, nhiễu Gauss σ=0.015."""
    n, length = X.shape[0], X.shape[1]
    X_aug = np.empty_like(X, dtype=np.float32)
    shifts = rng.integers(-max_shift, max_shift + 1, size=n)
    scales = rng.uniform(0.9, 1.1, size=n).astype(np.float32)
    noise = rng.normal(0.0, 0.015, size=(n, length)).astype(np.float32)

    for i in range(n):
        s = int(shifts[i])
        row = X[i, :, 0]
        if s > 0:
            shifted = np.concatenate([np.repeat(row[0], s), row[:-s]])
        elif s < 0:
            k = -s
            shifted = np.concatenate([row[k:], np.repeat(row[-1], k)])
        else:
            shifted = row
        X_aug[i, :, 0] = shifted * scales[i] + noise[i]

    X_aug[:, :, 0] = normalize_beats_minmax(X_aug[:, :, 0])
    return X_aug, y.copy()


def load_data(data_path: str):
    """Nạp dữ liệu CSV inter-patient (có header) hoặc Kaggle (187 cột không header)."""
    print(f"Đang đọc dữ liệu từ: {data_path}...")
    df = pd.read_csv(data_path)

    if 'patient_id' in df.columns and 'label' in df.columns:
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        X = normalize_beats_minmax(df[feature_cols].values.astype(np.float32))
        y = df['label'].values.astype(np.int32)
        patient_ids = df['patient_id'].astype(str).values
        print(f"  ✓ Đã nạp tập Inter-patient: {len(X)} mẫu, {X.shape[1]} đặc trưng/nhịp, {len(np.unique(patient_ids))} bệnh nhân.")
        return X, y, patient_ids

    df_raw = pd.read_csv(data_path, header=None)
    X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
    y = df_raw.iloc[:, -1].values.astype(np.int32)
    X = resample_to_length(X_raw, target_len=200) if X_raw.shape[1] != 200 else X_raw
    return normalize_beats_minmax(X), y, None


def _fit_one_split(X_tr, y_tr, X_val, y_val, epochs: int, batch_size: int, rng: np.random.Generator, augment: bool):
    if augment:
        X_aug, y_aug = augment_beats(X_tr, y_tr, rng=rng, max_shift=6)
        X_fit = np.concatenate([X_tr, X_aug], axis=0)
        y_fit = np.concatenate([y_tr, y_aug], axis=0)
        perm = rng.permutation(len(X_fit))
        X_fit, y_fit = X_fit[perm], y_fit[perm]
    else:
        X_fit, y_fit = X_tr, y_tr

    classes = np.unique(y_tr)
    weights = np.sqrt(compute_class_weight(class_weight='balanced', classes=classes, y=y_tr))
    class_weights_dict = dict(zip(classes, weights))

    model = build_model(input_shape=(200, 1), num_classes=5)
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=0.001),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    callbacks = [
        tf.keras.callbacks.EarlyStopping(
            monitor='val_loss', patience=5, restore_best_weights=True, verbose=1
        ),
        tf.keras.callbacks.ReduceLROnPlateau(
            monitor='val_loss', factor=0.5, patience=2, min_lr=1e-5, verbose=1
        )
    ]
    history = model.fit(
        X_fit, y_fit,
        validation_data=(X_val, y_val),
        epochs=epochs,
        batch_size=batch_size,
        class_weight=class_weights_dict,
        callbacks=callbacks,
        verbose=1
    )
    val_probs = model.predict(X_val, batch_size=256, verbose=0)
    val_preds = np.argmax(val_probs, axis=1)
    macro_f1 = float(f1_score(y_val, val_preds, labels=[0, 1, 2, 3], average='macro', zero_division=0))
    best_val_loss = float(min(history.history['val_loss']))
    best_val_acc = float(max(history.history['val_accuracy']))
    return model, history, dict(val_loss=best_val_loss, val_acc=best_val_acc, macro_f1=macro_f1)


def train(data_path: str = "ai_pipeline/data/mitbih_aami_ds1_train.csv",
          model_save_path: str = "ai_pipeline/ecg_model.keras",
          mode: str = "inter-patient",
          epochs: int = 18,
          batch_size: int = 128,
          cv_folds: int = 1,
          quantization: str = "DEFAULT",
          augment: bool = True,
          export_tflite_flag: bool = True):

    print("================================================================================")
    print(f" KHỞI ĐỘNG HUẤN LUYỆN 1D-CNN (CHẾ ĐỘ: {mode.upper()}, CV-FOLDS: {cv_folds})")
    print("================================================================================")

    tf.keras.utils.set_random_seed(42)
    rng = np.random.default_rng(42)
    X, y, patient_ids = load_data(data_path)
    X = X.reshape(-1, 200, 1)

    best_model = None
    best_history = None

    if mode == "inter-patient" and patient_ids is not None:
        sgkf = StratifiedGroupKFold(n_splits=5, shuffle=True, random_state=42)
        splits = list(sgkf.split(X, y, groups=patient_ids))
        n_run = max(1, min(cv_folds, len(splits)))
        fold_stats = []
        best_score = -1.0

        for fold_idx in range(n_run):
            train_idx, val_idx = splits[fold_idx]
            train_patients = np.unique(patient_ids[train_idx])
            val_patients = np.unique(patient_ids[val_idx])
            overlap = set(train_patients) & set(val_patients)
            assert len(overlap) == 0, f"LỖI: Phát hiện rò rỉ bệnh nhân ở fold {fold_idx}: {overlap}"

            print(f"\n--- Fold {fold_idx + 1}/{n_run}: Train {len(train_idx)} mẫu ({len(train_patients)} BN) | Val {len(val_idx)} mẫu ({len(val_patients)} BN) ---")
            model, hist, stats = _fit_one_split(
                X[train_idx], y[train_idx], X[val_idx], y[val_idx],
                epochs=epochs, batch_size=batch_size, rng=rng, augment=augment
            )
            fold_stats.append(stats)
            print(f"  => Fold {fold_idx + 1}: val_acc={stats['val_acc']:.4f}, val_loss={stats['val_loss']:.4f}, macro_f1(N/S/V/F)={stats['macro_f1']:.4f}")
            if stats['macro_f1'] > best_score:
                best_score = stats['macro_f1']
                best_model = model
                best_history = hist

        if n_run > 1:
            mean_acc = np.mean([s['val_acc'] for s in fold_stats])
            mean_f1 = np.mean([s['macro_f1'] for s in fold_stats])
            print(f"\n=== TỔNG HỢP {n_run}-FOLD CV: mean_val_acc={mean_acc:.4f} | mean_macro_f1={mean_f1:.4f} | best_macro_f1={best_score:.4f} ===")
    else:
        print("\n Phân tầng ngẫu nhiên (Intra-patient Stratified Split)...")
        X_tr, X_val, y_tr, y_val = train_test_split(
            X, y, test_size=0.15, stratify=y, random_state=42, shuffle=True
        )
        best_model, best_history, stats = _fit_one_split(
            X_tr, y_tr, X_val, y_val, epochs=epochs, batch_size=batch_size, rng=rng, augment=augment
        )
        print(f"  => Val: val_acc={stats['val_acc']:.4f}, val_loss={stats['val_loss']:.4f}, macro_f1={stats['macro_f1']:.4f}")

    os.makedirs(os.path.dirname(os.path.abspath(model_save_path)), exist_ok=True)
    best_model.save(model_save_path)
    print(f"\n Lưu mô hình Keras thành công tại: {model_save_path}")

    if export_tflite_flag and export_and_quantize is not None:
        print(f"\n Tự động xuất mô hình sang TensorFlow Lite ({quantization})...")
        export_and_quantize(keras_model_path=model_save_path, quantization=quantization, calibration_csv=data_path)

    return best_model, best_history


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Huấn luyện mô hình 1D-CNN phân loại ECG")
    parser.add_argument("--data", type=str, default="ai_pipeline/data/mitbih_aami_ds1_train.csv")
    parser.add_argument("--model-out", type=str, default="ai_pipeline/ecg_model.keras")
    parser.add_argument("--mode", type=str, choices=["inter-patient", "intra-patient"], default="inter-patient")
    parser.add_argument("--epochs", type=int, default=18)
    parser.add_argument("--batch-size", type=int, default=128)
    parser.add_argument("--cv-folds", type=int, default=1, help="Số fold StratifiedGroupKFold cần chạy (1..5)")
    parser.add_argument("--quantization", type=str, default="DEFAULT", choices=["DEFAULT", "FLOAT16", "INT8"])
    parser.add_argument("--no-augment", action="store_true", help="Tắt tăng cường dữ liệu jitter/noise")
    args = parser.parse_args()

    train(
        data_path=args.data,
        model_save_path=args.model_out,
        mode=args.mode,
        epochs=args.epochs,
        batch_size=args.batch_size,
        cv_folds=args.cv_folds,
        quantization=args.quantization,
        augment=not args.no_augment,
    )
