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

- Kích thước các model `.tflite` hiện hành (ngân sách **< 2 MB** = 2048 KB; được hook kiểm tra trước commit):
  - `ecg_1d_cnn.tflite`: **177,064 bytes (~172.9 KB)** (`DEFAULT` dynamic-range quantization, DS2 inter-patient Acc 90.30%, Se_V 92.73%, PPV_V 56.89%)
  - `ecg_tiny_cnn.tflite`: **21,184 bytes (~20.7 KB)** (bản nén nhẹ, DS2 Acc 89.01%, Se_V 82.08%, PPV_V 69.52%)
  - `afib_rr.tflite`: **6,820 bytes (~6.7 KB)** (MLP 12 đặc trưng R-R, ngưỡng OOF hiệu chỉnh `0.35`, Test Se 97.48%, Sp 91.25%, F1 92.16%)
- Quick Heart Rate (5s): đo trung vị cảm biến PPG `Sensor.TYPE_HEART_RATE` (không dùng model `.tflite`).
- Latency **< 15 ms / inference** trên Exynos W1000.
- Quantization: `DEFAULT` (dynamic-range — mặc định cho `ecg_1d_cnn`), `FLOAT16` hoặc `INT8` (full-integer quantization với `representative_dataset`, giữ tensor I/O `FLOAT32`).
- Input model: 1D-CNN nhận `float32 [1, 200, 1]` chuẩn hóa Min-Max `[0, 1]` → output `float32 [1, 5]` softmax; `afib_rr.tflite` nhận `float32 [1, 12]` → output `float32 [1, 2]`.
- Cửa sổ cắt nhịp: **`[R - 90, R + 110)` = 200 mẫu** tại 360 Hz (đỉnh R cố định tại index `90`) — đồng bộ tuyệt đối giữa `build_aami_interpatient_dataset.py` và `EcgSignalProcessor.kt`.
- Tần số xử lý: **360 Hz** (chuẩn MIT-BIH; cảm biến gốc 500 Hz → resample tỉ lệ 18/25); khoảng R-R sinh lý hợp lệ **`330..2000 ms`** đồng bộ giữa `afib_features.py`, `AfibFeatureExtractor.kt` và `EcgSignalProcessor.kt`.
- **An toàn y tế:** không dùng nhãn khẳng định chẩn đoán tuyệt đối trên UI; luôn giữ disclaimer "chưa kiểm duyệt lâm sàng".
- **Quyền riêng tư:** không hardcode giá trị dữ liệu ECG thô (`raw_ecg_stream = [...]`), `patient_id = "..."`, `volunteer_name = "..."` trong file `.kt/.py/.json/.xml` (hook `sanitize_ecg_logs.py` sẽ chặn commit; tên cột/biến `df['patient_id']` vẫn hợp lệ).

## 3. Luồng dữ liệu (Data Flow)

```
BioActive Sensor (500 Hz, Samsung Health Sensor SDK)
  → Fractional Resampler 500→360 Hz (tỉ số 18/25)
  → DC blocker thích nghi → Notch 50 Hz (Q=8) → Butterworth Bandpass 0.5–45 Hz (2 SOS, order 2)
  → Pan-Tompkins R-peak detection (+ SQI, motion artifact, flatline detection)
  → Beat segmentation quanh đỉnh R [R-90, R+110) → Auto-polarity inversion → Min-Max [0,1] → 200 điểm
  → Incremental per-beat TFLite 1D-CNN (classifySingleBeat qua beatInferenceChannel trong lúc đo 30s)
  → SessionDecisionEngine (kết hợp SQI, tỷ lệ nhịp AAMI, afib_rr.tflite ở ngưỡng 0.35, HR)
  → UI đồng hồ / rung → đồng bộ báo cáo phiên đo (120 Hz fullWaveform) sang phone qua WatchTransportBridge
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

## 4. AI Pipeline (`ai_pipeline/`)

| File | Chức năng |
|---|---|
| `build_aami_interpatient_dataset.py` | Tải MIT-BIH qua `wfdb`, lọc nhân quả `filter_ecg_causal` (`lfilter` + `sosfilt`), cắt `[R-90, R+110)`, chia **inter-patient DS1/DS2** (De Chazal 2004), bỏ pacemaker 102/104/107/217 → `data/mitbih_aami_ds1_train.csv`, `data/mitbih_aami_ds2_test.csv` |
| `preprocess.py` | `filter_ecg` (`filtfilt`), `filter_ecg_causal` (`lfilter` + `sosfilt` khớp Wear OS), `normalize_signal`, `resample_to_length` |
| `train_1d_cnn.py` | `build_model` (4 khối Conv1D + GAP + Dense 64 + Dropout 0.35), `StratifiedGroupKFold` 5-fold theo bệnh nhân, augmentation, EarlyStopping, tự export `.tflite` (`--quantization`) |
| `evaluate.py` | Đánh giá độ chính xác, AAMI `Se_V`/`PPV_V`/`Sp_V` & Confusion Matrix trên DS2 cho cả `.keras` và `--tflite` |
| `export_tflite.py` | `export_and_quantize(...)` hỗ trợ `DEFAULT`, `FLOAT16`, `INT8` (có `representative_dataset`) → đồng bộ sang `wear_os/src/main/assets/ecg_1d_cnn.tflite`, `mobile_app/src/main/assets/models/ecg_1d_cnn.tflite` và `ai_pipeline/ecg_1d_cnn.tflite` |
| `create_additional_models.py` | Sinh `ecg_tiny_cnn.tflite` (20.7 KB, DS1 causal inter-patient + `StratifiedGroupKFold`) cho chế độ tiết kiệm pin |
| `afib_features.py` & `train_afib.py` | Trích xuất 12 đặc trưng R-R `[330, 2000] ms` và huấn luyện `afib_rr.tflite` (6.7 KB) kèm hiệu chỉnh ngưỡng OOF (`threshold=0.35`) |
| `test_filter.py` | Unit test DSP nhân quả/zero-phase, đồng bộ hệ số/cửa sổ Kotlin, golden AFib features, và contract SHA-256 + smoke test `.tflite` |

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

# Tạo lại toàn bộ các dòng phụ & AFib:
python ai_pipeline/create_additional_models.py
python ai_pipeline/train_afib.py

# Chạy unit test Kotlin trên cả Wear OS & Mobile:
.\gradlew.bat :wear_os:testDebugUnitTest :mobile_app:testDebugUnitTest --console=plain --no-configuration-cache
```

