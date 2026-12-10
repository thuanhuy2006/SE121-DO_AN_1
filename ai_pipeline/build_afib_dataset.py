"""
Xây dựng dataset phát hiện Rung nhĩ (AFib) mức nhịp điệu từ chuỗi R-R 30 giây.

Nguồn dữ liệu (PhysioNet, tải qua wfdb — chỉ cần file chú thích, KHÔNG cần tín hiệu .dat):
- MIT-BIH Atrial Fibrillation Database (afdb): 23 bản ghi ~10 giờ, chú thích QRS (.qrs) + nhịp điệu (.atr)
- MIT-BIH Arrhythmia Database (mitdb): 44 bản ghi 30 phút (bỏ 4 bản ghi máy tạo nhịp), giữ phân chia
  inter-patient DS1/DS2 giống build_aami_interpatient_dataset.py; bổ sung nhiều nhịp ngoại tâm thu
  (PVC/PAC) để mô hình KHÔNG nhầm ngoại tâm thu thành AFib.

Nguyên tắc:
1. Cửa sổ 30 s (= 1 phiên đo trên watch). Nhãn AFIB nếu 100% cửa sổ nằm trong nhịp (AFIB;
   NON_AFIB nếu không có AFIB/AFL; cửa sổ lẫn lộn hoặc cuồng nhĩ (AFL) bị loại.
2. Inter-patient: không bản ghi nào xuất hiện ở cả train và test.
3. Tập train được tăng cường mô phỏng lỗi dò đỉnh R trên watch (bỏ sót / dò thừa đỉnh).

Hai nguồn đỉnh R (tham số --peaks):
- watch (mặc định): tải cả tín hiệu .dat, chạy đúng bộ phát hiện Pan-Tompkins của đồng hồ
  (watch_rpeak.py) trên từng cửa sổ 30 s như một phiên đo mới. Chuỗi R-R vì vậy có cả lỗi
  sót/thừa nhịp giống trên Galaxy Watch, giảm lệch phân phối giữa lúc train và lúc chạy thật.
- annotation: dùng đỉnh R chuẩn do chuyên gia chú thích (.qrs / .atr), cách làm cũ.
Nhãn nhịp điệu (AFIB / không AFIB) luôn lấy từ chú thích .atr của chuyên gia.

Đầu ra: ai_pipeline/data/afib_rr_train.npz, afib_rr_test.npz (X: (N,12), y, record, rr_source)
"""
import argparse
import os
import sys

import numpy as np

from afib_features import NUM_FEATURES, extract_rr_features
from watch_rpeak import WATCH_FS, detect_session, resample_to_watch

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

try:
    import wfdb
except ImportError:
    raise ImportError("Vui lòng cài đặt thư viện wfdb: pip install wfdb")

WINDOW_SEC = 30.0
TRAIN_STEP_SEC = 10.0
TEST_STEP_SEC = 30.0

BEAT_SYMBOLS = set("NLRBAaJSVrFejnE/fQ")

# Phân chia inter-patient MIT-BIH (de Chazal 2004) — khớp build_aami_interpatient_dataset.py
MITDB_DS1 = ["101", "106", "108", "109", "112", "114", "115", "116", "118", "119", "122",
             "124", "201", "203", "205", "207", "208", "209", "215", "220", "223", "230"]
MITDB_DS2 = ["100", "103", "105", "111", "113", "117", "121", "123", "200", "202", "210",
             "212", "213", "214", "219", "221", "222", "228", "231", "232", "233", "234"]

# AFDB: 23 bản ghi có chú thích QRS. Tách cố định ~30% làm test (inter-patient)
AFDB_RECORDS = ["04015", "04043", "04048", "04126", "04746", "04908", "04936", "05091",
                "05121", "05261", "06426", "06453", "06995", "07162", "07859", "07879",
                "07910", "08215", "08219", "08378", "08405", "08434", "08455"]
AFDB_TEST = ["04043", "04936", "05261", "06995", "07879", "08219", "08455"]
AFDB_TRAIN = [r for r in AFDB_RECORDS if r not in AFDB_TEST]


def _download(db: str, record: str, cache_dir: str, exts):
    files = [f"{record}.{e}" for e in exts]
    missing = [f for f in files if not os.path.exists(os.path.join(cache_dir, f))]
    if missing:
        wfdb.dl_files(db, cache_dir, files=missing)


def _rhythm_timeline(ann):
    """Trả về danh sách (sample_bắt_đầu, nhãn_nhịp_điệu) từ aux_note dạng '(AFIB'."""
    changes = []
    for s, note in zip(ann.sample, ann.aux_note):
        note = (note or "").strip().rstrip("\x00")
        if note.startswith("("):
            changes.append((int(s), note[1:]))
    return changes


