# CLAUDE.md

Hướng dẫn cho AI coding agent (Claude / Gemini) khi làm việc trong repo **SE121-DO_AN_1**.

## 1. Tổng quan dự án

Ứng dụng phát hiện rối loạn nhịp tim từ tín hiệu **Raw ECG (Lead I)** trên **Samsung Galaxy Watch 7 (Wear OS, Exynos W1000)** bằng mô hình **1D-CNN** chạy on-device qua **TensorFlow Lite / LiteRT**, kèm một **companion app Android** trên điện thoại để giám sát, lưu lịch sử và quản lý mô hình.

Repo gồm 3 phần chính:

| Thư mục | Ngôn ngữ | Vai trò |
|---|---|---|
| `ai_pipeline/` | Python (TensorFlow, SciPy, wfdb) | Tạo dataset AAMI, huấn luyện, đánh giá, xuất `.tflite`, unit test DSP |
| `wear_os/` | Kotlin + Wear Compose | App đồng hồ: đọc cảm biến ECG, DSP, R-peak, suy luận TFLite |
| `mobile_app/` | Kotlin + Jetpack Compose (Material3) | App điện thoại: nhận stream, hiển thị, lịch sử, gửi model OTA sang đồng hồ |

## 2. Ràng buộc kỹ thuật (BẮT BUỘC)

- Kích thước model `.tflite` **< 2 MB** (`export_tflite.py`, hook `.gemini/hooks` và `.githooks/pre-commit` đều chặn nếu vượt 2048 KB).
- Latency **< 15 ms / inference** trên Exynos W1000.
- Quantization: `DEFAULT` (dynamic-range), `FLOAT16` hoặc `INT8` (full-integer quantization với `representative_dataset`, giữ tensor I/O `FLOAT32`).
- Input model: tensor `float32` shape **`[1, 200, 1]`**, giá trị Min-Max về `[0, 1]`. Output: `float32 [1, 5]` softmax.
- Cửa sổ cắt nhịp: **`[R - 90, R + 110)` = 200 mẫu** tại 360 Hz (đỉnh R cố định tại index `90`) — đồng bộ tuyệt đối giữa `build_aami_interpatient_dataset.py` và `EcgSignalProcessor.kt`.
- Tần số xử lý: **360 Hz** (chuẩn MIT-BIH). Cảm biến gốc 500 Hz → resample tỉ lệ 18/25.
- **An toàn y tế:** không dùng nhãn khẳng định chẩn đoán tuyệt đối trên UI; luôn giữ disclaimer "chưa kiểm duyệt lâm sàng".
- **Quyền riêng tư:** không hardcode giá trị dữ liệu ECG thô (`raw_ecg_stream = [...]`), `patient_id = "..."`, `volunteer_name = "..."` trong file `.kt/.py/.json/.xml` (hook `sanitize_ecg_logs.py` sẽ chặn commit; tên cột/biến `df['patient_id']` vẫn hợp lệ).

## 3. Luồng dữ liệu (Data Flow)

```
BioActive Sensor (500 Hz, Samsung Health Sensor SDK)
  → Fractional Resampler 500→360 Hz (tỉ số 18/25)
  → DC blocker thích nghi → Notch 50 Hz (Q=8) → Butterworth Bandpass 0.5–45 Hz (2 SOS, order 2)
  → Pan-Tompkins R-peak detection (+ SQI, motion artifact, flatline detection)
  → Beat segmentation quanh đỉnh R [R-90, R+110) → Auto-polarity inversion → Min-Max [0,1] → 200 điểm
  → TFLite 1D-CNN → Confidence margin + consensus 8 nhịp
  → UI đồng hồ / rung / notification → gửi kết quả sang phone (Wearable MessageClient / Bluetooth)
```

