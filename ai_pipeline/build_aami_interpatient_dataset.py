"""
build_aami_interpatient_dataset.py
-----------------------------------
Tạo bộ dữ liệu ECG MIT-BIH chuẩn phân chia theo bệnh nhân (Inter-patient paradigm)
tuân thủ tuyệt đối tiêu chuẩn AAMI EC57 và bài báo De Chazal et al. (IEEE TBME 2004).

Đảm bảo:
1. KHÔNG RÒ RỈ DỮ LIỆU: Bệnh nhân thuộc DS2 (Test) không bao giờ xuất hiện trong DS1 (Train).
2. Chuỗi tiền xử lý DSP y hệt như trên Galaxy Watch 7:
   - Tần số lấy mẫu: 360 Hz (chuẩn MIT-BIH gốc)
   - Notch Filter 50 Hz (khử nhiễu lưới điện)
   - Butterworth Bandpass 0.5 - 45 Hz (khử trôi baseline và EMG)
   - Căn lại đỉnh R trên tín hiệu đã lọc như bộ dò của đồng hồ (nhãn MIT-BIH nằm ở đầu phức bộ)
   - Cửa sổ cắt 200 điểm quanh đỉnh R: [R - 90, R + 110)
   - Min-Max Normalization về đoạn [0, 1], cực tính quyết định theo cả phiên 30 giây
3. Ánh xạ nhãn 5 lớp chuẩn AAMI EC57:
   - Class 0: N (Normal, LBBB, RBBB, Atrial escape, Nodal escape)
   - Class 1: S (SVEB, APB, Aberrated APB, Nodal premature, Supraventricular premature)
   - Class 2: V (VEB, PVC, Ventricular escape)
   - Class 3: F (Fusion of ventricular and normal)
   - Class 4: Q (Paced, Fusion of paced, Unclassifiable)

Mỗi dòng CSV: 200 cột f_0..f_199, rồi label, patient_id, session_id (đoạn 30 s thứ mấy của bản ghi) và
peak_sample (vị trí đỉnh R) để tầng 2 so sánh các nhịp trong cùng một phiên.
"""

import os
import sys
import numpy as np
import pandas as pd

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from beat_context_features import MIN_BEATS, normalize_session_polarity
from preprocess import align_r_peaks, filter_ecg_causal

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

try:
    import wfdb
except ImportError:
    raise ImportError("Vui lòng cài đặt thư viện wfdb: pip install wfdb")

# Phân chia danh sách bệnh nhân chuẩn De Chazal et al. (2004) / AAMI EC57
# Loại bỏ 102, 104, 107, 217 do sử dụng máy tạo nhịp tim (Pacemaker)
DS1_TRAIN_RECORDS = [
    '101', '106', '108', '109', '112', '114', '115', '116', '118', '119',
    '122', '124', '201', '203', '205', '207', '208', '209', '215', '220',
    '223', '230'
]

DS2_TEST_RECORDS = [
    '100', '103', '105', '111', '113', '117', '121', '123', '200', '202',
    '210', '212', '213', '214', '219', '221', '222', '228', '231', '232',
    '233', '234'
]

# Ánh xạ nhãn nhịp tim theo AAMI EC57
AAMI_MAPPING = {
    # Class 0: Non-ectopic (N)
    'N': 0, 'L': 0, 'R': 0, 'e': 0, 'j': 0,
    # Class 1: Supraventricular ectopic (S)
    'A': 1, 'a': 1, 'J': 1, 'S': 1,
    # Class 2: Ventricular ectopic (V)
    'V': 2, 'E': 2,
    # Class 3: Fusion (F)
    'F': 3,
    # Class 4: Unknown / Paced (Q)
    '/': 4, 'f': 4, 'Q': 4
}

CLASS_NAMES = {
    0: "N (Bình thường / Non-ectopic)",
    1: "S (Ngoại tâm thu nhĩ / SVEB)",
    2: "V (Ngoại tâm thu thất / VEB/PVC)",
    3: "F (Nhịp hợp nhất / Fusion)",
    4: "Q (Không xác định / Khác)"
}

SESSION_SAMPLES = 30 * 360  # một phiên đo trên đồng hồ dài 30 giây
MIN_BEAT_SPAN_MV = 0.03


def preprocess_ecg(signal: np.ndarray, fs: int = 360) -> np.ndarray:
    """Áp dụng chuỗi lọc số nhân quả Notch 50Hz + Butterworth 0.5-45Hz khớp 1:1 với Watch."""
    return filter_ecg_causal(signal, fs=fs)

