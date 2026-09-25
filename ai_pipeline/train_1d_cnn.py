"""
train_1d_cnn.py
---------------
Huấn luyện mạng 1D-CNN trên dữ liệu ECG 200 điểm tối ưu hóa cho Galaxy Watch 7 (Exynos W1000).
Hỗ trợ 2 chế độ:
  1. Inter-patient (Khuyến nghị - Chuẩn AAMI EC57 / De Chazal 2004):
     - Huấn luyện trên tập DS1 (22 bệnh nhân).
     - Phân chia tập Validation theo GroupKFold trên mã bệnh nhân (patient_id) -> Đảm bảo 100% không rò rỉ dữ liệu giữa Train và Val.
     - Kiểm thử trên tập DS2 (22 bệnh nhân hoàn toàn mới).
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
from sklearn.model_selection import StratifiedGroupKFold, train_test_split
from sklearn.utils.class_weight import compute_class_weight

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

# Import hàm export tflite để tự động xuất sau khi train
try:
    from export_tflite import export_and_quantize
except ImportError:
    export_and_quantize = None

def build_model(input_shape=(200, 1), num_classes=5):
    """
    Kiến trúc 1D-CNN 4 khối tích chập tối ưu cho NPU/CPU Exynos W1000:
    - Kích thước model sau lượng tử hóa: < 300 KB (< 2 MB quy chuẩn).
    - Độ trễ suy luận: ~7-8 ms / lần suy luận.
    - GlobalAveragePooling1D giúp giảm thiểu tham số và chống overfitting cực tốt.
    """
    model = models.Sequential([
        layers.Input(shape=input_shape),

        # Block 1: Nhận diện hình thái sóng tổng thể (P-QRS-T)
        layers.Conv1D(48, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 2: Nhận diện sườn dốc và đỉnh nhọn QRS
        layers.Conv1D(96, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 3: Nhận diện đoạn ST chênh và sóng T
        layers.Conv1D(128, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 4: Trích xuất đặc trưng vi mô của phức bộ ngoại tâm thu
        layers.Conv1D(144, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.GlobalAveragePooling1D(),

        # Phân loại với Dropout 0.35
        layers.Dense(64, activation='relu'),
        layers.Dropout(0.35),
        layers.Dense(num_classes, activation='softmax')
    ])
    return model

def load_data(data_path: str, mode: str = "inter-patient"):
    """
    Nạp dữ liệu từ file CSV:
    - Nếu là inter-patient: CSV có 200 cột đặc trưng + cột 'label' + cột 'patient_id'.
    - Nếu là kaggle gốc: CSV có 187 cột đặc trưng + 1 cột nhãn (sẽ nội suy lên 200).
    """
    print(f"Đang đọc dữ liệu từ: {data_path}...")
    df = pd.read_csv(data_path)

    if 'patient_id' in df.columns and 'label' in df.columns:
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        X = df[feature_cols].values.astype(np.float32)
        y = df['label'].values.astype(np.int32)
        patient_ids = df['patient_id'].astype(str).values
        print(f"  ✓ Đã nạp tập Inter-patient: {len(X)} mẫu, {X.shape[1]} đặc trưng/nhịp, {len(np.unique(patient_ids))} bệnh nhân.")
        return X, y, patient_ids

    # Trường hợp đọc file kaggle CSV không có header
    df_raw = pd.read_csv(data_path, header=None)
    X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
    y = df_raw.iloc[:, -1].values.astype(np.int32)
    
    # Nội suy tuyến tính lên 200 điểm nếu cần
    if X_raw.shape[1] != 200:
        print(f"  [Nội suy] Chuyển đổi từ {X_raw.shape[1]} điểm sang 200 điểm...")
        x_old = np.linspace(0.0, 1.0, X_raw.shape[1])
        x_new = np.linspace(0.0, 1.0, 200)
        indices = np.searchsorted(x_old, x_new)
        indices = np.clip(indices, 1, X_raw.shape[1] - 1)
        x0 = x_old[indices - 1]
        x1 = x_old[indices]
        weight = ((x_new - x0) / (x1 - x0)).astype(np.float32)
        X = X_raw[:, indices - 1] * (1.0 - weight) + X_raw[:, indices] * weight
    else:
        X = X_raw

    patient_ids = None
    return X, y, patient_ids

def train(data_path: str = "ai_pipeline/data/mitbih_aami_ds1_train.csv",
          model_save_path: str = "ai_pipeline/ecg_model.keras",
          mode: str = "inter-patient",
          epochs: int = 20,
          batch_size: int = 128,
          export_tflite_flag: bool = True):
    
    print("================================================================================")
    print(f" KHỞI ĐỘNG HUẤN LUYỆN 1D-CNN (CHẾ ĐỘ: {mode.upper()})")
    print("================================================================================")

    X, y, patient_ids = load_data(data_path, mode=mode)
    target_len = 200
    X = X.reshape(-1, target_len, 1)

    if mode == "inter-patient" and patient_ids is not None:
        print("\n Áp dụng StratifiedGroupKFold theo ID bệnh nhân cho tập Validation:")
        print("   -> Bệnh nhân trong tập Validation được tách biệt hoàn toàn khỏi tập Train!")
        sgkf = StratifiedGroupKFold(n_splits=5, shuffle=True, random_state=42)
        train_idx, val_idx = next(sgkf.split(X, y, groups=patient_ids))

        X_train, y_train = X[train_idx], y[train_idx]
        X_val, y_val = X[val_idx], y[val_idx]
        train_patients = np.unique(patient_ids[train_idx])
        val_patients = np.unique(patient_ids[val_idx])

        print(f"   - Tập Train: {len(X_train)} mẫu từ {len(train_patients)} bệnh nhân: {list(train_patients)}")
        print(f"   - Tập Val  : {len(X_val)} mẫu từ {len(val_patients)} bệnh nhân: {list(val_patients)}")
        # Xác minh rò rỉ
        overlap = set(train_patients).intersection(set(val_patients))
        assert len(overlap) == 0, f"LỖI: Phát hiện rò rỉ bệnh nhân giữa Train và Val: {overlap}"
        print("   ->  Xác nhận: 0% rò rỉ bệnh nhân giữa Train và Validation (Patient Leakage = 0%)")
    else:
        print("\n Phân tầng ngẫu nhiên (Intra-patient Stratified Split)...")
        X_train, X_val, y_train, y_val = train_test_split(
            X, y, test_size=0.15, stratify=y, random_state=42, shuffle=True
        )
        print(f"   - Tập Train: {len(X_train)} mẫu, Tập Val: {len(X_val)} mẫu")

    # Tính toán trọng số lớp để cân bằng dữ liệu (Class Weights)
    classes = np.unique(y_train)
    weights = compute_class_weight(class_weight='balanced', classes=classes, y=y_train)
    # Dùng căn bậc hai trọng số để làm mượt, tránh over-penalize lớp thiểu số
    smoothed_weights = np.sqrt(weights)
    class_weights_dict = dict(zip(classes, smoothed_weights))
    print("\n Trọng số cân bằng lớp (Class Weights):", {int(k): f"{v:.2f}" for k, v in class_weights_dict.items()})

    # Xây dựng mô hình
    model = build_model(input_shape=(target_len, 1), num_classes=5)
    model.summary()
    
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

    print(f"\n Bắt đầu huấn luyện mô hình 1D-CNN trong {epochs} epochs...")
    history = model.fit(
        X_train, y_train,
        validation_data=(X_val, y_val),
        epochs=epochs,
        batch_size=batch_size,
        class_weight=class_weights_dict,
        callbacks=callbacks,
        verbose=1
    )

    # Lưu mô hình Keras
    os.makedirs(os.path.dirname(os.path.abspath(model_save_path)), exist_ok=True)
    model.save(model_save_path)
    print(f"\n Lưu mô hình Keras thành công tại: {model_save_path}")

    # Tự động xuất và lượng tử hóa sang TFLite
    if export_tflite_flag and export_and_quantize is not None:
        print("\n Tự động xuất mô hình sang TensorFlow Lite cho Wear OS...")
        export_and_quantize(keras_model_path=model_save_path, quantization="DEFAULT")

    return model, history

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Huấn luyện mô hình 1D-CNN phân loại ECG")
    parser.add_argument("--data", type=str, default="ai_pipeline/data/mitbih_aami_ds1_train.csv",
                        help="Đường dẫn file dữ liệu train")
    parser.add_argument("--model-out", type=str, default="ai_pipeline/ecg_model.keras",
                        help="Đường dẫn lưu file .keras")
    parser.add_argument("--mode", type=str, choices=["inter-patient", "intra-patient"], default="inter-patient",
                        help="Chế độ phân chia: 'inter-patient' (chuẩn AAMI) hoặc 'intra-patient'")
    parser.add_argument("--epochs", type=int, default=18, help="Số epochs huấn luyện")
    parser.add_argument("--batch-size", type=int, default=128, help="Kích thước batch")
    args = parser.parse_args()

    train(data_path=args.data,
          model_save_path=args.model_out,
          mode=args.mode,
          epochs=args.epochs,
          batch_size=args.batch_size)