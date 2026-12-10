"""
Huấn luyện mô hình phát hiện Rung nhĩ (AFib) mức nhịp điệu từ 12 đặc trưng R-R (afib_features.py).

Kiến trúc: MLP siêu nhỏ  12 → [Normalization z-score nhúng sẵn] → 32 → 16 → 2 (softmax)
- Dùng StratifiedGroupKFold(n_splits=5) theo `record` (0% rò rỉ bệnh nhân) để tính xác suất OOF
  trên toàn tập train, chọn ngưỡng quyết định trong [0.35, 0.95] đạt Specificity ≥ 95%.
- Huấn luyện mô hình cuối trên toàn bộ tập train với số epoch tối ưu trung bình của OOF,
  sau đó đánh giá 1 lần duy nhất trên tập test độc lập.

Đầu ra:
- ai_pipeline/afib_rr.tflite  (+ đồng bộ wear_os/src/main/assets, mobile_app/src/main/assets/models)
- ai_pipeline/afib_rr_meta.json (tên đặc trưng, ngưỡng, metric, nguồn đỉnh R)
- Ghi ngưỡng mới vào DEFAULT_THRESHOLD trong wear_os/.../ml/AfibRhythmClassifier.kt
"""
import json
import os
import re
import shutil
import sys

import numpy as np
from sklearn.model_selection import StratifiedGroupKFold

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
AFIB_CLASSIFIER_KT = os.path.join(ROOT, "wear_os", "src", "main", "java", "com", "example", "doan1", "ml",
                                  "AfibRhythmClassifier.kt")


def sync_threshold_to_kotlin(thr: float):
    """Đồng hồ dùng hằng số DEFAULT_THRESHOLD; ghi đè để khớp ngưỡng vừa chọn."""
    if not os.path.exists(AFIB_CLASSIFIER_KT):
        print(f"  ! Không thấy {AFIB_CLASSIFIER_KT}, hãy tự sửa DEFAULT_THRESHOLD = {thr:.3f}f")
        return
    with open(AFIB_CLASSIFIER_KT, "rb") as f:
        raw = f.read()
    text = raw.decode("utf-8")
    new_text, n = re.subn(r"const val DEFAULT_THRESHOLD = [0-9.]+f", f"const val DEFAULT_THRESHOLD = {thr:.3f}f", text)
    if n != 1:
        print(f"  ! Không tìm thấy DEFAULT_THRESHOLD trong AfibRhythmClassifier.kt, hãy tự sửa thành {thr:.3f}f")
        return
    with open(AFIB_CLASSIFIER_KT, "wb") as f:
        f.write(new_text.encode("utf-8"))
    print(f"  -> AfibRhythmClassifier.DEFAULT_THRESHOLD = {thr:.3f}f")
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
    """Ngưỡng nhỏ nhất trong [0.35, 0.95] đạt Specificity ≥ mục tiêu."""
    best = 0.75
    for thr in np.linspace(0.35, 0.95, 121):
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


def _class_weights(y_arr):
    n0, n1 = int(np.sum(y_arr == 0)), int(np.sum(y_arr == 1))
    return {0: len(y_arr) / max(2 * n0, 1), 1: len(y_arr) / max(2 * n1, 1)}


def main():
    tf.keras.utils.set_random_seed(SEED)
    tr = np.load(os.path.join(DATA, "afib_rr_train.npz"), allow_pickle=True)
    te = np.load(os.path.join(DATA, "afib_rr_test.npz"), allow_pickle=True)
    X, y, rec = tr["X"], tr["y"], tr["record"]
    rr_source = str(tr["rr_source"]) if "rr_source" in tr.files else "annotation"
    print(f"Nguồn đỉnh R của dataset: {rr_source}")
    X_te, y_te = te["X"], te["y"]

    sgkf = StratifiedGroupKFold(n_splits=5, shuffle=True, random_state=SEED)
    oof_probs = np.zeros(len(y), dtype=np.float32)
    best_epochs = []

    print(f"Train tổng {len(y)} (AF {y.sum()}) | Test {len(y_te)} (AF {y_te.sum()})")
    for fold, (tr_idx, va_idx) in enumerate(sgkf.split(X, y, groups=rec), start=1):
        X_tr, y_tr = X[tr_idx], y[tr_idx]
        X_va, y_va = X[va_idx], y[va_idx]
        assert not (set(rec[tr_idx]) & set(rec[va_idx])), f"Rò rỉ bệnh nhân ở fold {fold}"

        m = build_model(X_tr)
        es = tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)
        hist = m.fit(
            X_tr, y_tr,
            validation_data=(X_va, y_va),
            epochs=60,
            batch_size=256,
            class_weight=_class_weights(y_tr),
            callbacks=[es],
            verbose=0,
        )
        best_ep = int(np.argmin(hist.history["val_loss"])) + 1
        best_epochs.append(best_ep)
        oof_probs[va_idx] = m.predict(X_va, verbose=0)[:, 1]
        print(f"  Fold {fold}/5: val={len(y_va)} (AF={y_va.sum()}), best_epoch={best_ep}")

    thr = pick_threshold(y, oof_probs)
    m_oof = metrics(y, oof_probs, thr)
    avg_epochs = max(8, int(round(float(np.mean(best_epochs)))))
    print(f"\nOOF 5-Fold (Sp ≥ {TARGET_SPECIFICITY:.0%}) -> chọn ngưỡng {thr:.3f}, avg_epochs={avg_epochs}")

    # Huấn luyện mô hình cuối trên toàn bộ tập train
    tf.keras.utils.set_random_seed(SEED)
    final_model = build_model(X)
    final_model.summary()
    final_model.fit(
        X, y,
        epochs=avg_epochs,
        batch_size=256,
        class_weight=_class_weights(y),
        verbose=2,
    )

    p_te = final_model.predict(X_te, verbose=0)[:, 1]
    m_te = metrics(y_te, p_te, thr)
    m_te_05 = metrics(y_te, p_te, 0.5)
    for name, m in [("OOF_Val", m_oof), ("Test", m_te), ("Test@0.5", m_te_05)]:
        print(f"{name:9s} Se={m['sensitivity']:.4f} Sp={m['specificity']:.4f} "
              f"PPV={m['ppv']:.4f} F1={m['f1']:.4f} Acc={m['accuracy']:.4f} "
              f"(TP={m['tp']} FP={m['fp']} FN={m['fn']} TN={m['tn']})")

    converter = tf.lite.TFLiteConverter.from_keras_model(final_model)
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
        validation=m_oof, test=m_te, tflite_bytes=len(tflite), rr_source=rr_source,
    )
    with open(os.path.join(BASE, "afib_rr_meta.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=2)
    shutil.copy(os.path.join(BASE, "afib_rr_meta.json"), os.path.join(DATA, "afib_rr_meta.json"))
    print("Đã lưu afib_rr_meta.json")
    sync_threshold_to_kotlin(round(thr, 3))


if __name__ == "__main__":
    main()