def _rhythm_labels_for_peaks(peaks, changes):
    labels = np.full(len(peaks), "", dtype=object)
    if not changes:
        return labels
    starts = np.array([c[0] for c in changes])
    names = [c[1] for c in changes]
    idx = np.searchsorted(starts, peaks, side="right") - 1
    for i, k in enumerate(idx):
        labels[i] = names[k] if k >= 0 else ""
    return labels


def load_record(db: str, record: str, cache_dir: str):
    """Trả về (peaks_sample, rhythm_label_per_peak, fs)."""
    if db == "afdb":
        _download(db, record, cache_dir, ["hea", "atr", "qrs"])
        path = os.path.join(cache_dir, record)
        rhythm = wfdb.rdann(path, "atr")
        qrs = wfdb.rdann(path, "qrs")
        fs = float(qrs.fs or rhythm.fs or 250.0)
        peaks = np.asarray(qrs.sample, dtype=np.int64)
        changes = _rhythm_timeline(rhythm)
    else:
        _download(db, record, cache_dir, ["hea", "atr"])
        path = os.path.join(cache_dir, record)
        ann = wfdb.rdann(path, "atr")
        fs = float(ann.fs or 360.0)
        mask = np.array([s in BEAT_SYMBOLS for s in ann.symbol])
        peaks = np.asarray(ann.sample, dtype=np.int64)[mask]
        changes = _rhythm_timeline(ann)
    labels = _rhythm_labels_for_peaks(peaks, changes)
    return peaks, labels, fs


def load_record_signal(db: str, record: str, cache_dir: str):
    """Trả về (tín hiệu kênh 0 ở 360 Hz (mV), mốc đổi nhịp điệu theo giây)."""
    exts = ["hea", "atr", "dat"]
    _download(db, record, cache_dir, exts)
    path = os.path.join(cache_dir, record)
    rec = wfdb.rdrecord(path, channels=[0])
    fs = float(rec.fs)
    signal = resample_to_watch(rec.p_signal[:, 0], fs)
    rhythm = wfdb.rdann(path, "atr")
    changes = [(s / fs, name) for s, name in _rhythm_timeline(rhythm)]
    return signal, changes


def _rhythms_in_range(changes, t0: float, t1: float):
    """Tập nhãn nhịp điệu xuất hiện trong [t0, t1). "" nghĩa là chưa có chú thích nhịp điệu."""
    active = ""
    for t, name in changes:
        if t <= t0:
            active = name
        else:
            break
    labels = {active}
    for t, name in changes:
        if t0 < t < t1:
            labels.add(name)
    return labels


def windows_from_signal(signal_360, changes, step_sec, augment=False, rng=None):
    """Mỗi cửa sổ 30 s được xử lý như MỘT phiên đo mới trên đồng hồ (bộ phát hiện khởi tạo lại)."""
    X, y = [], []
    win = int(WINDOW_SEC * WATCH_FS)
    step = int(step_sec * WATCH_FS)
    n_missing_rr = 0
    for start in range(0, len(signal_360) - win + 1, step):
        t0 = start / WATCH_FS
        lab = _rhythms_in_range(changes, t0, t0 + WINDOW_SEC)
        if lab == {"AFIB"}:
            target = 1
        elif "AFIB" in lab or "AFL" in lab or "" in lab:
            continue
        else:
            target = 0
        _, rr = detect_session(signal_360[start:start + win])
        variants = [rr]
        if augment:
            variants.append(augment_rr(rr, rng))
        for v in variants:
            f = extract_rr_features(v)
            if f is not None:
                X.append(f)
                y.append(target)
            else:
                n_missing_rr += 1
    return X, y, n_missing_rr


def augment_rr(rr_ms: np.ndarray, rng: np.random.Generator) -> np.ndarray:
    """Mô phỏng lỗi dò đỉnh Pan-Tompkins trên watch: bỏ sót đỉnh (gộp 2 RR) / dò thừa (tách 1 RR)."""
    rr = list(rr_ms)
    n_ops = rng.integers(0, 3)
    for _ in range(n_ops):
        if len(rr) < 4:
            break
        i = int(rng.integers(0, len(rr) - 1))
        if rng.random() < 0.6:
            rr[i] = rr[i] + rr[i + 1]
            del rr[i + 1]
        else:
            frac = rng.uniform(0.3, 0.7)
            a = rr[i] * frac
            rr[i:i + 1] = [a, rr[i] - a]
    # Rung nhiễu thời gian lấy mẫu (lượng tử hóa 360 Hz ≈ ±3 ms)
    return np.asarray(rr) + rng.normal(0.0, 2.0, len(rr))


