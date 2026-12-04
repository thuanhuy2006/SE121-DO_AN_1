"""
evaluate.py
-----------
Đánh giá hiệu năng mô hình 1D-CNN (.keras hoặc .tflite hậu lượng tử hóa)
trên tập kiểm thử độc lập (DS2 - 22 bệnh nhân mới) chuẩn AAMI EC57.

Mặc định báo cáo theo argmax thô của riêng 1D-CNN. Thêm --context để báo cáo kết quả sau cả hai tầng
(1D-CNN rồi beat_context.bin xét lại trong bối cảnh phiên 30 giây): đây là kết quả đồng hồ dùng để kết luận phiên đo.
Thêm --device-rules để báo cáo ngưỡng dự phòng mà đồng hồ áp khi phiên không đủ nhịp cho tầng 2 (xem device_rules.py).

Lưu ý giới hạn: MIT-BIH ghi đạo trình MLII, còn Galaxy Watch đo Lead I, nên số liệu
ở đây là cận trên tham khảo, chưa phải hiệu năng thực tế trên đồng hồ.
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

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
if THIS_DIR not in sys.path:
    sys.path.insert(0, THIS_DIR)

from preprocess import resample_to_length
from device_rules import apply_device_rules
from train_beat_context import BeatContextModel, features_by_session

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
        feature_cols = [f"f_{i}" for i in range(target_len)]
        X = df[feature_cols].values.astype(np.float32)
        y = df['label'].values.astype(np.int32)
        pids = df['patient_id'].astype(str).values if 'patient_id' in df.columns else None
        return X, y, pids

    df_raw = pd.read_csv(test_csv_path, header=None)
    X_raw = df_raw.iloc[:, :-1].values.astype(np.float32)
    y = df_raw.iloc[:, -1].values.astype(np.int32)
    X = resample_to_length(X_raw, target_len=target_len) if X_raw.shape[1] != target_len else X_raw
    return X, y, None


def _predict_tflite(tflite_path: str, X_test: np.ndarray) -> np.ndarray:
    interp = tf.lite.Interpreter(model_path=tflite_path)
    interp.allocate_tensors()
    in_det = interp.get_input_details()[0]
    out_det = interp.get_output_details()[0]
    in_idx, out_idx = in_det["index"], out_det["index"]

    probs = np.empty((len(X_test), out_det["shape"][-1]), dtype=np.float32)
    for i, sample in enumerate(X_test):
        interp.set_tensor(in_idx, sample[np.newaxis, ...].astype(np.float32))
        interp.invoke()
        probs[i] = interp.get_tensor(out_idx)[0]
    return probs


def print_report(y_test: np.ndarray, y_pred: np.ndarray, title: str):
    print("\n================================================================================")
    print(f" BÁO CÁO ĐÁNH GIÁ {title} TRÊN TẬP TEST ĐỘC LẬP (AAMI EC57)")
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

    tp_v = cm[2, 2]
    fn_v = np.sum(cm[2, :]) - tp_v
    fp_v = np.sum(cm[:, 2]) - tp_v
    tn_v = np.sum(cm) - (tp_v + fn_v + fp_v)
    se_v = (tp_v / (tp_v + fn_v) * 100) if (tp_v + fn_v) > 0 else 0
    ppv_v = (tp_v / (tp_v + fp_v) * 100) if (tp_v + fp_v) > 0 else 0
    sp_v = (tn_v / (tn_v + fp_v) * 100) if (tn_v + fp_v) > 0 else 0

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



def evaluate(test_csv_path: str = "ai_pipeline/data/mitbih_aami_ds2_test.csv",
             model_path: str = "ai_pipeline/ecg_model.keras",
             tflite_path: str = None,
             target_len: int = 200,
             device_rules: bool = False,
             context: bool = False):

    X_test, y_test, pids = load_test_data(test_csv_path, target_len=target_len)
    X_test = X_test.reshape(-1, target_len, 1)

    if tflite_path:
        if not os.path.exists(tflite_path):
            raise FileNotFoundError(f"Không tìm thấy mô hình TFLite tại {tflite_path}")
        size_kb = os.path.getsize(tflite_path) / 1024.0
        print(f"Đang nạp mô hình TFLite từ: {tflite_path} ({size_kb:.2f} KB)...")
        y_pred_probs = _predict_tflite(tflite_path, X_test)
        title = f"TFLITE ({os.path.basename(tflite_path)}, {size_kb:.2f} KB)"
    else:
        if not os.path.exists(model_path):
            raise FileNotFoundError(f"Không tìm thấy mô hình tại {model_path}. Vui lòng chạy train_1d_cnn.py trước!")
        print(f"Đang nạp mô hình Keras từ: {model_path}...")
        model = tf.keras.models.load_model(model_path)
        y_pred_probs = model.predict(X_test, batch_size=256, verbose=1)
        title = f"KERAS ({os.path.basename(model_path)})"

    y_pred = np.argmax(y_pred_probs, axis=1)
    print_report(y_test, y_pred, f"{title} - ARGMAX THÔ")

    if device_rules:
        y_pred_device = apply_device_rules(y_pred_probs)
        changed = int(np.sum(y_pred_device != y_pred))
        print(f"Áp ngưỡng từ chối của đồng hồ: {changed}/{len(y_pred)} nhịp bị ép về N.")
        print_report(y_test, y_pred_device, f"{title} - THEO NGƯỠNG TRÊN ĐỒNG HỒ")

    if context:
        y_pred_context = BeatContextModel().predict(features_by_session(pd.read_csv(test_csv_path), y_pred_probs)).argmax(axis=1)
        print_report(y_test, y_pred_context, f"{title} + BEAT_CONTEXT.BIN (KẾT QUẢ TRÊN ĐỒNG HỒ)")

    if pids is not None:
        unique_pids = np.unique(pids)
        print(f" Đã đánh giá trên {len(unique_pids)} bệnh nhân độc lập hoàn toàn: {', '.join(unique_pids)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Đánh giá mô hình 1D-CNN (.keras hoặc .tflite) trên tập test AAMI")
    parser.add_argument("--test-data", type=str, default="ai_pipeline/data/mitbih_aami_ds2_test.csv")
    parser.add_argument("--model", type=str, default="ai_pipeline/ecg_model.keras")
    parser.add_argument("--tflite", type=str, default=None, help="Đường dẫn file .tflite để đánh giá hậu lượng tử hóa")
    parser.add_argument("--device-rules", action="store_true",
                        help="Báo cáo thêm số liệu sau khi áp ngưỡng từ chối giống BeatDecisionRules.kt trên đồng hồ")
    parser.add_argument("--context", action="store_true",
                        help="Báo cáo thêm số liệu sau tầng 2 beat_context.bin (cần CSV có session_id và peak_sample)")
    args = parser.parse_args()

    evaluate(test_csv_path=args.test_data, model_path=args.model, tflite_path=args.tflite,
             target_len=200, device_rules=args.device_rules, context=args.context)
