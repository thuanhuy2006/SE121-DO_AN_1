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
   - Cửa sổ cắt 200 điểm quanh đỉnh R: [R - 90, R + 110]
   - Min-Max Normalization về đoạn [0, 1]
3. Ánh xạ nhãn 5 lớp chuẩn AAMI EC57:
   - Class 0: N (Normal, LBBB, RBBB, Atrial escape, Nodal escape)
   - Class 1: S (SVEB, APB, Aberrated APB, Nodal premature, Supraventricular premature)
   - Class 2: V (VEB, PVC, Ventricular escape)
   - Class 3: F (Fusion of ventricular and normal)
   - Class 4: Q (Paced, Fusion of paced, Unclassifiable)
"""

import os
import sys
import numpy as np
import pandas as pd
from scipy.signal import butter, filtfilt, iirnotch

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

def butter_bandpass_filter(data, lowcut=0.5, highcut=45.0, fs=360, order=2):
    nyq = 0.5 * fs
    low = lowcut / nyq
    high = highcut / nyq
    b, a = butter(order, [low, high], btype='band')
    return filtfilt(b, a, data)

def notch_filter(data, freq=50.0, q=8.0, fs=360):
    b, a = iirnotch(w0=freq, Q=q, fs=fs)
    return filtfilt(b, a, data)

def preprocess_ecg(signal: np.ndarray, fs: int = 360) -> np.ndarray:
    """Áp dụng chuỗi lọc số Notch 50Hz + Bandpass 0.5-45Hz tương thích với Watch."""
    filtered = notch_filter(signal, freq=50.0, q=8.0, fs=fs)
    filtered = butter_bandpass_filter(filtered, lowcut=0.5, highcut=45.0, fs=fs, order=2)
    return filtered

def extract_beats_from_record(record_name: str, cache_dir: str, target_len: int = 200, fs: int = 360):
    """
    Tải bản ghi (nếu chưa có) và trích xuất từng nhịp tim 200 điểm quanh đỉnh R.
    Cửa sổ cắt: 90 điểm trước đỉnh R và 110 điểm sau đỉnh R (tổng = 200 điểm).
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

    # Sử dụng kênh MLII (hoặc kênh đầu tiên)
    signal = record.p_signal[:, 0].astype(np.float32)

    # Tiền xử lý DSP
    filtered_signal = preprocess_ecg(signal, fs=fs)

    beats = []
    labels = []
    patient_ids = []

    # PHẢI khớp EcgSignalProcessor.PRE_R_SAMPLES / POST_R_SAMPLES trên Wear OS
    half_pre = 90
    half_post = 110
    total_len = len(filtered_signal)

    for r_peak, sym in zip(annotation.sample, annotation.symbol):
        if sym not in AAMI_MAPPING:
            continue
        
        # Bỏ qua nhịp quá sát biên đầu/cuối của file đo
        if r_peak - half_pre < 0 or r_peak + half_post > total_len:
            continue

        beat_window = filtered_signal[r_peak - half_pre : r_peak + half_post]
        if len(beat_window) != target_len:
            continue

        # Chuẩn hóa Min-Max [0, 1] y hệt như trên Watch
        min_v = np.min(beat_window)
        max_v = np.max(beat_window)
        if max_v - min_v > 1e-6:
            beat_norm = (beat_window - min_v) / (max_v - min_v)
        else:
            beat_norm = np.zeros_like(beat_window)

        beats.append(beat_norm)
        labels.append(AAMI_MAPPING[sym])
        patient_ids.append(record_name)

    return np.array(beats, dtype=np.float32), np.array(labels, dtype=np.int32), np.array(patient_ids)

def build_dataset(record_list, cache_dir: str, target_len: int = 200):
    all_beats = []
    all_labels = []
    all_patient_ids = []

    for rec_id in record_list:
        beats, labels, pids = extract_beats_from_record(rec_id, cache_dir, target_len=target_len)
        if len(beats) > 0:
            all_beats.append(beats)
            all_labels.append(labels)
            all_patient_ids.append(pids)
            print(f"  ✓ Bệnh nhân {rec_id}: Trích xuất được {len(beats)} nhịp (N: {np.sum(labels==0)}, S: {np.sum(labels==1)}, V: {np.sum(labels==2)}, F: {np.sum(labels==3)}, Q: {np.sum(labels==4)})")

    if not all_beats:
        return np.empty((0, target_len)), np.empty(0), np.empty(0)

    X = np.vstack(all_beats)
    y = np.concatenate(all_labels)
    pids = np.concatenate(all_patient_ids)
    return X, y, pids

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
    X_train, y_train, pids_train = build_dataset(DS1_TRAIN_RECORDS, cache_dir, target_len=200)

    print("\n>>> 2. Xử lý Tập Kiểm Thử (DS2)...")
    X_test, y_test, pids_test = build_dataset(DS2_TEST_RECORDS, cache_dir, target_len=200)

    print("\n>>> 3. Đang lưu file CSV...")
    # Tạo DataFrame cho DS1
    cols = [f"f_{i}" for i in range(200)]
    df_train = pd.DataFrame(X_train, columns=cols)
    df_train['label'] = y_train
    df_train['patient_id'] = pids_train

    ds1_path = os.path.join(out_dir, "mitbih_aami_ds1_train.csv")
    df_train.to_csv(ds1_path, index=False)
    print(f" Đã lưu DS1 Train tại: {ds1_path} ({len(df_train)} mẫu)")

    # Tạo DataFrame cho DS2
    df_test = pd.DataFrame(X_test, columns=cols)
    df_test['label'] = y_test
    df_test['patient_id'] = pids_test

    ds2_path = os.path.join(out_dir, "mitbih_aami_ds2_test.csv")
    df_test.to_csv(ds2_path, index=False)
    print(f" Đã lưu DS2 Test tại: {ds2_path} ({len(df_test)} mẫu)")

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
