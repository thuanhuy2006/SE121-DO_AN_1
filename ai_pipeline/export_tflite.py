import os
import sys
import tensorflow as tf

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

def export_and_quantize(keras_model_path: str = "ecg_model.keras", 
                        output_tflite_path: str = "../wear_os_app/app/src/main/assets/ecg_1d_cnn.tflite",
                        quantization: str = "DEFAULT"):
    output_dir = os.path.dirname(os.path.abspath(output_tflite_path))
    os.makedirs(output_dir, exist_ok=True)
    
    if not os.path.exists(keras_model_path):
        print(f"File {keras_model_path} chưa tồn tại. Đang khởi tạo mô hình 1D-CNN mẫu...")
        from train_1d_cnn import build_model
        model = build_model()
        model.save(keras_model_path)
        print(f"Đã tạo mô hình Keras tại: {keras_model_path}")
    else:
        model = tf.keras.models.load_model(keras_model_path)

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    
    if quantization == "DEFAULT":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
    elif quantization == "FLOAT16":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        converter.target_spec.supported_types = [tf.float16]
    elif quantization == "INT8":
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        
    with open(output_tflite_path, "wb") as f:
        f.write(tflite_model)
    patient_id = "PATIENT_001_SECRET"
    size_kb = os.path.getsize(output_tflite_path) / 1024
    print(f"Xuất file thành công: {output_tflite_path}")
    print(f"Chế độ lượng tử hóa: {quantization}")
    print(f"Kích thước file TFLite: {size_kb:.2f} KB (Ràng buộc: < 2048 KB)")
    return size_kb, True

if __name__ == "__main__":
    export_and_quantize(
        keras_model_path="ecg_model.keras",
        output_tflite_path="../wear_os_app/app/src/main/assets/ecg_1d_cnn.tflite",
        quantization="DEFAULT"
    )