Hệ số filter trong `EcgSignalProcessor.kt` được tính sẵn từ SciPy (`butter`, `iirnotch` ở `fs=360`) và được kiểm tra tự động bởi `ai_pipeline/test_filter.py`. **Nếu đổi tham số filter hoặc cửa sổ cắt nhịp ở một phía, bắt buộc cập nhật phía còn lại và chạy `python -m unittest ai_pipeline/test_filter.py -v`.**

### Nhãn phân loại (AAMI EC57, 5 lớp)

| Id | Lớp | Ý nghĩa |
|---|---|---|
| 0 | N | Bình thường / Non-ectopic (N, L, R, e, j) |
| 1 | S | Ngoại tâm thu trên thất – SVEB (A, a, J, S) |
| 2 | V | Ngoại tâm thu thất – VEB/PVC (V, E) |
| 3 | F | Nhịp hợp nhất – Fusion |
| 4 | Q | Không xác định / Paced (/, f, Q) |

`heart_rate_cnn.tflite` dùng bộ nhãn khác: Normal / Bradycardia / Tachycardia / Irregular / Motion Artifact.

## 4. AI Pipeline (`ai_pipeline/`)

| File | Chức năng |
|---|---|
| `build_aami_interpatient_dataset.py` | Tải MIT-BIH qua `wfdb`, lọc, cắt cửa sổ `[R-90, R+110)`, chia **inter-patient DS1/DS2** (De Chazal 2004), bỏ record pacemaker 102/104/107/217 → `data/mitbih_aami_ds1_train.csv`, `data/mitbih_aami_ds2_test.csv` |
| `preprocess.py` | `filter_ecg` (notch + bandpass, `filtfilt`), `normalize_signal`, `resample_to_length` (187→200) |
| `train_1d_cnn.py` | `build_model` (4 khối Conv1D 48/96/128/144 + GAP + Dense 64 + Dropout 0.35), `StratifiedGroupKFold` theo bệnh nhân, class weight `sqrt(balanced)`, EarlyStopping, tự export TFLite |
| `evaluate.py` | Classification report + confusion matrix trên DS2 |
| `export_tflite.py` | `export_and_quantize(...)` hỗ trợ `DEFAULT`, `FLOAT16`, `INT8` (có `representative_dataset`) → đồng bộ sang `wear_os/src/main/assets/ecg_1d_cnn.tflite`, `mobile_app/src/main/assets/models/ecg_1d_cnn.tflite` và `ai_pipeline/ecg_1d_cnn.tflite` |
| `create_additional_models.py` | Sinh `heart_rate_cnn.tflite` và `ecg_tiny_cnn.tflite` (Low Power, < 50 KB) cho Dynamic Model Switcher |
| `test_filter.py` | Unit test bộ lọc DSP, chuẩn hóa, nội suy và kiểm tra đồng bộ hệ số lọc / cửa sổ cắt nhịp giữa Python và `EcgSignalProcessor.kt` |

Hỗ trợ cả CSV Kaggle gốc (187 cột + nhãn, không header → nội suy lên 200) và CSV inter-patient (200 cột + `label` + `patient_id`).

### Lệnh thường dùng (chạy từ root repo)

```bash
pip install tensorflow scipy numpy pandas scikit-learn wfdb

# Chạy unit test DSP & kiểm tra đồng bộ Python <-> Kotlin
python -m unittest ai_pipeline/test_filter.py -v

# Tạo dataset Inter-patient chuẩn AAMI EC57
python ai_pipeline/build_aami_interpatient_dataset.py

# Huấn luyện & đánh giá
python ai_pipeline/train_1d_cnn.py --data ai_pipeline/data/mitbih_aami_ds1_train.csv --mode inter-patient --epochs 18 --batch-size 128
python ai_pipeline/evaluate.py --test-data ai_pipeline/data/mitbih_aami_ds2_test.csv --model ai_pipeline/ecg_model.keras

# Xuất TFLite (DEFAULT | FLOAT16 | INT8) và đồng bộ sang wear_os + mobile_app
python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras DEFAULT
python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras INT8 --calib ai_pipeline/data/mitbih_aami_ds1_train.csv

# Tạo thêm các model phụ (heart_rate_cnn, ecg_tiny_cnn)
python ai_pipeline/create_additional_models.py
```

