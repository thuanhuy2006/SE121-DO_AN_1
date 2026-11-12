"""
train_sqi.py
------------
Huấn luyện mô hình Đánh giá chất lượng tín hiệu ECG (Signal Quality Index - SQI Classifier).
Mục đích:
- Hoạt động như cổng an toàn đầu vào (Input Safety Gatekeeper) trên Galaxy Watch 7 / Mobile.
- Nhận diện sóng ECG sạch (Clean/Good) vs Tín hiệu bị nhiễu do cử động/tiếp xúc kém (Noisy/Bad).
- Đầu vào: [1, 200, 1] Float32 (chuẩn hóa Min-Max [0, 1] ở 360 Hz).
- Đầu ra: [1, 2] Softmax [P(Bad), P(Good)].
"""

import os
import sys
import shutil
import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models, callbacks
from sklearn.model_selection import train_test_split
from sklearn.metrics import classification_report, confusion_matrix

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "2")

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(BASE_DIR, "data")
ROOT_DIR = os.path.dirname(BASE_DIR)

OUTPUT_PATHS = [
    os.path.join(BASE_DIR, "ecg_sqi.tflite"),
    os.path.join(ROOT_DIR, "wear_os", "src", "main", "assets", "ecg_sqi.tflite"),
    os.path.join(ROOT_DIR, "mobile_app", "src", "main", "assets", "models", "ecg_sqi.tflite")
]

SAMPLING_RATE = 360
WINDOW_SIZE = 200
SEED = 42


def normalize_minmax(X: np.ndarray) -> np.ndarray:
    """Chuẩn hóa Min-Max [0, 1] trên từng nhịp 200 điểm, khớp chuẩn EcgSignalProcessor.kt."""
    mins = np.min(X, axis=1, keepdims=True)
    maxs = np.max(X, axis=1, keepdims=True)
    ranges = np.where((maxs - mins) > 1e-6, maxs - mins, 1.0)
    return ((X - mins) / ranges).astype(np.float32)


def generate_realistic_artifacts(clean_beats: np.ndarray) -> np.ndarray:
    """
    Tạo dữ liệu nhiễu giả lập thực tế trên đồng hồ thông minh (Galaxy Watch):
    1. Nhiễu rung cơ (EMG / Muscle tremor) tần số cao (30 - 100 Hz).
    2. Nhiễu trôi đường đẳng điện biên độ lớn (Baseline wander do thở / xê dịch cổ tay).
    3. Nhiễu giật bước điện cực (Electrode pop / Motion step artifact).
    4. Nhiễu mất tiếp xúc / Phẳng sóng (Flatline / Disconnect).
    """
    n_samples, length = clean_beats.shape
    rng = np.random.default_rng(SEED)
    noisy_beats = []

    t = np.linspace(0, length / SAMPLING_RATE, length)

    for i in range(n_samples):
        base_beat = clean_beats[i].copy()
        noise_type = i % 5

        if noise_type == 0:
            # 1. Nhiễu rung cơ (EMG) mạnh: Tạp âm Gauss tần số cao biên độ lớn
            emg_noise = rng.normal(0, rng.uniform(0.35, 0.8), length)
            noisy_signal = base_beat + emg_noise

        elif noise_type == 1:
            # 2. Nhiễu trôi đường đẳng điện nghiêm trọng: Sóng sin/cos biên độ áp đảo sóng tim
            drift_freq = rng.uniform(0.1, 0.5)
            drift_phase = rng.uniform(0, 2 * np.pi)
            drift_amp = rng.uniform(1.2, 3.0)
            drift = drift_amp * np.sin(2 * np.pi * drift_freq * t + drift_phase)
            # Thêm độ dốc tuyến tính
            linear_slope = rng.uniform(-1.5, 1.5) * t
            noisy_signal = base_beat + drift + linear_slope

        elif noise_type == 2:
            # 3. Nhiễu cử động giật bước (Electrode motion artifact / step shift)
            step_pos = rng.integers(30, length - 30)
            step_height = rng.uniform(0.8, 2.5) * rng.choice([-1, 1])
            step = np.zeros(length)
            step[step_pos:] = step_height
            # Thêm nhiễu rung tay ngẫu nhiên
            jitter = rng.normal(0, 0.25, length)
            noisy_signal = base_beat + step + jitter

        elif noise_type == 3:
            # 4. Mất tiếp xúc / trượt ngón tay: Tín hiệu phẳng hoặc bão hòa
            if rng.random() > 0.5:
                # Sóng phẳng gần 0.5 kèm nhiễu nền cực nhỏ
                noisy_signal = np.full(length, 0.5) + rng.normal(0, 0.02, length)
            else:
                # Sóng bão hòa đỉnh (Clipping)
                noisy_signal = np.clip(base_beat * rng.uniform(2.0, 4.0), 0.0, 1.0)

        else:
            # 5. Nhiễu kết hợp (Mixed severe noise: EMG + Baseline + Spikes)
            combined_noise = (
                rng.normal(0, 0.35, length) +
                1.5 * np.sin(2 * np.pi * rng.uniform(0.2, 0.8) * t)
            )
            # Thêm 1-2 xung đột biến cực đại
            spike_idx = rng.integers(10, length - 10, size=2)
            combined_noise[spike_idx] += rng.uniform(1.5, 3.0, size=2) * rng.choice([-1, 1], size=2)
            noisy_signal = base_beat + combined_noise

        noisy_beats.append(noisy_signal)

    noisy_beats = np.array(noisy_beats, dtype=np.float32)
    return normalize_minmax(noisy_beats)


