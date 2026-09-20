import os
import sys
import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models
from sklearn.model_selection import train_test_split
from sklearn.utils.class_weight import compute_class_weight

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

def build_model(input_shape=(187, 1), num_classes=5):
    model = models.Sequential([
        layers.Input(shape=input_shape),
        # Block 1: Sóng tổng thể (P-QRS-T)
        layers.Conv1D(48, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 2: Đỉnh nhọn QRS
        layers.Conv1D(96, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 3: Đoạn ST & Sóng T
        layers.Conv1D(128, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        # Block 4: Đặc trưng vi mô
        layers.Conv1D(144, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.GlobalAveragePooling1D(),

        # Phân loại với Dropout 0.35 chống học vẹt
        layers.Dense(64, activation='relu'),
        layers.Dropout(0.35),
        layers.Dense(num_classes, activation='softmax')
    ])
    return model

def train(train_csv_path: str = "ai_pipeline/data/mitbih_train.csv", 
          model_save_path: str = "ai_pipeline/ecg_model.keras",
          epochs: int = 20,
          batch_size: int = 128):
    print(f"Đang đọc dữ liệu từ: {train_csv_path}...")
    df = pd.read_csv(train_csv_path, header=None)
    X = df.iloc[:, :-1].values.reshape(-1, 187, 1).astype(np.float32)
    y = df.iloc[:, -1].values.astype(np.int32)
    print(f"Tổng số mẫu: {len(X)}, Shape: {X.shape}")

    # Phân tầng (Stratified Split) và xáo trộn ngẫu nhiên để tránh việc dữ liệu bị sắp xếp theo lớp
    X_train, X_val, y_train, y_val = train_test_split(
        X, y, test_size=0.15, stratify=y, random_state=42, shuffle=True
    )
    print(f"Tập Train: {len(X_train)} mẫu, Tập Val: {len(X_val)} mẫu")

    # Cân bằng trọng số lớp (Class Weights)
    classes = np.unique(y_train)
    weights = compute_class_weight(class_weight='balanced', classes=classes, y=y_train)
    smoothed_weights = np.sqrt(weights)
    class_weights_dict = dict(zip(classes, smoothed_weights))
    print("Trọng số lớp (Class Weights):", {k: f"{v:.2f}" for k, v in class_weights_dict.items()})

    model = build_model()
    model.summary()
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=0.001),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )

    callbacks = [
        tf.keras.callbacks.EarlyStopping(monitor='val_loss', patience=4, restore_best_weights=True, verbose=1),
        tf.keras.callbacks.ReduceLROnPlateau(monitor='val_loss', factor=0.5, patience=2, min_lr=1e-5, verbose=1)
    ]

    print("\nBắt đầu huấn luyện mô hình 1D-CNN...")
    history = model.fit(
        X_train, y_train,
        validation_data=(X_val, y_val),
        epochs=epochs,
        batch_size=batch_size,
        class_weight=class_weights_dict,
        callbacks=callbacks,
        verbose=1
    )

    os.makedirs(os.path.dirname(os.path.abspath(model_save_path)), exist_ok=True)
    model.save(model_save_path)
    print(f"\n Huấn luyện thành công! Đã lưu model tại: {model_save_path}")
    return model, history

if __name__ == "__main__":
    train_path = sys.argv[1] if len(sys.argv) > 1 else "ai_pipeline/data/mitbih_train.csv"
    save_path = sys.argv[2] if len(sys.argv) > 2 else "ai_pipeline/ecg_model.keras"
    train(train_path, save_path)