Dữ liệu CSV (> 100 MB) bị `.gitignore` — tải từ Kaggle "shayanfazeli/heartbeat" hoặc build bằng `wfdb`.

## 5. Ứng dụng Wear OS (`wear_os/`, package `com.example.doan1`)

- `sensor/HeartRateSensorManager.kt` — điều phối Samsung Health Sensor SDK (`libs/samsung-health-sensor-api-1.4.1.aar`), Quick HR 5s PPG median, watchdog mất tiếp xúc, phiên đo 30 s với suy luận từng nhịp bất đồng bộ qua `beatInferenceChannel`.
- `sensor/EcgSignalProcessor.kt` — toàn bộ DSP realtime (resampler, DC blocker, notch, bandpass, Pan-Tompkins với `ArrayDeque` pending peaks chờ đủ `POST_R_SAMPLES = 110`, `FloatArray` session buffer, RR `330..2000 ms`, SQI, flatline, HRV).
- `sensor/AfibFeatureExtractor.kt` & `ml/AfibRhythmClassifier.kt` — trích xuất 12 đặc trưng R-R (parity 100% với `afib_features.py`) và chạy `afib_rr.tflite` ở ngưỡng `0.35f`.
- `sensor/SessionDecisionEngine.kt` — engine quyết định kết quả phiên 30 s thuần Kotlin (xử lý SQI, AFib narrow-QRS khi `ectopicRatio < 0.30f`, AAMI V/S/F/Q, HR < 50 / > 100 BPM, N).
- `ml/TfliteEcgClassifier.kt` & `ml/OtaModelManager.kt` — suy luận đơn nhịp `classifySingleBeat()` (`[1,200,1] -> [1,5]`), quản lý nạp/kiểm tra SHA-256/hot-swap model OTA tối đa 2 MB.
- `sync/WatchTransportBridge.kt` — Wearable Data Layer + Bluetooth RFCOMM (ưu tiên kết nối mã hóa trước insecure) + Wi-Fi LAN bridge (chỉ bật trong debug) + cache offline `pending_sessions` và xóa item sau `/session_ack`.
- `presentation/MainActivity.kt` — Wear Compose UI (`keepAwake` chỉ giữ sáng khi đang đo hoặc có tiếp xúc, `ACTION_TEST_SIMULATION` chỉ mở khi `FLAG_DEBUGGABLE`).
- `assets/` — `ecg_1d_cnn.tflite`, `ecg_tiny_cnn.tflite`, `afib_rr.tflite` (không nén: `noCompress += "tflite"`).

**Message paths (phone → watch):** `/handshake_request`, `/sync_data_layer`, `/ping_test`, `/disconnect`, `/start_measurement`, `/stop_measurement`, `/restart_session`, `/set_simulation_mode`, `/model_switch`, `/model_transfer_start|chunk|complete`, `/model_reset_default`, `/session_ack`, `/update_symptoms`.
**(watch → phone):** `/handshake_ack`, `/watch_status`, `/measurement_state`, `/ecg_session_completed`, `/model_transfer_status`.
Khi thêm path mới, cập nhật **cả hai** phía (`WatchTransportBridge.kt`/`HeartRateSensorManager.kt` và `WearableDataReceiver.kt`).

## 6. Companion App (`mobile_app/`, package `com.example.mobile_app`)

- `MainActivity.kt` — host 3 tab Compose + nhận `extra_session_id` từ notification để mở thẳng `BeatInspectorScreen`, giữ kết nối qua rotation (`isChangingConfigurations`).
- `service/WearableDataReceiver.kt` — singleton (`getInstance(context)`), lắng nghe Data Layer/Bluetooth RFCOMM/debug LAN, đẩy parsing sang `Dispatchers.Default`, đồng bộ qua `sessionsChangedEvent`, gửi model OTA.
- `service/EcgWearableListenerService.kt` — service nền nhận báo cáo phiên đo, gửi `/session_ack`, bắn notification kèm `extra_session_id`.
- `data/EcgDataModels.kt` — `LiveEcgPacket`, `EcgSessionRecord`, `AbnormalBeatMarker`, `ModelTransferState`, `getFriendlyDiagnosis()` (hỗ trợ nhãn `AF`).
- `data/EcgStorageManager.kt` — lưu metadata JSON (`ecg_sessions.json`) bằng atomic write + `fd.sync()` và tách `fullWaveform` ra file nhị phân `waveforms/<id>.bin` (Float32 LE), giữ tối đa 100 phiên.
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