def extract_beats_from_record(record_name: str, cache_dir: str, target_len: int = 200, fs: int = 360):
    """
    Tải bản ghi (nếu chưa có) và trích xuất từng nhịp tim 200 điểm quanh đỉnh R.
    Cửa sổ cắt: 90 điểm trước đỉnh R và 110 điểm sau đỉnh R (tổng = 200 điểm).
    Bản ghi được chia thành các phiên 30 giây vì đồng hồ căn đỉnh và chọn cực tính theo từng phiên.
    """
    os.makedirs(cache_dir, exist_ok=True)
    local_record_path = os.path.join(cache_dir, record_name)
    
    # Tải bản ghi từ PhysioNet nếu chưa lưu cục bộ
    if not (os.path.exists(local_record_path + ".dat") and os.path.exists(local_record_path + ".atr")):
        print(f"  [PhysioNet] Đang tải bản ghi {record_name} về cache...")
        wfdb.dl_files('mitdb', cache_dir, files=[f"{record_name}.dat", f"{record_name}.hea", f"{record_name}.atr"])

    # Đọc tín hiệu và chú thích bác sĩ
    record = wfdb.rdrecord(local_record_path)
    annotation = wfdb.rdann(local_record_path, 'atr')

    # Ưu tiên kênh MLII (đạo trình chi dưới-trên chuẩn MIT-BIH), fallback kênh 0
    sig_names = getattr(record, 'sig_name', None) or []
    ch_idx = sig_names.index('MLII') if 'MLII' in sig_names else 0
    signal = record.p_signal[:, ch_idx].astype(np.float32)

    # Tiền xử lý DSP
    filtered_signal = preprocess_ecg(signal, fs=fs)

    # PHẢI khớp EcgSignalProcessor.PRE_R_SAMPLES / POST_R_SAMPLES trên Wear OS
    half_pre = 90
    half_post = 110

    marks = np.array([m for m, sym in zip(annotation.sample, annotation.symbol) if sym in AAMI_MAPPING])
    classes = np.array([AAMI_MAPPING[sym] for sym in annotation.symbol if sym in AAMI_MAPPING])
    # Bỏ đoạn quá độ của bộ lọc ở đầu và nhịp không đủ cửa sổ ở cuối
    inside = (marks >= target_len) & (marks <= len(filtered_signal) - 2 * target_len)
    marks, classes = marks[inside], classes[inside]

    parts = []
    for session in np.unique(marks // SESSION_SAMPLES):
        in_session = marks // SESSION_SAMPLES == session
        peaks = align_r_peaks(filtered_signal, marks[in_session])
        windows = np.stack([filtered_signal[p - half_pre:p + half_post] for p in peaks])
        low = windows.min(axis=1, keepdims=True)
        span = windows.max(axis=1, keepdims=True) - low
        usable = span[:, 0] >= MIN_BEAT_SPAN_MV
        if usable.sum() < MIN_BEATS:
            continue
        # Min-Max [0, 1] và cực tính theo phiên, y hệt như trên Watch
        beats, _ = normalize_session_polarity((windows[usable] - low[usable]) / span[usable])
        parts.append(pd.DataFrame(beats.astype(np.float32), columns=[f"f_{i}" for i in range(target_len)]).assign(
            label=classes[in_session][usable], patient_id=record_name, session_id=int(session), peak_sample=peaks[usable]
        ))
    return pd.concat(parts, ignore_index=True)

def build_dataset(record_list, cache_dir: str, target_len: int = 200) -> pd.DataFrame:
    frames = []
    for rec_id in record_list:
        df = extract_beats_from_record(rec_id, cache_dir, target_len=target_len)
        counts = np.bincount(df['label'], minlength=5)
        print(f"  ✓ Bệnh nhân {rec_id}: {len(df)} nhịp (N: {counts[0]}, S: {counts[1]}, V: {counts[2]}, F: {counts[3]}, Q: {counts[4]})")
        frames.append(df)
    return pd.concat(frames, ignore_index=True)

def main():
    base_dir = os.path.dirname(os.path.abspath(__file__))
    cache_dir = os.path.join(base_dir, "data", "mitdb_cache")
    out_dir = os.path.join(base_dir, "data")
    os.makedirs(out_dir, exist_ok=True)

    print("================================================================================")
    print(" BẮT ĐẦU XÂY DỰNG BỘ DỮ LIỆU INTER-PATIENT CHUẨN AAMI EC57 (DE CHAZAL ET AL. 2004)")
    print("================================================================================")
    print(f"Tập Huấn Luyện (DS1): 22 bệnh nhân: {', '.join(DS1_TRAIN_RECORDS)}")
    print(f"Tập Kiểm Thử   (DS2): 22 bệnh nhân: {', '.join(DS2_TEST_RECORDS)}")
    print("Nguyên tắc: Không có bất kỳ bệnh nhân nào thuộc DS2 xuất hiện trong DS1!\n")

    print(">>> 1. Xử lý Tập Huấn Luyện (DS1)...")
    df_train = build_dataset(DS1_TRAIN_RECORDS, cache_dir)

    print("\n>>> 2. Xử lý Tập Kiểm Thử (DS2)...")
    df_test = build_dataset(DS2_TEST_RECORDS, cache_dir)

    print("\n>>> 3. Đang lưu file CSV...")
    for name, df in (("mitbih_aami_ds1_train.csv", df_train), ("mitbih_aami_ds2_test.csv", df_test)):
        path = os.path.join(out_dir, name)
        df.to_csv(path, index=False, float_format="%.5g")
        print(f" Đã lưu {path} ({len(df)} mẫu)")
    y_train, y_test = df_train['label'].values, df_test['label'].values

    print("\n=================== BÁO CÁO THỐNG KÊ PHÂN BỐ LỚP INTER-PATIENT ===================")
    print(f"{'Lớp (AAMI)':<35} | {'DS1 Train (Mẫu)':<18} | {'DS2 Test (Mẫu)':<18}")
    print("-" * 75)
    for c in range(5):
        c_train = int(np.sum(y_train == c))
        c_test = int(np.sum(y_test == c))
        print(f"{CLASS_NAMES[c]:<35} | {c_train:<18} | {c_test:<18}")
    print("-" * 75)
    print(f"{'TỔNG CỘNG':<35} | {len(y_train):<18} | {len(y_test):<18}")
    print("================================================================================\n")
    print(" Hoàn tất xây dựng bộ dữ liệu AAMI Inter-patient! 100% không bị rò rỉ dữ liệu.")

if __name__ == "__main__":
    main()
