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
- **Dung lượng mô hình TFLite** (ngân sách $< 2\text{ MB}$):
  - `ecg_1d_cnn.tflite`: **177,224 B (~173.1 KB)** (tầng 1, `DEFAULT` dynamic-range quantization; sau cả hai tầng trên DS2 inter-patient: Acc **93.21%**, Se_V **94.18%**, PPV_V **93.08%**).
  - `ecg_tiny_cnn.tflite`: **21,656 B (~21.1 KB)** (tầng 1 bản nhẹ; sau cả hai tầng trên DS2: Acc **93.56%**, Se_V **94.28%**, PPV_V **94.13%**).
  - `beat_context.bin`: **47,436 B (~46.3 KB)** (tầng 2, xét lại từng nhịp theo nhịp nền của chính người đo khi hết phiên 30 s).
  - Cả ba model học thêm nhiễu thật của Galaxy Watch 7 (`ai_pipeline/watch_noise.py`), nên ít báo nhầm hơn hẳn khi sóng đo ở đầu ngón tay có nhiễu; ngưỡng run cơ của đồng hồ nâng từ 0,04 lên 0,055 lần biên độ QRS.
  - Nhịp trên thất (S) vẫn yếu: DS2 Se_S **12.98%**, PPV_S **21.64%** (kiểm định chéo theo bệnh nhân trên DS1: **57.6%** / **52.1%**).
  - `afib_rr.tflite`: **6,820 B (~6.7 KB)** (MLP 12 đặc trưng R-R phát hiện Rung nhĩ ở ngưỡng `0.35`).
- **Đo nhịp tim nhanh 5s (Quick HR)**: Dùng trung vị (median) cảm biến quang học PPG `Sensor.TYPE_HEART_RATE` (không dùng TFLite).
- **Độ trễ suy luận (Latency)**: $< 15\text{ ms / inference}$.
- **Tần số xử lý mục tiêu**: 360 Hz, phân đoạn `[R-90, R+110)` (200 điểm), dải R-R sinh lý `[330, 2000] ms`.

---

## 📁 2. Cấu trúc Dự án

