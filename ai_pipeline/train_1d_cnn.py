"""
train_1d_cnn.py
---------------
Huấn luyện mạng 1D-CNN trên dữ liệu ECG 200 điểm tối ưu hóa cho Galaxy Watch 7 (Exynos W1000).
Hỗ trợ 2 chế độ:
  1. Inter-patient (Khuyến nghị - Chuẩn AAMI EC57 / De Chazal 2004):
     - Đánh giá bằng StratifiedGroupKFold 5-fold theo `patient_id` trên DS1 (0% rò rỉ bệnh nhân).
     - Model xuất ra đồng hồ được huấn luyện lại trên TOÀN BỘ 22 bệnh nhân DS1. DS2 chỉ dùng để chấm điểm cuối.
     - Dự đoán ngoài fold (OOF) được lưu lại để huấn luyện tầng 2 (train_beat_context.py), cả trên nhịp gốc lẫn
       trên bản DS1 có nhiễu thật của đồng hồ (watch_noise.py).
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
from sklearn.metrics import classification_report
from sklearn.model_selection import StratifiedGroupKFold, train_test_split

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from preprocess import resample_to_length
from watch_noise import augment_with_watch_noise, noisy_session_copy, session_keys

try:
    from export_tflite import export_and_quantize
except ImportError:
    export_and_quantize = None

CV_FOLDS = 5
BATCH_SIZE = 64
# Nhịp N chiếm 90% và gần giống hệt nhau trong cùng một người: mỗi epoch chỉ lấy ngẫu nhiên tối đa 500 nhịp N
# mỗi bệnh nhân (epoch sau lấy nhịp khác), để một vài bệnh nhân không lấn át phần còn lại.
MAX_NORMAL_PER_PATIENT = 500
# Trọng số lớp N, S, V, F, Q. S và F hiếm nhất; Q chỉ có 8 nhịp nên không tăng.
CLASS_WEIGHTS = np.array([1.0, 2.5, 1.0, 3.0, 1.0], dtype=np.float32)


def build_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc 1D-CNN 4 khối tích chập tối ưu cho NPU/CPU Exynos W1000:
    - Kích thước model sau lượng tử hóa: < 300 KB (< 2 MB quy chuẩn).
    - Độ trễ suy luận: ~7-8 ms / lần suy luận.
    """
    model = models.Sequential([
        layers.Input(shape=input_shape),

        layers.Conv1D(48, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(96, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(128, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(144, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.95),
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


def augment_beats(X: np.ndarray, rng: np.random.Generator, max_shift: int = 4) -> np.ndarray:
    """Dịch đỉnh R ±max_shift mẫu, thêm nhiễu trắng mức ngẫu nhiên và trôi đường nền nhẹ, chuẩn hóa lại, rồi thêm
    nhiễu thật của Galaxy Watch 7 cho phần lớn số nhịp (watch_noise.py): MIT-BIH sạch hơn sóng đo ở đầu ngón tay nhiều."""
    n, length = X.shape
    shifts = rng.integers(-max_shift, max_shift + 1, size=n)
    index = np.clip(np.arange(length)[None] - shifts[:, None], 0, length - 1)
    out = np.take_along_axis(X, index, axis=1)
    out = out + rng.normal(0.0, 1.0, size=out.shape) * rng.uniform(0.0, 0.03, size=(n, 1))
    out = out + rng.uniform(-0.08, 0.08, size=(n, 1)) * np.linspace(0.0, 1.0, length)[None]
    return augment_with_watch_noise(normalize_beats_minmax(out), rng)


def load_session_keys(data_path: str) -> np.ndarray:
    """Khóa phiên 30 s của từng nhịp (bệnh nhân + phiên), để bản DS1 có nhiễu mang một mức nhiễu cho mỗi phiên."""
    return session_keys(pd.read_csv(data_path, usecols=["patient_id", "session_id"], dtype={"patient_id": str}))


def load_data(data_path: str):
    """Nạp dữ liệu CSV inter-patient (có header) hoặc Kaggle (187 cột không header)."""
    print(f"Đang đọc dữ liệu từ: {data_path}...")
    df = pd.read_csv(data_path)

    if 'patient_id' in df.columns and 'label' in df.columns:
        X = normalize_beats_minmax(df[[f"f_{i}" for i in range(200)]].values.astype(np.float32))
        y = df['label'].values.astype(np.int32)
        patient_ids = df['patient_id'].astype(str).values
        print(f"  ✓ Đã nạp tập Inter-patient: {len(X)} mẫu, {X.shape[1]} đặc trưng/nhịp, {len(np.unique(patient_ids))} bệnh nhân.")
        return X, y, patient_ids

    df_raw = pd.read_csv(data_path, header=None)
    X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
    y = df_raw.iloc[:, -1].values.astype(np.int32)
    X = resample_to_length(X_raw, target_len=200) if X_raw.shape[1] != 200 else X_raw
    return normalize_beats_minmax(X), y, None


class BalancedBeats(tf.keras.utils.PyDataset):
    """Sinh lô huấn luyện đã tăng cường; mỗi epoch chọn lại nhịp N của từng bệnh nhân."""

    def __init__(self, X, y, patient_ids, seed):
        super().__init__()
        self.X, self.y = X, y
        self.rng = np.random.default_rng(seed)
        self.abnormal = np.where(y != 0)[0]
        if patient_ids is None:
            self.normal_groups = [(np.where(y == 0)[0], None)]
        else:
            self.normal_groups = [(np.where((patient_ids == p) & (y == 0))[0], MAX_NORMAL_PER_PATIENT)
                                  for p in np.unique(patient_ids)]
        self.on_epoch_end()

    def __len__(self):
        return len(self.order) // BATCH_SIZE

    def __getitem__(self, i):
        idx = self.order[i * BATCH_SIZE:(i + 1) * BATCH_SIZE]
        return augment_beats(self.X[idx], self.rng)[:, :, None], self.y[idx], CLASS_WEIGHTS[self.y[idx]]

    def on_epoch_end(self):
        picked = [self.abnormal] + [self.rng.permutation(group)[:limit] for group, limit in self.normal_groups]
        self.order = self.rng.permutation(np.concatenate(picked))


def fit_model(build_fn, X, y, patient_ids, epochs: int, seed: int):
    tf.keras.utils.set_random_seed(seed)
    model = build_fn()
    data = BalancedBeats(X, y, patient_ids, seed)
    schedule = tf.keras.optimizers.schedules.CosineDecay(1.5e-3, len(data) * epochs)
    model.compile(optimizer=tf.keras.optimizers.AdamW(schedule, weight_decay=1e-3), loss='sparse_categorical_crossentropy')
    model.fit(data, epochs=epochs, verbose=2)
    return model


def predict(model, X) -> np.ndarray:
    return model.predict(X[:, :, None], batch_size=512, verbose=0)


def print_scores(title: str, y_true, y_pred):
    print(f"\n=== {title} ===")
    print(classification_report(y_true, y_pred, labels=[0, 1, 2, 3], target_names=["N", "S", "V", "F"], digits=4, zero_division=0))


def train_inter_patient(build_fn, name: str, X, y, patient_ids, epochs: int, data_dir: str, cross_validate: bool = True,
                        sessions: np.ndarray = None):
    """Chấm điểm bằng 5-fold theo bệnh nhân, lưu OOF cho tầng 2, rồi huấn luyện model cuối trên toàn bộ DS1.
    Có `sessions` thì lưu thêm OOF trên bản DS1 có nhiễu đồng hồ (`oof_noisy`), tầng 2 cần cả hai."""
    if cross_validate:
        oof = np.zeros((len(X), 5), dtype=np.float32)
        noisy = noisy_session_copy(X, sessions) if sessions is not None else None
        oof_noisy = np.zeros_like(oof)
        folds = StratifiedGroupKFold(n_splits=CV_FOLDS, shuffle=True, random_state=42)
        for fold, (train_idx, val_idx) in enumerate(folds.split(X, y, groups=patient_ids)):
            overlap = set(patient_ids[train_idx]) & set(patient_ids[val_idx])
            assert not overlap, f"LỖI: Phát hiện rò rỉ bệnh nhân ở fold {fold}: {overlap}"
            print(f"\n--- {name} fold {fold + 1}/{CV_FOLDS}: kiểm tra trên {', '.join(np.unique(patient_ids[val_idx]))} ---")
            model = fit_model(build_fn, X[train_idx], y[train_idx], patient_ids[train_idx], epochs, seed=fold)
            oof[val_idx] = predict(model, X[val_idx])
            if noisy is not None:
                oof_noisy[val_idx] = predict(model, noisy[val_idx])
        print_scores(f"{name}: 5-fold theo bệnh nhân trên DS1 (argmax)", y, oof.argmax(axis=1))
        saved = {"oof": oof}
        if noisy is not None:
            print_scores(f"{name}: 5-fold trên DS1 có nhiễu đồng hồ mức 0..0,07 (argmax)", y, oof_noisy.argmax(axis=1))
            saved["oof_noisy"] = oof_noisy
        np.savez_compressed(os.path.join(data_dir, f"oof_{name}.npz"), **saved)

    print(f"\n--- {name}: huấn luyện model cuối trên toàn bộ DS1 ---")
    return fit_model(build_fn, X, y, patient_ids, epochs, seed=99)


def train(data_path: str = "ai_pipeline/data/mitbih_aami_ds1_train.csv",
          model_save_path: str = "ai_pipeline/ecg_model.keras",
          mode: str = "inter-patient",
          epochs: int = 10,
          quantization: str = "DEFAULT",
          cross_validate: bool = True,
          export_tflite_flag: bool = True):

    print("================================================================================")
    print(f" KHỞI ĐỘNG HUẤN LUYỆN 1D-CNN (CHẾ ĐỘ: {mode.upper()})")
    print("================================================================================")

    X, y, patient_ids = load_data(data_path)

    if mode == "inter-patient" and patient_ids is not None:
        model = train_inter_patient(build_model, "ecg_1d_cnn", X, y, patient_ids, epochs,
                                    os.path.dirname(os.path.abspath(data_path)), cross_validate,
                                    sessions=load_session_keys(data_path))
    else:
        print("\n Phân tầng ngẫu nhiên (Intra-patient Stratified Split)...")
        X_tr, X_val, y_tr, y_val = train_test_split(X, y, test_size=0.15, stratify=y, random_state=42, shuffle=True)
        model = fit_model(build_model, X_tr, y_tr, None, epochs, seed=99)
        print_scores("Intra-patient (argmax)", y_val, predict(model, X_val).argmax(axis=1))

    os.makedirs(os.path.dirname(os.path.abspath(model_save_path)), exist_ok=True)
    model.save(model_save_path)
    print(f"\n Lưu mô hình Keras thành công tại: {model_save_path}")

    if export_tflite_flag and export_and_quantize is not None:
        print(f"\n Tự động xuất mô hình sang TensorFlow Lite ({quantization})...")
        export_and_quantize(keras_model_path=model_save_path, quantization=quantization, calibration_csv=data_path)
        print(" Tiếp theo: create_additional_models.py (Tiny-CNN) rồi train_beat_context.py (tầng 2 phải khớp CNN mới).")
    return model


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Huấn luyện mô hình 1D-CNN phân loại ECG")
    parser.add_argument("--data", type=str, default="ai_pipeline/data/mitbih_aami_ds1_train.csv")
    parser.add_argument("--model-out", type=str, default="ai_pipeline/ecg_model.keras")
    parser.add_argument("--mode", type=str, choices=["inter-patient", "intra-patient"], default="inter-patient")
    parser.add_argument("--epochs", type=int, default=10)
    parser.add_argument("--quantization", type=str, default="DEFAULT", choices=["DEFAULT", "FLOAT16", "INT8"])
    parser.add_argument("--no-cv", action="store_true",
                        help="Bỏ kiểm định chéo (nhanh hơn, nhưng không tạo OOF mới cho tầng 2)")
    args = parser.parse_args()

    train(
        data_path=args.data,
        model_save_path=args.model_out,
        mode=args.mode,
        epochs=args.epochs,
        quantization=args.quantization,
        cross_validate=not args.no_cv,
    )