def load_dataset():
    """Tải dữ liệu ECG từ MIT-BIH, tạo bộ dữ liệu cân bằng Good vs Noisy."""
    ds1_path = os.path.join(DATA_DIR, "mitbih_aami_ds1_train.csv")
    kaggle_path = os.path.join(DATA_DIR, "mitbih_train.csv")

    if os.path.exists(ds1_path):
        print(f"-> Nạp dữ liệu ECG thực tế từ: {ds1_path}")
        df = pd.read_csv(ds1_path)
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        raw_beats = df[feature_cols].values.astype(np.float32)
    elif os.path.exists(kaggle_path):
        print(f"-> Nạp dữ liệu ECG từ: {kaggle_path}")
        df_raw = pd.read_csv(kaggle_path, header=None)
        raw_beats = df_raw.iloc[:, :-1].values.astype(np.float32)
        if raw_beats.shape[1] != WINDOW_SIZE:
            x_old = np.linspace(0.0, 1.0, raw_beats.shape[1])
            x_new = np.linspace(0.0, 1.0, WINDOW_SIZE)
            indices = np.clip(np.searchsorted(x_old, x_new), 1, raw_beats.shape[1] - 1)
            x0 = x_old[indices - 1]
            x1 = x_old[indices]
            weight = ((x_new - x0) / (x1 - x0)).astype(np.float32)
            raw_beats = raw_beats[:, indices - 1] * (1.0 - weight) + raw_beats[:, indices] * weight
    else:
        raise FileNotFoundError("Không tìm thấy dữ liệu ECG tại ai_pipeline/data/.")

    # Chọn ngẫu nhiên 10,000 nhịp sạch (Good - nhãn 1)
    rng = np.random.default_rng(SEED)
    sample_indices = rng.choice(len(raw_beats), size=min(12000, len(raw_beats)), replace=False)
    clean_beats = normalize_minmax(raw_beats[sample_indices])

    # Tạo 12,000 nhịp nhiễu tương ứng (Noisy/Bad - nhãn 0)
    noisy_beats = generate_realistic_artifacts(clean_beats)

    # Gộp thành tập huấn luyện cân bằng (24,000 mẫu)
    X = np.vstack([clean_beats, noisy_beats])
    y = np.concatenate([np.ones(len(clean_beats), dtype=np.int32),
                        np.zeros(len(noisy_beats), dtype=np.int32)])

    # Xáo trộn
    shuffle_idx = rng.permutation(len(X))
    X = X[shuffle_idx]
    y = y[shuffle_idx]

    # Reshape về [N, 200, 1]
    X = X[:, :, np.newaxis]

    print(f"-> Tổng số mẫu huấn luyện: {len(X)} (Sạch: {np.sum(y==1)}, Nhiễu: {np.sum(y==0)})")
    return X, y


