"""
device_rules.py
---------------
Tái hiện ngưỡng từ chối mà Galaxy Watch áp lên đầu ra 5 lớp của 1D-CNN
khi chỉ có kết quả từng nhịp (BeatDecisionRules.fromSingleBeat trong wear_os): lúc đang đo, hoặc khi phiên không đủ
nhịp cho tầng 2. Phiên đủ nhịp thì nhãn lấy từ beat_context.bin (xem train_beat_context.py).

Quy tắc (giữ đồng bộ với Kotlin):
  - Lớp Q (4) chỉ được giữ khi xác suất >= 0.80 và P(N) < 0.15, ngược lại ép về N.
  - Lớp bất thường khác (S, V, F) chỉ được giữ khi xác suất >= 0.60 và P(N) < 0.30.
"""

import numpy as np

Q_MIN_PROB = 0.80
Q_MAX_NORMAL_PROB = 0.15
ABNORMAL_MIN_PROB = 0.60
ABNORMAL_MAX_NORMAL_PROB = 0.30


def apply_device_rules(probs: np.ndarray) -> np.ndarray:
    """Nhận ma trận xác suất (n, 5), trả nhãn sau khi áp ngưỡng giống trên đồng hồ."""
    probs = np.asarray(probs, dtype=np.float32)
    if probs.ndim != 2 or probs.shape[1] < 5:
        raise ValueError(f"Cần ma trận xác suất (n, 5), nhận {probs.shape}")

    raw_idx = np.argmax(probs, axis=1)
    raw_prob = probs[np.arange(len(probs)), raw_idx]
    normal_prob = probs[:, 0]

    reject_q = (raw_idx == 4) & ((raw_prob < Q_MIN_PROB) | (normal_prob >= Q_MAX_NORMAL_PROB))
    reject_other = (raw_idx != 0) & ((raw_prob < ABNORMAL_MIN_PROB) | (normal_prob >= ABNORMAL_MAX_NORMAL_PROB))

    effective = raw_idx.copy()
    effective[reject_q | reject_other] = 0
    return effective
