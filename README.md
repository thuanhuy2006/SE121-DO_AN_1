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
│   ├── data/                     # Dữ liệu (bị .gitignore): CSV Kaggle hoặc CSV AAMI inter-patient
│   ├── build_aami_interpatient_dataset.py # Tạo DS1/DS2 chuẩn AAMI EC57 từ MIT-BIH (wfdb)
│   ├── preprocess.py             # Notch 50 Hz + Butterworth Bandpass & Chuẩn hóa Min-Max
│   ├── train_1d_cnn.py           # Huấn luyện mô hình 1D-CNN bằng TensorFlow/Keras
│   ├── export_tflite.py          # Lượng tử hóa (DEFAULT/FLOAT16/INT8) & xuất .tflite
│   ├── evaluate.py               # Đánh giá độ chính xác & Confusion Matrix
│   ├── create_additional_models.py # Sinh heart_rate_cnn & ecg_tiny_cnn
│   └── test_filter.py            # Unit test bộ lọc + kiểm tra đồng bộ DSP Python <-> Kotlin
├── wear_os/                      # Mã nguồn ứng dụng Wear OS (Android / Kotlin Wear Compose)
│   └── src/main/
│       ├── java/.../sensor       # Đọc cảm biến ECG, DSP, Pan-Tompkins (EcgSignalProcessor.kt)
│       ├── java/.../ml           # Suy luận TFLite (TfliteEcgClassifier.kt)
│       ├── java/.../presentation # Giao diện ứng dụng (Wear Compose UI)
│       └── assets/               # Các file mô hình .tflite
├── mobile_app/                   # Mã nguồn ứng dụng Android Phone (Companion App)
├── .agents/skills/               # Các Skill tự động hóa dành cho AI Agent
├── .gemini/hooks/                # Hook cho agent (giới hạn 2 MB, chặn rò rỉ dữ liệu ECG)
├── .githooks/                    # Git Hooks tự động hóa (pre-commit, commit-msg)
├── .mcp/                         # Cấu hình Model Context Protocol (ADB WearOS & Filesystem)
├── CLAUDE.md                     # Hướng dẫn tổng quan cho AI coding agent
├── GEMINI.md                     # Tài liệu quy chuẩn kiến trúc dự án
└── README.md                     # Tài liệu hướng dẫn dự án
```

---

## 🚀 3. Hướng dẫn Cài đặt & Sử dụng

### Step 1: Chuẩn bị Tập dữ liệu (Dataset)

Do tập dữ liệu có dung lượng lớn ($> 100\text{ MB}$), các file CSV được tự động bỏ qua bởi `.gitignore`.

**Cách A (khuyến nghị) – Inter-patient chuẩn AAMI EC57:** tự động tải MIT-BIH từ PhysioNet và tạo `mitbih_aami_ds1_train.csv` / `mitbih_aami_ds2_test.csv`:

```bash
python ai_pipeline/build_aami_interpatient_dataset.py
```

**Cách B – Kaggle (intra-patient):**

1. Tải bộ dữ liệu chuẩn **MIT-BIH Arrhythmia Database** (file `mitbih_train.csv` và `mitbih_test.csv`) trêm đường dẫn:" https://www.kaggle.com/datasets/shayanfazeli/heartbeat?resource=download&select=mitbih_train.csv" và "https://www.kaggle.com/datasets/shayanfazeli/heartbeat?resource=download&select=mitbih_test.csv".
2. Đặt cả 2 file CSV vào thư mục: `ai_pipeline/data/`.

### Step 2: Cài đặt Môi trường Python

Cài đặt các thư viện cần thiết cho AI Pipeline:

```bash
pip install tensorflow scipy numpy pandas scikit-learn wfdb
```

Kiểm tra bộ lọc và đồng bộ DSP giữa Python và Wear OS:

```bash
python -m unittest ai_pipeline/test_filter.py -v
```

### Step 3: Huấn luyện & Xuất Mô hình TFLite

1. **Huấn luyện mô hình 1D-CNN** (tự động xuất TFLite sau khi train):

   ```bash
   python ai_pipeline/train_1d_cnn.py --data ai_pipeline/data/mitbih_aami_ds1_train.csv --mode inter-patient
   # Dữ liệu Kaggle: --data ai_pipeline/data/mitbih_train.csv --mode intra-patient
   ```

2. **Đánh giá chất lượng mô hình**:

   ```bash
   python ai_pipeline/evaluate.py --test-data ai_pipeline/data/mitbih_aami_ds2_test.csv --model ai_pipeline/ecg_model.keras
   ```

3. **Lượng tử hóa & Xuất file `.tflite`** (`DEFAULT` | `FLOAT16` | `INT8`):
   ```bash
   python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras DEFAULT
   ```
   _(File `ecg_1d_cnn.tflite` được ghi đè vào `wear_os/src/main/assets/`, `mobile_app/src/main/assets/models/` và `ai_pipeline/`; sẽ báo lỗi nếu vượt 2 MB)_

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
