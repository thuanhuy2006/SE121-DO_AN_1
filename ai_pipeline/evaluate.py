import sys
import numpy as np
import pandas as pd
import tensorflow as tf
from sklearn.metrics import classification_report, confusion_matrix
from train_1d_cnn import fast_resample_matrix

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

def evaluate(test_csv_path: str = "ai_pipeline/data/mitbih_test.csv", 
             model_path: str = "ai_pipeline/ecg_model.keras",
             target_len: int = 200):
    print(f"Đang nạp dữ liệu kiểm thử từ: {test_csv_path}...")
    df = pd.read_csv(test_csv_path, header=None)
    X_raw = df.iloc[:, :-1].values.astype(np.float32)
    y_test = df.iloc[:, -1].values.astype(np.int32)

    print(f"Đang nội suy mẫu kiểm thử từ {X_raw.shape[1]} sang {target_len} điểm...")
    X_resampled = fast_resample_matrix(X_raw, orig_len=X_raw.shape[1], target_len=target_len)
    X_test = X_resampled.reshape(-1, target_len, 1)

    print(f"Đang nạp mô hình đã huấn luyện từ: {model_path}...")
    model = tf.keras.models.load_model(model_path)
    
    print(f"Đang tiến hành dự đoán trên {len(X_test)} mẫu kiểm thử...")
    y_pred_probs = model.predict(X_test, batch_size=256, verbose=1)
    y_pred = np.argmax(y_pred_probs, axis=1)

    target_names = [
        "Class 0: Normal (N)",
        "Class 1: SVEB (S)",
        "Class 2: VEB/PVC (V)",
        "Class 3: Fusion (F)",
        "Class 4: Unknown (Q)"
    ]

    print("\n=================== BÁO CÁO ĐÁNH GIÁ MÔ HÌNH (MIT-BIH TEST SET - 200 POINTS) ===================")
    print(classification_report(y_test, y_pred, target_names=target_names, digits=4))
    print("=================== MA TRẬN NHẦM LẪN (CONFUSION MATRIX) ===================")
    print(confusion_matrix(y_test, y_pred))

if __name__ == "__main__":
    test_csv = sys.argv[1] if len(sys.argv) > 1 else "ai_pipeline/data/mitbih_test.csv"
    model_file = sys.argv[2] if len(sys.argv) > 2 else "ai_pipeline/ecg_model.keras"
    evaluate(test_csv, model_file, target_len=200)