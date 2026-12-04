"""
train_beat_context.py
---------------------
Tầng 2: phân loại lại từng nhịp trong bối cảnh cả phiên đo 30 giây, xuất ra `beat_context.bin`.

Đầu vào là 25 đặc trưng của beat_context_features.py (nhịp đến sớm hay không, giống nhịp trội của chính người đo
đến đâu, xác suất từ 1D-CNN). Mô hình là cây tăng cường gradient nhỏ: trên kiểm định chéo theo bệnh nhân nó hơn hẳn
MLP cùng cỡ, và chạy được bằng Kotlin thuần nên có thể kiểm thử nguyên mô hình thật mà không cần thiết bị.

Tránh rò rỉ: xác suất CNN của DS1 là dự đoán NGOÀI fold (oof_*.npz do train_1d_cnn.py và create_additional_models.py
lưu). Huấn luyện chung trên OOF của cả hai CNN để tầng này dùng được với model nào đang chạy trên đồng hồ.
DS2 không tham gia chọn bất cứ tham số nào.

Định dạng beat_context.bin (little-endian), đọc bởi BeatContextClassifier.kt:
  4 byte "BCT1" | int32 số đặc trưng | int32 số lớp | float32[số lớp] điểm nền | int32 số cây
  mỗi cây: int32 lớp | int32 số nút | mỗi nút: int16 đặc trưng (-1 là lá), int16 con trái, int16 con phải,
           float32 ngưỡng (x <= ngưỡng thì sang trái) hoặc giá trị lá
"""

import os
import shutil
import struct
import sys

import numpy as np
import pandas as pd
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.metrics import classification_report
from sklearn.model_selection import StratifiedGroupKFold

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from beat_context_features import NUM_FEATURES, extract_context_features

DATA_DIR = os.path.join(THIS_DIR, "data")
REPO_ROOT = os.path.abspath(os.path.join(THIS_DIR, ".."))
OUTPUT_PATH = os.path.join(THIS_DIR, "beat_context.bin")
WATCH_ASSET = os.path.join(REPO_ROOT, "wear_os", "src", "main", "assets", "beat_context.bin")
WATCH_GOLDEN = os.path.join(REPO_ROOT, "wear_os", "src", "test", "resources", "beat_context_golden.csv")
CNN_NAMES = ("ecg_1d_cnn", "ecg_tiny_cnn")
MAGIC = b"BCT1"
NUM_CLASSES = 5

PARAMS = dict(max_iter=60, learning_rate=0.12, max_leaf_nodes=8, min_samples_leaf=40, l2_regularization=5.0, random_state=0)
# Tổng trọng số tối đa mỗi bệnh nhân cho từng lớp, để một người có hàng trăm nhịp giống nhau không quyết định mô hình
PATIENT_CAP = {0: 500, 1: 100, 2: 200, 3: 200, 4: 200}
CLASS_WEIGHT = {0: 1.0, 1: 2.0, 2: 1.0, 3: 1.0, 4: 1.0}


def features_by_session(df: pd.DataFrame, probs: np.ndarray) -> np.ndarray:
    """Tính đặc trưng ngữ cảnh cho từng phiên 30 s; thứ tự hàng giữ nguyên như df."""
    beats = df[[f"f_{i}" for i in range(200)]].values.astype(np.float32)
    out = np.empty((len(df), NUM_FEATURES), dtype=np.float32)
    for _, rows in df.groupby(["patient_id", "session_id"], sort=False).indices.items():
        features = extract_context_features(df["peak_sample"].values[rows], beats[rows], probs[rows])
        if features is None:
            raise ValueError("Phiên quá ngắn lọt vào dataset, hãy chạy lại build_aami_interpatient_dataset.py")
        out[rows] = features
    return out


def sample_weights(y: np.ndarray, patients: np.ndarray) -> np.ndarray:
    weights = np.ones(len(y))
    for patient in np.unique(patients):
        for label, cap in PATIENT_CAP.items():
            mask = (patients == patient) & (y == label)
            if mask.any():
                weights[mask] = min(1.0, cap / mask.sum()) * CLASS_WEIGHT[label]
    return weights


def fit(feature_sets: list, y: np.ndarray, patients: np.ndarray) -> HistGradientBoostingClassifier:
    """Mỗi CNN góp một bản sao của dữ liệu, tổng trọng số không đổi."""
    weights = np.tile(sample_weights(y, patients) / len(feature_sets), len(feature_sets))
    return HistGradientBoostingClassifier(**PARAMS).fit(np.concatenate(feature_sets), np.tile(y, len(feature_sets)), sample_weight=weights)


def predict(model: HistGradientBoostingClassifier, X: np.ndarray) -> np.ndarray:
    probs = np.zeros((len(X), NUM_CLASSES))
    probs[:, model.classes_.astype(int)] = model.predict_proba(X)
    return probs


