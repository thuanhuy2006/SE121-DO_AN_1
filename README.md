# ECG 1D-CNN on Wear OS - Chẩn đoán Rối loạn Nhịp tim trên Galaxy Watch 7

Dự án phát triển ứng dụng chẩn đoán rối loạn nhịp tim từ tín hiệu **Raw ECG (Lead I)** thời gian thực trên đồng hồ thông minh **Samsung Galaxy Watch 7 (Wear OS)**, sử dụng mô hình **1D-CNN** tối ưu hóa bằng **TensorFlow Lite (INT8 / FP16 Quantization)**.

---

## 📌 1. Tổng quan & Ràng buộc Kỹ thuật

### 🎯 Mục tiêu

- **Ứng dụng**: Thu thập tín hiệu ECG thô từ cảm biến BioActive trên Wear OS, lọc nhiễu, phân đoạn nhịp tim và đưa vào mô hình 1D-CNN để phát hiện bất thường nhịp tim.
- **Quy trình xử lý dữ liệu (Data Pipeline)**:
  $$\text{Raw ECG Stream (500Hz)} \xrightarrow{\text{Resampler (360Hz)}} \text{Notch 50Hz \& Butterworth (0.5 - 45Hz)} \xrightarrow{\text{R-Peak Cut (200 points)}} \text{TFLite Inference} \rightarrow \text{UI Alert / Logging}$$

### ⚙️ Ràng buộc kỹ thuật & Phần cứng

- **Phần cứng mục tiêu**: Samsung Galaxy Watch 7 (Wear OS) – Vi xử lý **Exynos W1000**.
- **Dung lượng mô hình TFLite**: $< 2\text{ MB}$ (Mô hình hiện tại nén đạt **~65 KB**).
- **Độ trễ suy luận (Latency)**: $< 15\text{ ms / inference}$.
- **Tần số xử lý mục tiêu**: 360 Hz.
- **Số điểm 1 nhịp tim (Window length)**: 200 điểm dữ liệu.

---

## 📁 2. Cấu trúc Dự án

```text
SE121-DO_AN_1/
├── ai_pipeline/                  # Pipeline huấn luyện & xử lý dữ liệu AI (Python)
│   ├── data/                     # Thư mục chứa tập dữ liệu MIT-BIH (xem hướng dẫn tải bên dưới)
│   │   ├── mitbih_train.csv      # Tập huấn luyện (87,554 mẫu nhịp tim)
│   │   └── mitbih_test.csv       # Tập kiểm thử (21,892 mẫu nhịp tim)
│   ├── preprocess.py             # Bộ lọc Butterworth Bandpass & Chuẩn hóa Min-Max
│   ├── train_1d_cnn.py           # Huấn luyện mô hình 1D-CNN bằng TensorFlow/Keras
│   ├── export_tflite.py          # Lượng tử hóa & Xuất mô hình sang định dạng .tflite
│   ├── evaluate.py               # Đánh giá độ chính xác & Confusion Matrix
│   └── test_filter.py            # Unit test cho bộ lọc tín hiệu ECG
├── wear_os/                      # Mã nguồn ứng dụng Wear OS (Android / Kotlin Wear Compose)
│   └── src/main/
│       ├── java/.../presentation # Giao diện ứng dụng (Wear Compose UI)
│       └── assets/               # Chứa file mô hình nén ecg_1d_cnn.tflite
├── mobile_app/                   # Mã nguồn ứng dụng Android Phone (Companion App)
├── .agents/skills/               # Các Skill tự động hóa dành cho AI Agent (Gemini/MCP)
├── .githooks/                    # Git Hooks tự động hóa (pre-commit, commit-msg)
├── .mcp/                         # Cấu hình Model Context Protocol (ADB WearOS & Filesystem)
├── GEMINI.md                     # Tài liệu quy chuẩn kiến trúc dự án
└── README.md                     # Tài liệu hướng dẫn dự án
```

---

## 🚀 3. Hướng dẫn Cài đặt & Sử dụng

### Step 1: Chuẩn bị Tập dữ liệu (Dataset)