Dữ liệu CSV (> 100 MB) bị `.gitignore` — tải từ Kaggle "shayanfazeli/heartbeat" hoặc build bằng `wfdb`.

## 5. Ứng dụng Wear OS (`wear_os/`, package `com.example.doan1`)

- `sensor/HeartRateSensorManager.kt` — kết nối Samsung Health Sensor SDK (`libs/samsung-health-sensor-api-1.4.1.aar`), fallback cảm biến chuẩn / chế độ mô phỏng, phiên đo 30 s, chế độ sạc, notification, rung, giao tiếp với phone qua `MessageClient`.
- `sensor/EcgSignalProcessor.kt` — toàn bộ DSP realtime (resampler, notch, bandpass, Pan-Tompkins, cắt nhịp `[R - PRE_R_SAMPLES, R + POST_R_SAMPLES)` với `PRE_R_SAMPLES = 90`, `POST_R_SAMPLES = 110`, SQI, flatline, HRV: RMSSD/SDNN/stress).
- `ml/TfliteEcgClassifier.kt` — nạp model từ assets hoặc file (hot-swap), `classify()` với ngưỡng tin cậy (abnormal ≥ 0.70, Q ≥ 0.85) + consensus (≥ 2 nhịp bất thường liên tiếp hoặc ≥ 3/8).
- `presentation/MainActivity.kt` — Wear Compose UI (`HeartRateApp`, `SamsungEcgMeasuringScreen`, `EcgSessionResultScreen`, `RealtimeEcgCanvas`).
- `assets/` — `ecg_1d_cnn.tflite`, `ecg_tiny_cnn.tflite`, `heart_rate_cnn.tflite` (không nén: `noCompress += "tflite"`).

**Message paths (phone → watch):** `/handshake_request`, `/ping_test`, `/disconnect`, `/start_measurement`, `/stop_measurement`, `/restart_session`, `/set_simulation_mode`, `/model_transfer_start|chunk|complete`, `/model_reset_default`.
**(watch → phone):** `/handshake_ack`, `/watch_status`, `/measurement_state`, `/ecg_stream`, `/ecg_session_completed`, `/model_transfer_status`.
Khi thêm path mới, cập nhật **cả hai** phía (`HeartRateSensorManager.kt` và `WearableDataReceiver.kt`).

## 6. Companion App (`mobile_app/`, package `com.example.mobile_app`)

- `service/WearableDataReceiver.kt` — trung tâm kết nối: scan thiết bị, Wearable Node API hoặc Bluetooth socket (JSON có trường `path`), StateFlow cho UI, gửi model OTA theo chunk.
- `data/EcgDataModels.kt` — data class (`LiveEcgPacket`, `EcgSessionRecord`, `ArrhythmiaEvent`, `ModelTransferState`...), `getFriendlyDiagnosis()`.
- `data/EcgStorageManager.kt` — lưu JSON (`ecg_sessions.json`, `arrhythmia_events.json`) bằng atomic write.
- `ui/screens/` — `LiveMonitorScreen`, `RealtimeRollingEcgMonitor`, `BeatInspectorScreen`, `HistoryAnalyticsScreen`, `ReportsAndSettingsScreen`, `DevicePairingSheet`, `ModelManagementSheet`.

## 7. Build Android

- Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml` (AGP 9.4, Kotlin 2.2.10, LiteRT 2.2.0, compileSdk/targetSdk 37, Java 11).
- Modules: `:wear_os` (minSdk 30), `:mobile_app` (minSdk 24). Cả hai dùng `applicationId = "com.example.doan1"` (bắt buộc trùng để Wearable Data Layer ghép cặp).

```bash
./gradlew :wear_os:assembleDebug
./gradlew :mobile_app:assembleDebug
adb pair <IP_WATCH>:<PORT> && adb connect <IP_WATCH>:<PORT>
./gradlew :wear_os:installDebug
```

## 8. Quy ước & Git

- Bật hooks: `git config core.hooksPath .githooks`.
- `commit-msg`: Conventional Commits — `feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert` (+ `(scope)` tùy chọn).
- `pre-commit`: kiểm tra cú pháp Python, chạy `python -m unittest ai_pipeline/test_filter.py` khi sửa `ai_pipeline/*.py` hoặc `EcgSignalProcessor.kt`, và chặn `.tflite` > 2 MB.
- Comment, log và chuỗi UI chủ yếu viết **tiếng Việt** — giữ nguyên phong cách này.
- Script Python luôn `sys.stdout.reconfigure(encoding='utf-8')` để in tiếng Việt trên Windows.
- Không commit dataset CSV / file `.dat .hea .atr` / `local.properties`.

## 9. Tự động hóa cho Agent

### Skills (`.agents/skills/`)

Tất cả các skill đều có YAML frontmatter chuẩn (`name`, `description`) và hướng dẫn thực thi chi tiết:

| Skill | Đường dẫn | Mục đích | Input chính | Output |
|---|---|---|---|---|
| `filter-ecg` | `.agents/skills/filter-ecg/SKILL.md` | Lọc Notch 50 Hz + Butterworth Bandpass 0.5–45 Hz tại 360 Hz, đối chiếu hệ số với `EcgSignalProcessor.kt` | `raw_signal`, `sampling_rate=360`, `lowcut=0.5`, `highcut=45.0` | `filtered_signal` |
| `segment-rpeak` | `.agents/skills/segment-rpeak/SKILL.md` | Dò đỉnh R và cắt nhịp cố định 200 điểm `[R-90, R+110)`, chuẩn hóa Min-Max `[0, 1]` | `clean_signal`, `sampling_rate=360`, `window_size=200`, `pre_r=90` | `segments (N, 200)` |
| `train-1dcnn` | `.agents/skills/train-1dcnn/SKILL.md` | Xây & huấn luyện 1D-CNN 5 lớp AAMI (Inter-patient / Intra-patient) | `dataset_path`, `mode="inter-patient"`, `epochs=18`, `batch_size=128`, `lr=0.001` | `.keras`, `val_loss`, `val_accuracy` |
| `export-tflite` | `.agents/skills/export-tflite/SKILL.md` | Chuyển Keras → `.tflite` (`DEFAULT`/`FLOAT16`/`INT8`) và đồng bộ vào `wear_os` + `mobile_app` | `keras_model_path`, `output_tflite_paths`, `quantization`, `calibration_csv` | `file_size_kb`, `is_success` |
| `adb-benchmark` | `.agents/skills/adb-benchmark/SKILL.md` | Đo latency/RAM thực tế trên Galaxy Watch 7 qua ADB Wireless bằng `benchmark_model` | `device_ip`, `tflite_path`, `num_iterations=100` | `avg_latency_ms` (< 15 ms), `peak_memory_mb` |

### Hooks agent (`.gemini/hooks/hooks.json`)

- `validate-tflite-size-budget` (pre-file-edit trên `wear_os/src/main/assets/*.tflite`) → `python .gemini/hooks/validate_tflite_budget.py` (≤ 2048 KB).
- `check-ecg-privacy-leak` (pre-commit) → `python .gemini/hooks/sanitize_ecg_logs.py` (quét các file staged để chặn dữ liệu sinh trắc học hoặc ID bệnh nhân bị hardcode).

### MCP (`.mcp/server_config.json`)

- `adb-wearos`: `@modelcontextprotocol/server-adb` (dùng biến môi trường `${ANDROID_HOME}`).
- `project-filesystem`: `@modelcontextprotocol/server-filesystem` cho `./wear_os/src/main/assets`, `./mobile_app/src/main/assets/models`, và `./ai_pipeline`.
