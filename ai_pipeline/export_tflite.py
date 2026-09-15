import os
import sys
import tensorflow as tf

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

def export_and_quantize(keras_model_path: str = "ai_pipeline/ecg_model.keras", 
                        output_tflite_paths: list = None,
                        quantization: str = "DEFAULT"):
    if output_tflite_paths is None:
        output_tflite_paths = [
            "app/src/main/assets/ecg_1d_cnn.tflite",
            "wear_os_app/app/src/main/assets/ecg_1d_cnn.tflite"
        ]

    if not os.path.exists(keras_model_path):
        raise FileNotFoundError(f"Không tìm thấy file mô hình Keras tại: {keras_model_path}. Hãy chạy train_1d_cnn.py trước.")

    print(f"Đang nạp mô hình Keras từ: {keras_model_path}...")
    model = tf.keras.models.load_model(keras_model_path)

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    
    if quantization == "DEFAULT":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
    elif quantization == "FLOAT16":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        converter.target_spec.supported_types = [tf.float16]
    elif quantization == "INT8":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        
    print(f"Đang chuyển đổi và lượng tử hóa sang định dạng TFLite ({quantization})...")
    tflite_model = converter.convert()

    for path in output_tflite_paths:
        output_dir = os.path.dirname(os.path.abspath(path))
        os.makedirs(output_dir, exist_ok=True)
        with open(path, "wb") as f:
            f.write(tflite_model)
        size_kb = os.path.getsize(path) / 1024
        print(f" Xuất file thành công: {path}")
        print(f"   Kích thước: {size_kb:.2f} KB (Ràng buộc: < 2048 KB)")

    return True

if __name__ == "__main__":
    keras_path = sys.argv[1] if len(sys.argv) > 1 else "ai_pipeline/ecg_model.keras"
    quant = sys.argv[2] if len(sys.argv) > 2 else "DEFAULT"
    export_and_quantize(keras_model_path=keras_path, quantization=quant)