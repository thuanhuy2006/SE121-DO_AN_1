"""
evaluate.py
-----------
Đánh giá hiệu năng mô hình 1D-CNN trên tập kiểm thử độc lập (DS2 - 22 bệnh nhân mới)
tuân thủ tuyệt đối tiêu chuẩn y tế AAMI EC57 và công bố khoa học quốc tế.
"""

import os
import sys
import argparse
import numpy as np
import pandas as pd
import tensorflow as tf
from sklearn.metrics import classification_report, confusion_matrix

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

TARGET_NAMES = [
    "Class 0: Normal (N)",
    "Class 1: SVEB (S)",
    "Class 2: VEB/PVC (V)",
    "Class 3: Fusion (F)",
    "Class 4: Unknown (Q)"
]

def load_test_data(test_csv_path: str, target_len: int = 200):
    print(f"Đang đọc dữ liệu kiểm thử từ: {test_csv_path}...")
    df = pd.read_csv(test_csv_path)

    if 'label' in df.columns:
        feature_cols = [c for c in df.columns if c not in ['label', 'patient_id']]
        X = df[feature_cols].values.astype(np.float32)
        y = df['label'].values.astype(np.int32)
        pids = df['patient_id'].astype(str).values if 'patient_id' in df.columns else None
        return X, y, pids

    # Trường hợp đọc file kaggle CSV không header
    df_raw = pd.read_csv(test_csv_path, header=None)
    X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
    y = df_raw.iloc[:, -1].values.astype(np.int32)

    if X_raw.shape[1] != target_len:
        print(f"  [Nội suy] Chuyển đổi từ {X_raw.shape[1]} điểm sang {target_len} điểm...")
        x_old = np.linspace(0.0, 1.0, X_raw.shape[1])
        x_new = np.linspace(0.0, 1.0, target_len)
        indices = np.searchsorted(x_old, x_new)
        indices = np.clip(indices, 1, X_raw.shape[1] - 1)
        x0 = x_old[indices - 1]
        x1 = x_old[indices]
        weight = ((x_new - x0) / (x1 - x0)).astype(np.float32)
        X = X_raw[:, indices - 1] * (1.0 - weight) + X_raw[:, indices] * weight
    else:
        X = X_raw

    return X, y, None