def windows_from_record(peaks, labels, fs, step_sec, augment=False, rng=None):
    X, y = [], []
    if len(peaks) < 3:
        return X, y
    t = peaks / fs
    t_end = t[-1]
    start = t[0]
    while start + WINDOW_SEC <= t_end:
        lo = np.searchsorted(t, start, side="left")
        hi = np.searchsorted(t, start + WINDOW_SEC, side="left")
        idx = np.arange(lo, hi)
        start += step_sec
        if len(idx) < 3:
            continue
        lab = set(labels[idx])
        if lab == {"AFIB"}:
            target = 1
        elif "AFIB" in lab or "AFL" in lab or "" in lab:
            continue
        else:
            target = 0
        rr = np.diff(t[idx]) * 1000.0
        variants = [rr]
        if augment:
            variants.append(augment_rr(rr, rng))
        for v in variants:
            f = extract_rr_features(v)
            if f is not None:
                X.append(f)
                y.append(target)
    return X, y


def build(records, cache_dir, step_sec, augment, seed=42, peaks_source="watch"):
    rng = np.random.default_rng(seed)
    X_all, y_all, rec_all = [], [], []
    for db, rec in records:
        try:
            if peaks_source == "watch":
                signal, changes = load_record_signal(db, rec, cache_dir)
                X, y, n_skip = windows_from_signal(signal, changes, step_sec, augment, rng)
            else:
                peaks, labels, fs = load_record(db, rec, cache_dir)
                X, y = windows_from_record(peaks, labels, fs, step_sec, augment, rng)
                n_skip = 0
        except Exception as e:  # bản ghi thiếu chú thích / tín hiệu
            print(f"  ! Bỏ qua {db}/{rec}: {e}")
            continue
        n_af = int(np.sum(y)) if y else 0
        extra = f", {n_skip} cửa sổ thiếu RR hợp lệ" if n_skip else ""
        print(f"  {db}/{rec}: {len(y):5d} cửa sổ (AFib={n_af}{extra})")
        X_all.extend(X)
        y_all.extend(y)
        rec_all.extend([f"{db}/{rec}"] * len(y))
    X = np.asarray(X_all, dtype=np.float32).reshape(-1, NUM_FEATURES)
    return X, np.asarray(y_all, dtype=np.int64), np.asarray(rec_all)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Xây dataset R-R cho model AFib")
    parser.add_argument("--peaks", choices=["watch", "annotation"], default="watch",
                        help="watch: đỉnh R do Pan-Tompkins của đồng hồ phát hiện (mặc định); "
                             "annotation: đỉnh R chuẩn của chuyên gia")
    args = parser.parse_args()
    print(f"Nguồn đỉnh R: {args.peaks}")

    base = os.path.dirname(os.path.abspath(__file__))
    data_dir = os.path.join(base, "data")
    cache_dir = os.path.join(data_dir, "cache_afib")
    os.makedirs(cache_dir, exist_ok=True)

    train_records = [("afdb", r) for r in AFDB_TRAIN] + [("mitdb", r) for r in MITDB_DS1]
    test_records = [("afdb", r) for r in AFDB_TEST] + [("mitdb", r) for r in MITDB_DS2]

    print(">>> 1. Tập huấn luyện")
    X_tr, y_tr, r_tr = build(train_records, cache_dir, TRAIN_STEP_SEC, augment=True, peaks_source=args.peaks)
    print(">>> 2. Tập kiểm thử (inter-patient)")
    X_te, y_te, r_te = build(test_records, cache_dir, TEST_STEP_SEC, augment=False, peaks_source=args.peaks)

    assert not (set(r_tr) & set(r_te)), "Rò rỉ dữ liệu giữa train và test!"

    np.savez_compressed(os.path.join(data_dir, "afib_rr_train.npz"), X=X_tr, y=y_tr, record=r_tr, rr_source=args.peaks)
    np.savez_compressed(os.path.join(data_dir, "afib_rr_test.npz"), X=X_te, y=y_te, record=r_te, rr_source=args.peaks)
    print(f"\nTrain: {len(y_tr)} mẫu (AFib {y_tr.sum()} / Non {len(y_tr) - y_tr.sum()})")
    print(f"Test : {len(y_te)} mẫu (AFib {y_te.sum()} / Non {len(y_te) - y_te.sum()})")