def serialize(model: HistGradientBoostingClassifier) -> bytes:
    classes = model.classes_.astype(int)
    baseline = np.full(NUM_CLASSES, -1e9, dtype=np.float32)  # lớp không có trong dữ liệu huấn luyện: xác suất 0
    baseline[classes] = np.asarray(model._baseline_prediction).ravel()
    trees = [(int(classes[k]), predictor.nodes) for iteration in model._predictors for k, predictor in enumerate(iteration)]

    out = bytearray(MAGIC)
    out += struct.pack("<ii", NUM_FEATURES, NUM_CLASSES)
    out += baseline.astype("<f4").tobytes()
    out += struct.pack("<i", len(trees))
    for label, nodes in trees:
        out += struct.pack("<ii", label, len(nodes))
        for node in nodes:
            if node["is_leaf"]:
                out += struct.pack("<hhhf", -1, 0, 0, node["value"])
            else:
                out += struct.pack("<hhhf", node["feature_idx"], node["left"], node["right"], node["num_threshold"])
    return bytes(out)


class BeatContextModel:
    """Bộ đọc beat_context.bin bằng Python, tính y hệt BeatContextClassifier.kt."""

    def __init__(self, path: str = OUTPUT_PATH):
        with open(path, "rb") as f:
            data = f.read()
        if data[:4] != MAGIC:
            raise ValueError(f"{path} không phải beat_context.bin")
        self.num_features, self.num_classes = struct.unpack_from("<ii", data, 4)
        self.baseline = np.frombuffer(data, "<f4", self.num_classes, 12).astype(np.float64)
        offset = 12 + 4 * self.num_classes
        (num_trees,) = struct.unpack_from("<i", data, offset)
        offset += 4
        node_type = np.dtype([("feature", "<i2"), ("left", "<i2"), ("right", "<i2"), ("value", "<f4")])
        self.trees = []
        for _ in range(num_trees):
            label, count = struct.unpack_from("<ii", data, offset)
            self.trees.append((label, np.frombuffer(data, node_type, count, offset + 8)))
            offset += 8 + count * node_type.itemsize
        if offset != len(data):
            raise ValueError(f"{path} thừa hoặc thiếu dữ liệu")

    def predict(self, X: np.ndarray) -> np.ndarray:
        X = np.asarray(X, dtype=np.float32)
        scores = np.tile(self.baseline, (len(X), 1))
        rows = np.arange(len(X))
        for label, nodes in self.trees:
            at = np.zeros(len(X), dtype=np.int64)
            while True:
                inner = nodes["feature"][at] >= 0
                if not inner.any():
                    break
                node = nodes[at]
                go_left = X[rows, np.maximum(node["feature"], 0)] <= node["value"]
                at = np.where(inner, np.where(go_left, node["left"], node["right"]), at)
            scores[:, label] += nodes["value"][at]
        scores -= scores.max(axis=1, keepdims=True)
        exp = np.exp(scores)
        return (exp / exp.sum(axis=1, keepdims=True)).astype(np.float32)


def write_golden(features: np.ndarray):
    """Vài nhịp mẫu của mỗi lớp (đặc trưng + xác suất) để test Python và Kotlin cùng kiểm tra đúng mô hình vừa xuất."""
    probs = BeatContextModel().predict(features)
    labels = probs.argmax(axis=1)
    rows = np.concatenate([np.flatnonzero(labels == label)[:3] for label in range(NUM_CLASSES)])
    os.makedirs(os.path.dirname(WATCH_GOLDEN), exist_ok=True)
    np.savetxt(WATCH_GOLDEN, np.hstack([features[rows], probs[rows]]), fmt="%.9g", delimiter=",")


def report(title: str, y_true, y_pred):
    print(f"\n=== {title} ===")
    print(classification_report(y_true, y_pred, labels=[0, 1, 2, 3], target_names=["N", "S", "V", "F"], digits=4, zero_division=0))


def main():
    df = pd.read_csv(os.path.join(DATA_DIR, "mitbih_aami_ds1_train.csv"), dtype={"patient_id": str})
    y, patients = df["label"].values, df["patient_id"].values
    feature_sets = [features_by_session(df, np.load(os.path.join(DATA_DIR, f"oof_{name}.npz"))["oof"]) for name in CNN_NAMES]

    oof = [np.zeros((len(y), NUM_CLASSES)) for _ in CNN_NAMES]
    for train_idx, val_idx in StratifiedGroupKFold(8, shuffle=True, random_state=1).split(feature_sets[0], y, patients):
        model = fit([X[train_idx] for X in feature_sets], y[train_idx], patients[train_idx])
        for probs, X in zip(oof, feature_sets):
            probs[val_idx] = predict(model, X[val_idx])
    for name, probs in zip(CNN_NAMES, oof):
        report(f"{name} + tầng 2: 8-fold theo bệnh nhân trên DS1", y, probs.argmax(axis=1))
    np.savez_compressed(os.path.join(DATA_DIR, "oof_beat_context.npz"), **dict(zip(CNN_NAMES, oof)))

    model = fit(feature_sets, y, patients)
    payload = serialize(model)
    with open(OUTPUT_PATH, "wb") as f:
        f.write(payload)
    # Bản xuất phải cho đúng kết quả của scikit-learn
    np.testing.assert_allclose(BeatContextModel().predict(feature_sets[0][::50]), predict(model, feature_sets[0][::50]), atol=1e-4)
    shutil.copy2(OUTPUT_PATH, WATCH_ASSET)
    write_golden(feature_sets[0])
    print(f"\n✓ Đã xuất {OUTPUT_PATH} ({len(payload) / 1024:.1f} KB) và đồng bộ sang {WATCH_ASSET}")


if __name__ == "__main__":
    main()