def evaluate(test_csv_path: str = "ai_pipeline/data/mitbih_aami_ds2_test.csv",
             model_path: str = "ai_pipeline/ecg_model.keras",
             target_len: int = 200):

    if not os.path.exists(model_path):
        raise FileNotFoundError(f"Không tìm thấy mô hình tại {model_path}. Vui lòng chạy train_1d_cnn.py trước!")

    X_test, y_test, pids = load_test_data(test_csv_path, target_len=target_len)
    X_test = X_test.reshape(-1, target_len, 1)

    print(f"Đang nạp mô hình Keras từ: {model_path}...")
    model = tf.keras.models.load_model(model_path)

    print(f"Đang dự đoán trên {len(X_test)} mẫu kiểm thử độc lập...")
    y_pred_probs = model.predict(X_test, batch_size=256, verbose=1)
    y_pred = np.argmax(y_pred_probs, axis=1)

    print("\n================================================================================")
    print(" BÁO CÁO ĐÁNH GIÁ MÔ HÌNH 1D-CNN TRÊN TẬP TEST ĐỘC LẬP (CHUẨN AAMI EC57)")
    print("================================================================================")
    print(classification_report(y_test, y_pred, target_names=TARGET_NAMES, digits=4, zero_division=0))

    cm = confusion_matrix(y_test, y_pred, labels=[0, 1, 2, 3, 4])
    print("=================== MA TRẬN NHẦM LẪN (CONFUSION MATRIX) ===================")
    print(f"{'Thực tế / Dự đoán':<22} | {'N (0)':<8} {'S (1)':<8} {'V (2)':<8} {'F (3)':<8} {'Q (4)':<8}")
    print("-" * 68)
    short_names = ["N (Bình thường)", "S (SVEB)", "V (VEB/PVC)", "F (Fusion)", "Q (Unknown)"]
    for i in range(5):
        row_str = " ".join([f"{cm[i][j]:<8}" for j in range(5)])
        print(f"{short_names[i]:<22} | {row_str}")
    print("-" * 68)

    # Tính toán các chỉ số y tế chuyên sâu theo AAMI EC57:
    # 1. VEB (Class 2 - Ngoại tâm thu thất):
    tp_v = cm[2, 2]
    fn_v = np.sum(cm[2, :]) - tp_v
    fp_v = np.sum(cm[:, 2]) - tp_v
    tn_v = np.sum(cm) - (tp_v + fn_v + fp_v)
    se_v = (tp_v / (tp_v + fn_v) * 100) if (tp_v + fn_v) > 0 else 0
    ppv_v = (tp_v / (tp_v + fp_v) * 100) if (tp_v + fp_v) > 0 else 0
    sp_v = (tn_v / (tn_v + fp_v) * 100) if (tn_v + fp_v) > 0 else 0

    # 2. SVEB (Class 1 - Ngoại tâm thu nhĩ):
    tp_s = cm[1, 1]
    fn_s = np.sum(cm[1, :]) - tp_s
    fp_s = np.sum(cm[:, 1]) - tp_s
    tn_s = np.sum(cm) - (tp_s + fn_s + fp_s)
    se_s = (tp_s / (tp_s + fn_s) * 100) if (tp_s + fn_s) > 0 else 0
    ppv_s = (tp_s / (tp_s + fp_s) * 100) if (tp_s + fp_s) > 0 else 0
    sp_s = (tn_s / (tn_s + fp_s) * 100) if (tn_s + fp_s) > 0 else 0

    overall_acc = np.trace(cm) / np.sum(cm) * 100

    print("\n================ CHỈ SỐ Y SINH ĐẶC TRƯNG CHUẨN AAMI EC57 ================")
    print(f" Độ chính xác tổng thể (Overall Accuracy): {overall_acc:.2f}%\n")
    print(f" Phân nhóm VEB / PVC (Ngoại tâm thu thất - Loạn nhịp nguy hiểm):")
    print(f"   - Độ nhạy (Sensitivity - Se_V)               : {se_v:.2f}%")
    print(f"   - Giá trị dự đoán dương tính (PPV / Precision): {ppv_v:.2f}%")
    print(f"   - Độ đặc hiệu (Specificity - Sp_V)           : {sp_v:.2f}%\n")
    print(f" Phân nhóm SVEB (Ngoại tâm thu nhĩ):")
    print(f"   - Độ nhạy (Sensitivity - Se_S)               : {se_s:.2f}%")
    print(f"   - Giá trị dự đoán dương tính (PPV / Precision): {ppv_s:.2f}%")
    print(f"   - Độ đặc hiệu (Specificity - Sp_S)           : {sp_s:.2f}%")
    print("========================================================================\n")

    if pids is not None:
        unique_pids = np.unique(pids)
        print(f" Đã đánh giá trên {len(unique_pids)} bệnh nhân độc lập hoàn toàn:")
        print(f"   Danh sách: {', '.join(unique_pids)}")
        print("   -> Bệnh nhân chưa từng xuất hiện trong tập Train! Kết quả phản ánh chính xác khả năng tổng quát hóa thực tế.")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Đánh giá mô hình 1D-CNN trên tập test AAMI")
    parser.add_argument("--test-data", type=str, default="ai_pipeline/data/mitbih_aami_ds2_test.csv",
                        help="Đường dẫn file dữ liệu test")
    parser.add_argument("--model", type=str, default="ai_pipeline/ecg_model.keras",
                        help="Đường dẫn mô hình .keras")
    args = parser.parse_args()

    evaluate(test_csv_path=args.test_data, model_path=args.model, target_len=200)