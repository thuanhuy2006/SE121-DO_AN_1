"""
Huấn luyện mô hình phát hiện Rung nhĩ (AFib) mức nhịp điệu từ 12 đặc trưng R-R (afib_features.py).

Kiến trúc: MLP siêu nhỏ  12 → [Normalization z-score nhúng sẵn] → 32 → 16 → 2 (softmax)
- ~1K tham số, TFLite float32 vài KB, latency << 1 ms trên Exynos W1000.
- Lớp Normalization nhúng trong model ⇒ watch chỉ cần đưa đặc trưng thô vào.

Ngưỡng quyết định được chọn trên tập validation (tách theo bản ghi từ tập train) để đạt
Specificity ≥ 95% (ưu tiên ít báo động giả trên thiết bị đeo), sau đó đánh giá 1 lần trên tập test.

Đầu ra:
- ai_pipeline/afib_rr.tflite  (+ đồng bộ wear_os/src/main/assets, mobile_app/src/main/assets/models)
- ai_pipeline/afib_rr_meta.json (tên đặc trưng, ngưỡng, metric)
"""
import json
import os
import shutil
import sys

import numpy as np

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "2")
import tensorflow as tf  # noqa: E402

from afib_features import FEATURE_NAMES, MIN_RR_COUNT, NUM_FEATURES, RR_MAX_MS, RR_MIN_MS  # noqa: E402

BASE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(BASE)
DATA = os.path.join(BASE, "data")
OUTPUT_PATHS = [
    os.path.join(BASE, "afib_rr.tflite"),
    os.path.join(ROOT, "wear_os", "src", "main", "assets", "afib_rr.tflite"),
    os.path.join(ROOT, "mobile_app", "src", "main", "assets", "models", "afib_rr.tflite"),
]
TARGET_SPECIFICITY = 0.95
SEED = 42


def metrics(y_true, prob, thr):
    pred = (prob >= thr).astype(int)
    tp = int(np.sum((pred == 1) & (y_true == 1)))
    tn = int(np.sum((pred == 0) & (y_true == 0)))
    fp = int(np.sum((pred == 1) & (y_true == 0)))
    fn = int(np.sum((pred == 0) & (y_true == 1)))
    se = tp / max(tp + fn, 1)
    sp = tn / max(tn + fp, 1)
    ppv = tp / max(tp + fp, 1)
    f1 = 2 * ppv * se / max(ppv + se, 1e-9)
    acc = (tp + tn) / max(len(y_true), 1)
    return dict(sensitivity=se, specificity=sp, ppv=ppv, f1=f1, accuracy=acc,
                tp=tp, tn=tn, fp=fp, fn=fn)


def pick_threshold(y, prob):
    """Ngưỡng nhỏ nhất đạt Specificity ≥ mục tiêu (tối đa Sensitivity tương ứng)."""
    best = 0.5
    for thr in np.linspace(0.05, 0.95, 181):
        if metrics(y, prob, thr)["specificity"] >= TARGET_SPECIFICITY:
            best = float(thr)
            break
    return best


def build_model(X_train):
    norm = tf.keras.layers.Normalization(axis=-1, name="zscore")
    norm.adapt(X_train)
    inp = tf.keras.Input(shape=(NUM_FEATURES,), name="rr_features")
    x = norm(inp)
    x = tf.keras.layers.Dense(32, activation="relu")(x)
    x = tf.keras.layers.Dropout(0.2)(x)
    x = tf.keras.layers.Dense(16, activation="relu")(x)
    out = tf.keras.layers.Dense(2, activation="softmax", name="afib_prob")(x)
    model = tf.keras.Model(inp, out, name="afib_rr_mlp")
    model.compile(optimizer=tf.keras.optimizers.Adam(1e-3),
                  loss="sparse_categorical_crossentropy", metrics=["accuracy"])
    return model