Do tập dữ liệu có dung lượng lớn ($> 100\text{ MB}$), các file CSV được tự động bỏ qua bởi `.gitignore`.

1. Tải bộ dữ liệu chuẩn **MIT-BIH Arrhythmia Database** (file `mitbih_train.csv` và `mitbih_test.csv`) trêm đường dẫn:" https://www.kaggle.com/datasets/shayanfazeli/heartbeat?resource=download&select=mitbih_train.csv" và "https://www.kaggle.com/datasets/shayanfazeli/heartbeat?resource=download&select=mitbih_test.csv".
2. Đặt cả 2 file CSV vào thư mục: `ai_pipeline/data/`.

### Step 2: Cài đặt Môi trường Python

Cài đặt các thư viện cần thiết cho AI Pipeline:

```bash
pip install tensorflow scipy numpy pandas scikit-learn
```

### Step 3: Huấn luyện & Xuất Mô hình TFLite

1. **Huấn luyện mô hình 1D-CNN**:

   ```bash
   python -c "from ai_pipeline.train_1d_cnn import train; train('ai_pipeline/data/mitbih_train.csv', 'ai_pipeline/ecg_model.keras')"
   ```

2. **Đánh giá chất lượng mô hình**:

   ```bash
   python -c "from ai_pipeline.evaluate import evaluate; evaluate('ai_pipeline/data/mitbih_test.csv', 'ai_pipeline/ecg_model.keras')"
   ```

3. **Lượng tử hóa & Xuất file `.tflite` sang Wear OS App**:
   ```bash
   python ai_pipeline/export_tflite.py
   ```
   _(File mô hình `ecg_1d_cnn.tflite` sẽ tự động được ghi đè vào thư mục `wear_os/src/main/assets/`)_

### Step 4: Chạy ứng dụng Wear OS

1. Mở dự án trong **Android Studio**.
2. Bật chế độ **ADB Wireless Debugging** trên Galaxy Watch 7.
3. Kết nối đồng hồ qua ADB:
   ```bash
   adb pair <ĐỊA_CHỈ_IP_ĐỒNG_HỒ>:<Cổng>
   ```
4. Nhấn **Run** trên Android Studio để nạp ứng dụng lên đồng hồ.

---

## 🛠️ 4. Quy chuẩn Đóng góp & Commit (Git Conventions)

Dự án tích hợp sẵn hệ thống **Git Hooks** để kiểm tra chất lượng code và bắt buộc tuân thủ quy chuẩn commit:

### Bật Git Hooks cho dự án:

Chạy lệnh sau 1 lần duy nhất sau khi clone mã nguồn:

```bash
git config core.hooksPath .githooks
```

### Quy chuẩn Tiêu đề Commit (Conventional Commits):

Tiêu đề commit (Summary) bắt buộc phải tuân theo định dạng:
`<type>: <nội dung>` hoặc `<type>(<scope>): <nội dung>`

- **`feat:`**: Thêm tính năng mới (ví dụ: `feat(model): thêm bộ lọc Butterworth Bandpass`)
- **`fix:`**: Sửa lỗi (ví dụ: `fix(export): sửa lỗi lượng tử hóa TFLite`)
- **`chore:`**: Cập nhật file cấu hình, `.gitignore`, gradle (ví dụ: `chore: cập nhật .gitignore`)
- **`docs:`**: Cập nhật tài liệu (ví dụ: `docs: cập nhật README.md, README.md`)
- **`refactor:`**: Tối ưu lại code
- **`test:`**: Viết hoặc sửa test

---

## ⚠️ 5. Khước từ Trách nhiệm Y tế (Medical Disclaimer)

> **LƯU Ý quan trọng**: Ứng dụng và mô hình trong dự án này được phát triển phục vụ mục đích nghiên cứu và thử nghiệm kỹ thuật. Kết quả chẩn đoán của ứng dụng **không có giá trị khẳng định y khoa tuyệt đối** và không thể thay thế cho các thiết bị y tế chuyên dụng hoặc chỉ định từ bác sĩ chuyên khoa khi chưa qua kiểm duyệt lâm sàng.