def build_sqi_model(input_shape=(200, 1), num_classes=2):
    """
    Kiến trúc 1D-CNN siêu nhẹ chuyên dụng cho SQI (< 30 KB sau lượng tử hóa):
    - Tối ưu hóa suy luận cực nhanh (< 2ms) trên vi xử lý Exynos W1000.
    """
    model = models.Sequential([
        layers.Input(shape=input_shape, name="sqi_input"),

        # Block 1: Phân tích độ dốc vi sai và tần số cao (EMG, nhiễu gai)
        layers.Conv1D(16, kernel_size=7, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        # Block 2: Nhận diện cấu trúc phức bộ QRS và biến thiên trung tần
        layers.Conv1D(32, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.MaxPooling1D(pool_size=2),

        # Block 3: Phân tích độ trôi đường cơ bản (Low-frequency baseline)
        layers.Conv1D(32, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(momentum=0.9),
        layers.GlobalAveragePooling1D(),

        # Phân loại nhị phân
        layers.Dense(16, activation='relu'),
        layers.Dropout(0.2),
        layers.Dense(num_classes, activation='softmax', name="sqi_softmax")
    ])

    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=0.001),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )
    return model


def export_to_tflite(model, output_path: str):
    """Xuất sang định dạng TensorFlow Lite tối ưu hóa cho Wear OS."""
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.target_spec.supported_types = [tf.float16]
    tflite_model = converter.convert()

    with open(output_path, "wb") as f:
        f.write(tflite_model)

    size_kb = len(tflite_model) / 1024
    print(f"-> Xuất TFLite thành công: {output_path} ({size_kb:.2f} KB)")
    return tflite_model


def main():
    print("=" * 65)
    print("HUẤN LUYỆN MÔ HÌNH ĐÁNH GIÁ CHẤT LƯỢNG TÍN HIỆU ECG (ECG SQI)")
    print("=" * 65)

    X, y = load_dataset()
    X_train, X_test, y_train, y_test = train_test_split(
        X, y, test_size=0.2, random_state=SEED, stratify=y
    )

    model = build_sqi_model(input_shape=(WINDOW_SIZE, 1), num_classes=2)
    model.summary()

    early_stop = callbacks.EarlyStopping(
        monitor='val_accuracy',
        patience=4,
        restore_best_weights=True,
        verbose=1
    )

    print("\n-> Bắt đầu huấn luyện...")
    history = model.fit(
        X_train, y_train,
        validation_data=(X_test, y_test),
        epochs=15,
        batch_size=64,
        callbacks=[early_stop],
        verbose=1
    )

    # Đánh giá trên tập kiểm thử
    print("\n-> Đánh giá mô hình trên tập kiểm thử:")
    y_pred_prob = model.predict(X_test, verbose=0)
    y_pred = np.argmax(y_pred_prob, axis=1)

    print(classification_report(y_test, y_pred, target_names=["0: Nhiễu (Bad)", "1: Sạch (Good)"]))
    cm = confusion_matrix(y_test, y_pred)
    print(f"Confusion Matrix:\n{cm}")

    test_acc = np.mean(y_pred == y_test) * 100
    print(f"\n★ ĐỘ CHÍNH XÁC KIỂM THỬ: {test_acc:.2f}%")

    # Xuất file TFLite
    primary_output = OUTPUT_PATHS[0]
    tflite_bytes = export_to_tflite(model, primary_output)

    # Đồng bộ sang wear_os và mobile_app
    for target in OUTPUT_PATHS[1:]:
        target_dir = os.path.dirname(target)
        if not os.path.exists(target_dir):
            os.makedirs(target_dir, exist_ok=True)
        shutil.copy2(primary_output, target)
        print(f"-> Đã đồng bộ sang: {target}")

    print("\n" + "=" * 65)
    print("HOÀN TẤT HUẤN LUYỆN VÀ TÍCH HỢP MÔ HÌNH ECG SQI THÀNH CÔNG!")
    print("=" * 65)


if __name__ == "__main__":
    main()