def main():
    tf.keras.utils.set_random_seed(SEED)
    tr = np.load(os.path.join(DATA, "afib_rr_train.npz"), allow_pickle=True)
    te = np.load(os.path.join(DATA, "afib_rr_test.npz"), allow_pickle=True)
    X, y, rec = tr["X"], tr["y"], tr["record"]
    X_te, y_te = te["X"], te["y"]

    # Validation theo bản ghi (không rò rỉ bệnh nhân) — giữ ~20% bản ghi train
    rng = np.random.default_rng(SEED)
    uniq = np.unique(rec)
    af_recs = [r for r in uniq if y[rec == r].sum() > 0]
    non_recs = [r for r in uniq if r not in af_recs]
    val_recs = set(rng.choice(af_recs, max(1, len(af_recs) // 5), replace=False)) | \
        set(rng.choice(non_recs, max(1, len(non_recs) // 5), replace=False))
    vmask = np.isin(rec, list(val_recs))
    X_tr, y_tr, X_va, y_va = X[~vmask], y[~vmask], X[vmask], y[vmask]
    print(f"Train {len(y_tr)} (AF {y_tr.sum()}) | Val {len(y_va)} (AF {y_va.sum()}) | Test {len(y_te)} (AF {y_te.sum()})")

    n0, n1 = np.sum(y_tr == 0), np.sum(y_tr == 1)
    class_weight = {0: len(y_tr) / (2 * n0), 1: len(y_tr) / (2 * n1)}

    model = build_model(X_tr)
    model.summary()
    model.fit(
        X_tr, y_tr, validation_data=(X_va, y_va), epochs=60, batch_size=256,
        class_weight=class_weight, verbose=2,
        callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)],
    )

    p_va = model.predict(X_va, verbose=0)[:, 1]
    thr = pick_threshold(y_va, p_va)
    p_te = model.predict(X_te, verbose=0)[:, 1]
    m_va = metrics(y_va, p_va, thr)
    m_te = metrics(y_te, p_te, thr)
    m_te_05 = metrics(y_te, p_te, 0.5)
    print(f"\nNgưỡng chọn (Sp_val ≥ {TARGET_SPECIFICITY:.0%}): {thr:.3f}")
    for name, m in [("Val", m_va), ("Test", m_te), ("Test@0.5", m_te_05)]:
        print(f"{name:9s} Se={m['sensitivity']:.4f} Sp={m['specificity']:.4f} "
              f"PPV={m['ppv']:.4f} F1={m['f1']:.4f} Acc={m['accuracy']:.4f} "
              f"(TP={m['tp']} FP={m['fp']} FN={m['fn']} TN={m['tn']})")

    # Xuất TFLite float32 (model quá nhỏ — lượng tử hóa INT8 không có lợi, chỉ làm lệch xác suất)
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    tflite = converter.convert()
    interp = tf.lite.Interpreter(model_content=tflite)
    interp.allocate_tensors()
    i_det, o_det = interp.get_input_details()[0], interp.get_output_details()[0]
    sample = X_te[:256]
    lite_out = []
    for row in sample:
        interp.set_tensor(i_det["index"], row.reshape(1, -1).astype(np.float32))
        interp.invoke()
        lite_out.append(interp.get_tensor(o_det["index"])[0, 1])
    max_diff = float(np.max(np.abs(np.array(lite_out) - p_te[:256])))
    print(f"TFLite parity Keras: max |Δp| = {max_diff:.2e} | kích thước {len(tflite)} bytes")

    for p in OUTPUT_PATHS:
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(tflite)
        print(f"  -> {os.path.relpath(p, ROOT)}")

    meta = dict(
        model="afib_rr.tflite", input_shape=[1, NUM_FEATURES], output="softmax [non_afib, afib]",
        feature_names=FEATURE_NAMES, rr_min_ms=RR_MIN_MS, rr_max_ms=RR_MAX_MS, min_rr_count=MIN_RR_COUNT,
        threshold=round(thr, 3), target_specificity=TARGET_SPECIFICITY,
        validation=m_va, test=m_te, tflite_bytes=len(tflite),
    )
    with open(os.path.join(BASE, "afib_rr_meta.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=2)
    shutil.copy(os.path.join(BASE, "afib_rr_meta.json"), os.path.join(DATA, "afib_rr_meta.json"))
    print("Đã lưu afib_rr_meta.json")


if __name__ == "__main__":
    main()
