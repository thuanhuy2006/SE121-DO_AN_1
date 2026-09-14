import numpy as np
import pandas as pd
import tensorflow as tf
from sklearn.metrics import classification_report, confusion_matrix

def evaluate(test_csv_path: str, model_path: str = "ecg_model.keras"):
    df = pd.read_csv(test_csv_path, header=None)
    X_test = df.iloc[:, :-1].values.reshape(-1, 187, 1)
    y_test = df.iloc[:, -1].values

    model = tf.keras.models.load_model(model_path)
    y_pred_probs = model.predict(X_test)
    y_pred = np.argmax(y_pred_probs, axis=1)

    print("\n--- Báo cáo đánh giá mô hình ---")
    print(classification_report(y_test, y_pred, digits=4))
    print("\n--- Ma trận nhầm lẫn (Confusion Matrix) ---")
    print(confusion_matrix(y_test, y_pred))

if __name__ == "__main__":
    evaluate("mitbih_test.csv")