```text
SE121-DO_AN_1/
├── ai_pipeline/                  # Pipeline huấn luyện & xử lý dữ liệu AI (Python)
│   ├── data/                     # Dữ liệu (bị .gitignore): CSV Kaggle hoặc CSV AAMI inter-patient
│   ├── build_aami_interpatient_dataset.py # Tạo DS1/DS2 chuẩn AAMI EC57 từ MIT-BIH (wfdb)
│   ├── preprocess.py             # filter_ecg & filter_ecg_causal (Notch 50 Hz + Butterworth 0.5-45 Hz)
│   ├── train_1d_cnn.py           # Huấn luyện mô hình 1D-CNN bằng TensorFlow/Keras
│   ├── export_tflite.py          # Lượng tử hóa (DEFAULT/FLOAT16/INT8) & xuất .tflite
│   ├── evaluate.py               # Đánh giá độ chính xác & Confusion Matrix (Keras & TFLite)
│   ├── create_additional_models.py # Sinh ecg_tiny_cnn.tflite (21.1 KB) trên DS1 AAMI
│   ├── beat_context_features.py  # 25 đặc trưng ngữ cảnh phiên cho tầng 2
│   ├── train_beat_context.py     # Huấn luyện tầng 2 -> beat_context.bin
│   ├── afib_features.py          # Trích xuất 12 đặc trưng R-R [330..2000 ms] cho AFib
│   ├── train_afib.py             # Huấn luyện afib_rr.tflite & hiệu chỉnh ngưỡng OOF (0.35)
│   └── test_filter.py            # Unit test DSP, golden AFib features, contract .tflite
├── wear_os/                      # Mã nguồn ứng dụng Wear OS (Android / Kotlin Wear Compose)
│   └── src/main/
│       ├── java/.../sensor       # DSP (EcgSignalProcessor.kt), AfibFeatureExtractor, SessionDecisionEngine
│       ├── java/.../ml           # Suy luận TFLite (TfliteEcgClassifier, AfibRhythmClassifier, OtaModelManager)
│       ├── java/.../sync         # WatchTransportBridge (Data Layer, Bluetooth RFCOMM mã hóa), hàng đợi phiên chờ
│       ├── java/.../presentation # Giao diện ứng dụng (Wear Compose UI)
│       └── assets/               # ecg_1d_cnn.tflite, ecg_tiny_cnn.tflite, afib_rr.tflite, beat_context.bin
├── mobile_app/                   # Companion App (lưu lịch sử + waveforms/*.bin)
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

Kiểm tra bộ lọc, đồng bộ DSP/AFib giữa Python và Wear OS, và chạy toàn bộ unit test:

```bash
python -m unittest ai_pipeline/test_filter.py ai_pipeline/test_device_rules.py ai_pipeline/test_watch_rpeak.py -v
.\gradlew.bat :wear_os:testDebugUnitTest :mobile_app:testDebugUnitTest --console=plain --no-configuration-cache
```

### Step 3: Huấn luyện & Xuất Mô hình TFLite

1. **Huấn luyện theo thứ tự** (mỗi bước tự xuất file sang các app; phải chạy lại bước cuối mỗi khi huấn luyện lại một CNN):

   ```bash
   python ai_pipeline/train_1d_cnn.py
   python ai_pipeline/create_additional_models.py
   python ai_pipeline/train_beat_context.py
   # Dữ liệu Kaggle (chỉ có tầng 1): python ai_pipeline/train_1d_cnn.py --data ai_pipeline/data/mitbih_train.csv --mode intra-patient
   ```

2. **Đánh giá chất lượng mô hình**:

   ```bash
   python ai_pipeline/evaluate.py --tflite ai_pipeline/ecg_1d_cnn.tflite --context
   ```

   `--context` in thêm bảng số liệu sau cả hai tầng. Số liệu dùng cho báo cáo nên lấy từ bảng này, vì đó là kết quả đồng hồ dùng để kết luận phiên đo. `--device-rules` in bảng cho ngưỡng dự phòng từng nhịp, chỉ dùng khi phiên có dưới 8 nhịp (lớp S/V/F cần xác suất ≥ 0.60 và P(N) < 0.30, lớp Q cần ≥ 0.80 và P(N) < 0.15, xem `ai_pipeline/device_rules.py`).

   > **Giới hạn cần ghi trong báo cáo:** MIT-BIH ghi ở đạo trình MLII, còn Galaxy Watch đo Lead I (hai ngón tay), nên hình thái QRS khác nhau. Model AFib được train trên đỉnh R chuẩn của AFDB, còn đồng hồ tự dò đỉnh R (có thể sót hoặc thừa nhịp). Các số liệu trên là kết quả trên dữ liệu chuẩn, chưa phải hiệu năng đã kiểm chứng trên đồng hồ.

3. **Train lại model AFib trên đỉnh R do đồng hồ phát hiện** (khuyến nghị):

   ```bat
   ai_pipeline\retrain_afib.bat
   ```

   Script cài `wfdb` + `numba`, tải tín hiệu AFDB và MIT-BIH (khoảng 700 MB, chỉ lần đầu), chạy bản Python của bộ Pan-Tompkins trên đồng hồ (`ai_pipeline/watch_rpeak.py`) cho từng cửa sổ 30 s như một phiên đo mới, rồi train và xuất `afib_rr.tflite`. Ngưỡng mới được ghi tự động vào `AfibRhythmClassifier.DEFAULT_THRESHOLD`. Muốn quay về cách cũ (đỉnh R chuẩn của chuyên gia): `python ai_pipeline/build_afib_dataset.py --peaks annotation`.

4. **Lượng tử hóa & Xuất file `.tflite`** (`DEFAULT` | `FLOAT16` | `INT8`):
   ```bash
   python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras DEFAULT
   ```
   _(File `ecg_1d_cnn.tflite` được ghi đè vào `wear_os/src/main/assets/`, `mobile_app/src/main/assets/models/` và `ai_pipeline/`; sẽ báo lỗi nếu vượt 2 MB)_

### Step 4: Chạy ứng dụng Wear OS

0. **Thêm Samsung Health Sensor SDK** (bắt buộc, không có trong repo): tải Samsung Health Sensor SDK 1.4.1 từ trang Samsung Developers (Samsung Health > Sensor SDK), rồi chép file `samsung-health-sensor-api-1.4.1.aar` vào `wear_os/libs/`. File `.aar` bị `.gitignore` chặn và không được commit vì giấy phép SDK chưa rõ có cho phân phối lại hay không. Thiếu file này thì module `wear_os` không biên dịch được; `mobile_app` và `ai_pipeline` vẫn build và test bình thường.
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
