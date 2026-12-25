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

- Các model hiện hành (ngân sách **< 2 MB** = 2048 KB mỗi file `.tflite`; được hook kiểm tra trước commit). Số DS2 là kết quả **sau cả hai tầng** trên nhịp cắt tại đỉnh R chuẩn, lấy bằng `evaluate.py --tflite ... --context`:
  - `ecg_1d_cnn.tflite`: **177,224 bytes (~173.1 KB)** (tầng 1, `DEFAULT` dynamic-range quantization; DS2 Acc 93.21%, Se_V 94.18%, PPV_V 93.08%, Se_S 12.98%, PPV_S 21.64%)
  - `ecg_tiny_cnn.tflite`: **21,656 bytes (~21.1 KB)** (tầng 1 bản nhẹ; DS2 Acc 93.56%, Se_V 94.28%, PPV_V 94.13%, Se_S 12.32%, PPV_S 21.54%)
  - `beat_context.bin`: **47,436 bytes (~46.3 KB)** (tầng 2, cây tăng cường gradient trên 25 đặc trưng ngữ cảnh phiên, chạy bằng Kotlin thuần, dùng chung cho cả hai CNN)
  - Cả ba model học thêm nhiễu thật của đồng hồ (`watch_noise.py`). Trên DS2 ghép nhiễu đó ở mức 0,03 lần QRS, phiên bình thường bị báo nhầm 1,9% (model cũ 10%), phiên ngoại tâm thu thất bắt đúng 84,6% (cũ 82,7%); trên sóng sạch báo nhầm 4/269 phiên (cũ 2/269)
  - `afib_rr.tflite`: **6,820 bytes (~6.7 KB)** (MLP 12 đặc trưng R-R, ngưỡng OOF hiệu chỉnh `0.35`, Test Se 97.48%, Sp 91.25%, F1 92.16%)
- Quick Heart Rate: trung vị 5 s cảm biến PPG `Sensor.TYPE_HEART_RATE` (không dùng model `.tflite`). Cảm biến cần khoảng 10 s mới có nhịp đầu tiên nên cả lần đo khoảng 15 s; trong lúc chờ hiện "Đang tìm mạch" kèm trái tim đập.
- **Nhịp S là điểm yếu còn lại.** Kiểm định chéo theo bệnh nhân trên DS1: Se_S 57.6%, PPV_S 52.1% (riêng CNN chỉ 16.2% / 4.5%). Trên DS2 thấp hơn nhiều vì 75% nhịp S nằm ở bản ghi 232, nơi gần như nhịp nào cũng là S nên không có nhịp nền để so. Không được ghi là "phát hiện tốt" nhịp S.
- Latency **< 15 ms / inference** trên Exynos W1000.
- Quantization: `DEFAULT` (dynamic-range — mặc định cho `ecg_1d_cnn`), `FLOAT16` hoặc `INT8` (full-integer quantization với `representative_dataset`, giữ tensor I/O `FLOAT32`).
- Input model: 1D-CNN nhận `float32 [1, 200, 1]` chuẩn hóa Min-Max `[0, 1]` → output `float32 [1, 5]` softmax; `afib_rr.tflite` nhận `float32 [1, 12]` → output `float32 [1, 2]`.
- Cửa sổ cắt nhịp: **`[R - 90, R + 110)` = 200 mẫu** tại 360 Hz (đỉnh R cố định tại index `90`) — đồng bộ tuyệt đối giữa `build_aami_interpatient_dataset.py` và `EcgSignalProcessor.kt`.
- Tần số xử lý: **360 Hz** (chuẩn MIT-BIH; cảm biến gốc 500 Hz → resample tỉ lệ 18/25); khoảng R-R sinh lý hợp lệ **`330..2000 ms`** đồng bộ giữa `afib_features.py`, `AfibFeatureExtractor.kt` và `EcgSignalProcessor.kt`.
- **Không lật cực tính từng nhịp.** Nhịp thất hướng xuống là dấu hiệu quan trọng, nên chiều sóng chỉ được quyết định một lần cho cả phiên (> 60% nhịp hướng xuống, ví dụ đeo tay phải), giống nhau ở `normalize_session_polarity` (Python) và `BeatContextFeatures.isSessionInverted` (Kotlin).
- Mọi lựa chọn (tham số, ngưỡng, luật phiên) chỉ dựa trên **DS1** với kiểm định chéo theo bệnh nhân. **DS2 chỉ để chấm điểm cuối**, không dùng để chỉnh.
- **Quyền riêng tư:** không hardcode giá trị dữ liệu ECG thô (`raw_ecg_stream = [...]`), `patient_id = "..."`, `volunteer_name = "..."` trong file `.kt/.py/.json/.xml` (hook `sanitize_ecg_logs.py` sẽ chặn commit; tên cột/biến `df['patient_id']` vẫn hợp lệ).

## 3. Luồng dữ liệu (Data Flow)

```
BioActive Sensor (500 Hz, Samsung Health Sensor SDK)
  → Vừa chạm: chờ ít nhất 3 s và tới khi hết trôi nền lẫn run tay (tối đa 10 s, trong lúc chờ hiện lời nhắc, sóng đổi màu cam khi nhiễu) rồi mới đếm 30 s; bộ dò nhịp học lại từ lúc này.
    Hết 30 s mà chưa đủ 25 s sóng sạch thì đo tiếp, tối đa 60 s (dừng sớm nếu không thể gom đủ 20 s); trong lúc đo nhắc "Thả lỏng tay" / "Giữ yên ngón tay" khi 2 s gần nhất bị nhiễu
  → Fractional Resampler 500→360 Hz (tỉ số 18/25)
  → DC blocker thích nghi → Notch 50 Hz (Q=8) → Butterworth Bandpass 0.5–45 Hz (2 SOS, order 2)
  → Dò QRS kiểu Pan-Tompkins trên đạo hàm của sóng làm mượt 25 ms (chỉ để tìm nhịp, sóng lưu và nhịp đưa vào model giữ nguyên),
    ngưỡng thích nghi theo biên độ người đo và nâng theo năng lượng nền khi run cơ (học 3 s đầu, tìm lại nhịp sót, loại sóng T;
    + flatline) → căn đỉnh R
  → Beat segmentation [R-90, R+110) → Min-Max [0,1] → 200 điểm (giữ nguyên chiều sóng)
  → Tầng 1: TFLite 1D-CNN từng nhịp (classifySingleBeat qua beatInferenceChannel trong lúc đo)
  → Hết phiên, SessionWaveformCleaner: khử điện lưới còn sót (notch 50 Hz Q=4), thông thấp 40 Hz, lọc xuôi rồi ngược, bù đường nền 600 ms
  → SignalStability: bỏ nhịp và R-R nằm trong đoạn trôi nền, run cơ hoặc ngón tay cử động, tính số giây sóng sạch
  → Dò và cắt lại nhịp trên sóng đã làm sạch (SessionRhythm, beatsOnCleanWaveform) → SessionBeatAnalyzer: chốt cực tính cả phiên → phân loại các nhịp đó
    → Tầng 2: beat_context.bin xét lại từng nhịp theo nhịp nền của chính người đo (cần ≥ 8 nhịp, nếu không giữ kết quả tầng 1)
  → FingerShift: nhịp thất không giống nhịp thất nào khác và có sóng quanh nó bất thường là gai do ngón tay xê dịch → bỏ cả đoạn ±0,4 s
  → Rung nhĩ: SessionRhythm dò lại nhịp trên sóng đã làm sạch → afib_rr.tflite (ngưỡng 0.35) chỉ trên các khoảng R-R trong đoạn sạch, không kề nhịp ngoại tâm thu
  → SessionDecisionEngine (số giây sạch, số nhịp từng lớp, rung nhĩ, HR)
  → UI đồng hồ / rung → SessionReport (sóng toàn phiên 120 Hz, đơn vị mV) → PendingSessionStore → điện thoại
```

Hệ số filter trong `EcgSignalProcessor.kt` được tính sẵn từ SciPy (`butter`, `iirnotch` ở `fs=360`) và được kiểm tra tự động bởi `ai_pipeline/test_filter.py`. **Nếu đổi tham số filter hoặc cửa sổ cắt nhịp ở một phía, bắt buộc cập nhật phía còn lại và chạy `python -m unittest ai_pipeline/test_filter.py -v`.** Quy tắc này cũng áp dụng cho cách căn đỉnh R (`align_r_peaks` ↔ `PEAK_SEARCH_RADIUS`/`PEAK_SWITCH_RATIO`), 25 đặc trưng ngữ cảnh (`beat_context_features.py` ↔ `BeatContextFeatures.kt`) và ngưỡng từng nhịp (`device_rules.py` ↔ `BeatDecisionRules.kt`).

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
| `build_aami_interpatient_dataset.py` | Tải MIT-BIH qua `wfdb`, lọc nhân quả `filter_ecg_causal` (`lfilter` + `sosfilt`), căn đỉnh R và chốt cực tính theo phiên 30 s như đồng hồ, cắt `[R-90, R+110)`, chia **inter-patient DS1/DS2** (De Chazal 2004), bỏ pacemaker 102/104/107/217 → `data/mitbih_aami_ds1_train.csv`, `data/mitbih_aami_ds2_test.csv` (kèm cột `session_id`, `peak_sample`) |
| `preprocess.py` | `filter_ecg` (`filtfilt`), `filter_ecg_causal` (`lfilter` + `sosfilt` khớp Wear OS), `align_r_peaks` (căn đỉnh R khớp Wear OS), `clean_session_waveform` (khớp `SessionWaveformCleaner.kt`), `normalize_signal`, `resample_to_length` |
| `train_1d_cnn.py` | `build_model` (4 khối Conv1D + GAP + Dense 64 + Dropout 0.35), `StratifiedGroupKFold` 5-fold theo bệnh nhân để đánh giá rồi huấn luyện lại trên toàn bộ DS1, augmentation (kể cả nhiễu thật của đồng hồ), lưu dự đoán ngoài fold `data/oof_<tên>.npz` (`oof` trên nhịp gốc, `oof_noisy` trên bản DS1 có nhiễu đồng hồ) cho tầng 2, tự export `.tflite` (`--quantization`) |
| `evaluate.py` | Đánh giá độ chính xác, AAMI `Se_V`/`PPV_V`/`Sp_V` & Confusion Matrix trên DS2 cho cả `.keras` và `--tflite`; `--context` chấm sau cả hai tầng (kết quả trên đồng hồ), `--device-rules` chấm ngưỡng dự phòng từng nhịp |
| `export_tflite.py` | `export_and_quantize(...)` hỗ trợ `DEFAULT`, `FLOAT16`, `INT8` (có `representative_dataset`) → đồng bộ sang `wear_os/src/main/assets/ecg_1d_cnn.tflite`, `mobile_app/src/main/assets/models/ecg_1d_cnn.tflite` và `ai_pipeline/ecg_1d_cnn.tflite` |
| `create_additional_models.py` | Sinh `ecg_tiny_cnn.tflite` (21.1 KB) cho chế độ tiết kiệm pin, dùng chung cách huấn luyện với `train_1d_cnn.py` |
| `watch_noise.py` | Nhiễu thật của Galaxy Watch 7 (phổ theo dải tần đo từ sóng thô, không lưu dữ liệu ECG) qua đúng bộ lọc của đồng hồ: `augment_with_watch_noise` cho 75% nhịp khi huấn luyện CNN (mức 0..0,08 lần QRS), `noisy_session_copy` tạo bản DS1 có nhiễu (mỗi phiên một mức 0..0,07) cho OOF và tầng 2 |
| `beat_context_features.py` & `train_beat_context.py` | 25 đặc trưng ngữ cảnh (độ sớm, độ giống nhịp trội, xác suất CNN) và huấn luyện tầng 2 trên OOF của **cả hai** CNN → `beat_context.bin`, kèm mẫu đối chiếu `wear_os/src/test/resources/beat_context_golden.csv`. **Phải chạy lại mỗi khi huấn luyện lại một trong hai CNN** |
| `device_rules.py` | Ngưỡng từng nhịp (S/V/F ≥ 0.60 và P(N) < 0.30; Q ≥ 0.80 và P(N) < 0.15) khi chưa có kết quả tầng 2, khớp `BeatDecisionRules.kt` |
| `afib_features.py` & `train_afib.py` | Trích xuất 12 đặc trưng R-R `[330, 2000] ms` và huấn luyện `afib_rr.tflite` (6.7 KB) kèm hiệu chỉnh ngưỡng OOF (`threshold=0.35`) |
| `test_filter.py` | Unit test DSP nhân quả/zero-phase, đồng bộ hệ số/cửa sổ Kotlin, golden AFib features, golden đặc trưng và xác suất tầng 2, và contract SHA-256 + smoke test model |

Hỗ trợ cả CSV Kaggle gốc (187 cột + nhãn, không header → nội suy lên 200) và CSV inter-patient (200 cột `f_0..f_199` + `label` + `patient_id` + `session_id` + `peak_sample`).

### Lệnh thường dùng (chạy từ root repo)

```bash
pip install tensorflow scipy numpy pandas scikit-learn wfdb

# Chạy unit test DSP & kiểm tra đồng bộ Python <-> Kotlin
python -m unittest ai_pipeline/test_filter.py ai_pipeline/test_device_rules.py -v

# Tạo dataset Inter-patient chuẩn AAMI EC57
python ai_pipeline/build_aami_interpatient_dataset.py

# Huấn luyện theo đúng thứ tự này (tầng 2 cần OOF của cả hai CNN), rồi đánh giá
python ai_pipeline/train_1d_cnn.py
python ai_pipeline/create_additional_models.py
python ai_pipeline/train_beat_context.py
python ai_pipeline/evaluate.py --tflite ai_pipeline/ecg_1d_cnn.tflite --context

# Xuất TFLite (DEFAULT | FLOAT16 | INT8) và đồng bộ sang wear_os + mobile_app
python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras DEFAULT
python ai_pipeline/export_tflite.py ai_pipeline/ecg_model.keras INT8 --calib ai_pipeline/data/mitbih_aami_ds1_train.csv

# Huấn luyện lại model rung nhĩ:
python ai_pipeline/train_afib.py

# Chạy unit test Kotlin trên cả Wear OS & Mobile:
.\gradlew.bat :wear_os:testDebugUnitTest :mobile_app:testDebugUnitTest --console=plain --no-configuration-cache
```

Dữ liệu CSV (> 100 MB) bị `.gitignore` — tải từ Kaggle "shayanfazeli/heartbeat" hoặc build bằng `wfdb`.

## 5. Ứng dụng Wear OS (`wear_os/`, package `com.example.doan1`)

- `sensor/HeartRateSensorManager.kt` — điều phối Samsung Health Sensor SDK (`libs/samsung-health-sensor-api-1.4.1.aar`), Quick HR 5s PPG median, watchdog mất tiếp xúc, phiên đo 30 s (đo thêm tới 60 s khi sóng chưa đủ sạch, kèm lời nhắc `signalHint` và mức nhiễu `signalNoiseLevel`, 1 = chạm ngưỡng) với suy luận từng nhịp bất đồng bộ qua `beatInferenceChannel`. Trong lúc đo không hiện nhãn bất thường của từng nhịp, vì kết luận chỉ có sau tầng 2.
- `sensor/MeasurementSessionRules.kt` — quy tắc vòng đời phiên đo khi app bị ẩn, mở lại, cắm hoặc rút sạc (`chargingStarted`, `listening`: kết quả chưa bấm OK phải giữ nguyên nhịp tim) hoặc mất tiếp xúc, cần chạm liên tục ≥ 0,3 s mới mở phiên (`MIN_CONTACT_SAMPLES`, vì cảm biến vừa bật hay báo có tiếp xúc trong một gói mẫu dù chưa ai chạm), khi nào được bắt đầu đếm 30 s (`isSettling`: phiên đã mở nhưng chưa ghi nhịp nào; `canStartRecording` cần `SignalProblem.NONE` sau ≥ 3 s, quá 10 s thì vẫn bắt đầu), khi nào dừng hoặc đo thêm (`shouldFinishRecording`) và lời nhắc theo loại nhiễu (`signalHint`).
- `sensor/HeartbeatPresence.kt` — 6 giây sóng gần nhất có thấy nhịp tim không (đỉnh năng lượng độ dốc ≥ 4,5 lần nền, hoặc các nhịp giống nhau ≥ 0,7) và `WearCheck`: có tiếp xúc mà 3 giây liền không thấy (xét từ giây thứ 8 sau khi chạm, và chưa từng thấy trong lần chạm đó) thì nhắc "Hãy đeo đồng hồ", vì cảm biến off-body của hệ thống có khi vẫn báo đang đeo. Chỉ là lời nhắc, không tự dừng phiên; nhấc tay lúc đó thì lý do dừng cũng là câu này thay cho "Nhấc tay quá sớm". Bấm đo 8 s mà chưa có tiếp xúc (`WEAR_REMINDER_MS`) cũng nhắc như vậy. Chưa có bản ghi thật nào của lúc không đeo để kiểm tra.
- `sensor/ChargerState.kt` — đồng hồ có đang sạc không: 5 s sau thông báo cắm/rút sạc thì tin thông báo, vì trạng thái pin hệ thống lưu cập nhật chậm hơn vài chục ms (hỏi lại ngay làm nút Đo ECG bị khóa sau khi rút sạc). Không hỏi thẳng `ACTION_BATTERY_CHANGED` ở chỗ khác.
- `sensor/SignalStability.kt` — nhận ra đoạn đường nền trôi do ngón tay chưa tiếp xúc vững: trung vị trượt 600 ms, độ trôi trong ±1,5 s so với biên độ QRS lớn nhất trong ±2 s, ngưỡng `0.31`. Phải so với nhịp ở gần chứ không so với biên độ trung vị, nếu không người có nhịp thất cao bị coi là nhiễu. Thêm run cơ: độ lệch chuẩn phần sóng nhanh hơn ~18 Hz (sóng trừ trung bình 25 ms, trung vị trong ±1 s) vượt `0.055` lần biên độ QRS trung vị (chọn trên DS1 ghép nhiễu thật của đồng hồ: model đã học nhiễu này nên ở 0,055 kết luận không kém model cũ ở 0,04; từ 0,06 phiên bình thường bị báo nhầm tăng rõ. Nhiễu nền của đồng hồ khoảng 0,02 mV nên QRS cần ≥ ~0,4 mV). Bước chờ ổn định dùng `settlingCheck` (2 s gần nhất, run cơ so với biên độ QRS của các nhịp vừa dò được như bản đồ nhiễu, không lấy biên độ cả đoạn vì một gai nhiễu sẽ che run tay). `NoiseMap` giữ cả mức nhiễu từng 0,1 s (`tremorPerSecond`, `driftPerSecond`, `recentLevel`). Loại nhiễu thứ ba là ngón tay cử động (vài Hz): độ lệch chuẩn của đoạn nghỉ giữa hai nhịp vượt `MAX_REST_RATIO = 0.08` lần biên độ QRS (trung vị 5 nhịp). Cả ba đo trên sóng đã khử điện lưới. DS1 ghép sóng nhiễu thật, kiểm định chéo: phiên bình thường bị báo nhầm V 12% → 9%, phiên có nhịp thất bắt đúng 69% → 76%; DS2 (chỉ để chấm, không dùng để chọn): 12,1% → 11,7% và 65% → 73%. Đổi lại trên DS2 sạch báo nhầm 0,6% → 1,6%. Dùng cho lời nhắc và quyết định đo thêm trong lúc đo (`sessionNoiseMap`), và bước loại đoạn nhiễu cuối phiên (`excludeNoisyStretches`).
- `sensor/FingerShift.kt` — loại "nhịp thất" thật ra là gai do ngón tay xê dịch (`EcgSignalProcessor.excludeFingerShifts`, chạy sau khi phân loại cuối phiên). Gai cao hơn nhịp tim nên bộ dò đếm nó là nhịp, còn bản đồ nhiễu so độ trôi nền với chính gai đó nên thấy sóng sạch. Không loại chỉ vì cao: chỉ loại nhịp V **không giống nhịp V nào khác** trong phiên (tương quan < `0.9`) **và** có sóng quanh nó bất thường (cao > `1.9` lần nhịp thường, đoạn nghỉ gợn > `0.15`, hoặc đường nền trước và sau lệch > `0.4`); bỏ cả ±0,4 s, tính là đoạn nhiễu. DS1 ghép đoạn xê dịch lấy từ bản ghi thật của đồng hồ: phiên bình thường bị báo nhầm V 4,5% → 1,0%, phiên có nhịp thất bắt đúng 87,6% → 87,0%; ghép nhiễu nền: 22,5% → 13,2% và 81,8% → 78,4%; sóng sạch không đổi (1,4%, 90,1%). DS2 (chỉ để chấm): 8,2% → 1,6% và 83,8% → 77,7%; nhiễu nền 16,7% → 9,1% và 71,9% → 66,9%; sóng sạch 1,6% giữ nguyên và **92,4% → 89,3%**. Điểm yếu: phiên chỉ có vài nhịp thất mà mỗi nhịp một hình thì dễ bị bỏ sót.
- `sensor/SessionWaveformCleaner.kt` — làm sạch cả đoạn sóng sau bộ lọc thời gian thực, dùng cho bản đồ nhiễu, bước chờ ổn định, nhịp cuối phiên, sóng gửi điện thoại và đồ thị (thang đồ thị tự chỉnh theo biên độ nhịp). Cần vì điện lưới thật ở 50,1-50,25 Hz cao tới 0,9 mV, lọt qua notch hẹp và từng bị tính là run cơ. Khớp `clean_session_waveform` trong `preprocess.py`. Độ trôi nền phải đo TRƯỚC khi bù nền.
- `sensor/EcgSignalProcessor.kt` — toàn bộ DSP realtime (giới hạn đầu vào ±2000 mV: điện áp nền da - điện cực thật tới 287 mV, cắt ở 250 mV làm sóng phẳng; bộ trừ nền chỉ bám nhanh khi lệch quá `ELECTRODE_JUMP_MV = 20`: mức 2 mV cũ nuốt đỉnh R khi nền trôi và tạo nhịp thất giả; resampler, DC blocker, notch, bandpass, dò QRS thích nghi với `ArrayDeque` pending peaks chờ đủ `POST_R_SAMPLES = 110`, sóng phiên `FloatArray` theo mV không cắt đỉnh, `RrInterval` `330..2000 ms` kèm vị trí hai đỉnh, flatline, HRV).
- `sensor/BeatContextFeatures.kt`, `sensor/SessionBeatAnalyzer.kt` & `ml/BeatContextClassifier.kt` — tầng 2: 25 đặc trưng ngữ cảnh (parity với `beat_context_features.py`), chốt cực tính cả phiên, đọc và chạy `beat_context.bin`. Thiếu hoặc hỏng file thì giữ kết quả tầng 1.
- `ml/BeatDecisionRules.kt` — đổi xác suất thành nhãn: ngưỡng từ chối cho kết quả từng nhịp, argmax cho kết quả tầng 2.
- `sensor/SessionRhythm.kt` — dò lại đỉnh R trên sóng cả phiên đã làm sạch, dùng cho kết luận cuối phiên. **Nhịp thất** (`EcgSignalProcessor.beatsOnCleanWaveform`, `includeWideBeats = true`): bộ dò lúc đo đếm cả gai nhiễu, nên nhịp thật ngay sau gai trông như đến sớm và bị gọi là V. Ngưỡng năng lượng 6-20 Hz là `0.4` lần mức QRS khi nền yên (nền ≤ `0.09`), tăng dần tới `0.6` khi nền nhiễu (≥ `0.14`), hoặc nhịp cao ít nhất bằng nhịp thường quanh nó, để không sót nhịp thất rộng. DS1 ghép nhiễu, kiểm định chéo: phiên bình thường bị báo nhầm V 85% → 23%, phiên có nhịp thất bắt đúng 97% → 82% (sóng sạch 3,1% → 1,4% và 91% → 90%). DS2 (chỉ để chấm): 80,5% → 16,7% và 95,2% → 71,9%, sóng sạch giữ 1,6% và 94,9% → 92,4%. Các số V này tính trên nhịp đồng hồ tự dò, nên không so được với số tính trên nhịp chú thích ở mục `SignalStability`. **Rung nhĩ** (`getRhythmIntervals`): ngưỡng cố định `0.6`, nhãn S/V/F lấy từ nhịp dò lúc đo (`recutOnCleanWaveform`); đổi sang nhãn của nhịp dò lại thì sóng sạch trên DS2 bị báo nhầm rung nhĩ 1,9% → 4,6% nên không dùng. R-R dò ngay lúc đo (`getSessionRr`) lẫn gai nhiễu nên nhịp đều trông như rung nhĩ; nhịp tim và HRV cuối phiên cũng lấy từ nhịp dò lại (`getSessionAverageBpm(rhythm)`, `getHrvResult(rhythm)`; dưới 5 khoảng R-R sạch mới dùng nhịp dò lúc đo). Phiên nhiễu có nhịp tim lệch quá 10%: DS1 47,9% → 5,4%, DS2 (chỉ để chấm) 47,5% → 11,8%; sóng sạch không đổi. Nhịp phải mạnh ≥ `0.6` lần mức QRS quanh nó, đỉnh căn theo nhịp mẫu của phiên. Chọn trên DS1 + phần huấn luyện của afdb ghép nhiễu thật, model chấm ngoài fold: phiên không rung nhĩ bị báo nhầm 28% → 3%, rung nhĩ bắt đúng 65% → 76% (sóng sạch 1,5% → 2,0% và 89% → 94%). DS2 + phần test của afdb (chỉ để chấm): 25,9% → 5,2% và 70,4% → 72,0%, sóng sạch giữ nguyên 1,9% và 98,9%. Số này tính trên cả phiên không đủ khoảng R-R để kết luận.
- `sensor/AfibFeatureExtractor.kt` & `ml/AfibRhythmClassifier.kt` — trích xuất 12 đặc trưng R-R (parity 100% với `afib_features.py`) và chạy `afib_rr.tflite` ở ngưỡng `0.35f`. Phiên đo dùng `extractFeaturesWithoutEctopy`: bỏ khoảng R-R kề nhịp S/V/F; nếu còn dưới 15 khoảng thì chỉ bỏ V/F; vẫn thiếu thì không kết luận về rung nhĩ.
- `sensor/SessionDecisionEngine.kt` — engine quyết định kết quả phiên 30 s thuần Kotlin (dưới 10 s sóng sạch hoặc dưới 5 nhịp thì "Tín hiệu kém"; có kết luận thì độ tin cậy **Cao** khi ≥ 25 s sóng sạch, ngược lại **Thấp** (`isLowConfidence`, gửi sang điện thoại là `lowConfidence`, **không hiện trên đồng hồ**). Không chấm trên sóng thô: điện lưới 1-3 mV từng bị tính là cử động nên phiên đủ sóng sạch vẫn bị ghi "Thấp" (`isPoorSignal`, kèm lời khuyên theo loại nhiễu), còn model lỗi hoặc ≥ 50% nhịp Q thì "Không thể kết luận"; cả hai đều là `aamiClass = "I"`; xử lý model lỗi, rung nhĩ, AAMI V/Q, HR < 50 / > 100 BPM, N; nhịp V lẻ vẫn được nêu trong kết quả N). **Nhịp S và F không bao giờ thành kết luận** (model chưa đủ chính xác), chỉ còn trong số đếm gửi sang điện thoại; điện thoại chỉ tô và liệt kê nhịp V (`reportedAbnormalBeats()`), S và F gộp thành dòng "Nhịp khác (tham khảo)". Mất tiếp xúc dưới `LEAD_OFF_GRACE_MS` (2 s) thì đồ thị dừng, đoạn hở tính là nhiễu và đo bù; quá thì `abortSession()` báo rồi tự về màn hình đo. Mỗi phiên đo dùng một phiên cảm biến ECG on-demand mới, bật khi bấm nút. Màn hình đầu chỉ có nút "ĐO ECG": cảm biến ECG chỉ bật sau khi bấm (`armMeasurement()`, cờ `isArmed`), chờ chạm phím tối đa `ARM_TIMEOUT_MS` (30 s); về màn hình đầu là cảm biến tắt. Biết chắc 30 s không đủ sóng sạch thì báo đo thêm ngay (rung, `needsExtension`); nhấc tay sau ≥ 20 s thì kết thúc và phân tích phần đã đo (`finishesOnLiftOff`), không hủy phiên.
- `ml/TfliteEcgClassifier.kt` & `ml/OtaModelManager.kt` — suy luận đơn nhịp `classifySingleBeat()` (`[1,200,1] -> [1,5]`), quản lý nạp/kiểm tra SHA-256/hot-swap model OTA tối đa 2 MB. Đang đo hoặc đang phân tích thì từ chối đổi model (`mayChangeModel`); đổi xong thì cảm biến của chế độ cũ phải tắt.
- `sync/WatchTransportBridge.kt` — Wearable Data Layer + Bluetooth RFCOMM (chỉ kết nối mã hóa với thiết bị đã ghép đôi) + Wi-Fi LAN bridge (chỉ bật trong debug). Gửi phiên chờ theo lô 10, gửi lô tiếp sau khi có ACK.
- `sync/PendingSessionStore.kt` — phiên chưa được điện thoại xác nhận, mỗi phiên một file, tối đa 500. Chỉ xóa khi có `/session_ack`; đầy thì từ chối phiên mới và báo người dùng, **không bao giờ xóa phiên cũ**.
- `sensor/RawSessionRecorder.kt` — **chỉ bản debug** (`FLAG_DEBUGGABLE`): giữ sóng thô 500 Hz từ lúc chạm (NaN = mất tiếp xúc) của 30 phiên gần nhất trong `files/debug_raw/session_<timestamp>.f32` + `.json` (`recordingStartSample`), để phát lại đúng luồng xử lý khi hiệu chỉnh ngưỡng nhiễu. Sóng 120 Hz gửi sang điện thoại đã lọc và lấy 1/3 mẫu nên không đo lại được nhiễu trên 60 Hz. Không gửi đi đâu; lấy bằng `adb exec-out run-as com.example.doan1 cat files/debug_raw/...`.
- `sync/SessionReport.kt` — gói JSON báo cáo phiên (`waveformUnit: "mV"`, làm tròn 3 chữ số, kèm `poorSignal`, `summary`, `advice`, `noise` (ngưỡng, số giây chờ, mức run cơ và trôi nền từng giây); số đoạn sóng nhịp bất thường giảm dần khi sóng phiên dài hơn 30 s, tối đa 30 đoạn) để nằm dưới giới hạn ~100 KB của DataItem.
- `presentation/MainActivity.kt` — Wear Compose UI (`keepsScreenOn` chỉ giữ sáng khi đang đo, có tiếp xúc hoặc chờ chạm phím). Không có chế độ mô phỏng: mọi sóng và chỉ số hiển thị đều lấy từ cảm biến.
- `presentation/WatchDisplayRules.kt` — **mọi chữ trên đồng hồ** (thuần Kotlin, có test): màn hình đo tối đa một câu nhắc ≤ 18 ký tự; màn hình kết quả gồm nhịp tim, một kết luận, tối đa hai ô (`Rung nhĩ`, `Nhịp thất`; nghi rung nhĩ mà không có nhịp thất thì không có ô nào) và một việc nên làm. Phiên không ghi được vào bộ nhớ (`isSaveFailed`) thì thêm dòng "Chưa lưu được". Rung nhĩ chưa đánh giá thì ghi "Chưa rõ", không ghi "Không thấy". Giải thích dài chỉ gửi sang điện thoại. Lời nhắc và lý do dừng phiên trong `MeasurementSessionRules` hiện nguyên văn nên cũng phải ngắn.
- `presentation/FingerGuide.kt` — hoạt hình đồng hồ đeo trên cổ tay (`drawWrist`, để thấy là phải đeo mới đo được) và ngón tay chạm rồi giữ nút Home (`FingerGuideTimeline`), dùng khi chờ chạm phím, mất tiếp xúc và báo dừng phiên; kèm vệt sáng ở mép màn hình cạnh nút thật, đổi bên khi màn hình xoay 180°. `WearWatchAnimation` cùng kiểu vẽ, cho đồng hồ hạ xuống cổ tay, dùng khi dừng đo vì chưa đeo hoặc đeo lỏng.
- `src/debug/.../WatchUiPreviews.kt` (đồng hồ) và `src/debug/.../PhoneUiPreviews.kt` (điện thoại) — xem trước từng màn hình với trạng thái dựng sẵn, chỉ có trong bản debug, mở bằng `PreviewActivity` qua `adb shell am start` (lệnh ghi ở đầu file).
- `assets/` — `ecg_1d_cnn.tflite`, `ecg_tiny_cnn.tflite`, `afib_rr.tflite` (không nén: `noCompress += "tflite"`), `beat_context.bin`.

**Message paths (phone → watch):** `/handshake_request`, `/sync_data_layer`, `/ping_test`, `/disconnect`, `/model_switch`, `/model_transfer_start|chunk|complete`, `/model_reset_default`, `/session_ack`. Không có lệnh đo: chỉ bấm đo trên đồng hồ, điện thoại chỉ nhận kết quả.
**(watch → phone):** `/handshake_ack`, `/watch_status`, `/measurement_state`, `/ecg_session_completed`, `/model_transfer_status`.
Khi thêm path mới, cập nhật **cả hai** phía (`WatchTransportBridge.kt`/`HeartRateSensorManager.kt` và `WearableDataReceiver.kt`).

## 6. Companion App (`mobile_app/`, package `com.example.mobile_app`)

- `MainActivity.kt` — host 3 tab Compose + nhận `extra_session_id` từ notification để mở thẳng `BeatInspectorScreen`, giữ kết nối qua rotation (`isChangingConfigurations`).
- `service/WearableDataReceiver.kt` — singleton (`getInstance(context)`), lắng nghe Data Layer/Bluetooth RFCOMM/debug LAN, đẩy parsing sang `Dispatchers.Default`, đồng bộ qua `sessionsChangedEvent`, gửi model OTA. Lệnh gửi qua MessageClient.
- `service/WatchLinkRules.kt` — "Đã kết nối" chỉ khi đồng hồ vừa gửi tín hiệu sống trong 25 s hoặc còn node kết nối được; DataItem đã lưu từ trước không được tính là đang kết nối. Bấm "Ngắt" thì app không tự nối lại (`mayConnect`) cho tới khi người dùng bấm tìm hoặc kết nối, hoặc app bị tắt hẳn; phiên đo vẫn được nhận.
- `service/LinkSlot.kt` — giữ đúng một đường Bluetooth tới đồng hồ: các lần nối xếp hàng, dùng lại đường đang mở. Trước đây hai lần nối cùng lúc làm app báo "Đã kết nối" nhưng lệnh gửi sang đồng hồ bị mất.
- `service/ModelSwitchRules.kt` — sau lệnh `/model_switch`: chỉ gửi file model khi đồng hồ trả `NEED_OTA`; im lặng quá 5 s thì nhắc mở app trên đồng hồ. Câu trả lời của yêu cầu đã đóng chỉ cập nhật model đang chạy, không mở lại thông báo.
- `service/EcgWearableListenerService.kt` — service nền nhận báo cáo phiên đo, gửi `/session_ack`, bắn notification kèm `extra_session_id`.
- `data/EcgDataModels.kt` — `LiveEcgPacket`, `EcgSessionRecord`, `SessionNoiseReport` (mức nhiễu từng giây đồng hồ đã dùng, để hiệu chỉnh ngưỡng), `AbnormalBeatMarker`, `ModelTransferState`.
- `data/SessionSummary.kt` — `EcgSessionRecord.summary()`: kết luận, một câu giải thích và chỉ những điều đáng chú ý (`highlights`: độ tin cậy thấp, số nhịp thất, chưa đánh giá được rung nhĩ, số giây nhiễu không xét; dòng cuối chỉ hiện khi kết quả đáng chú ý hoặc độ tin cậy thấp). `measuredAtText()` viết lúc đo ("Hôm nay, 19:34"). Trang chủ, lịch sử, báo cáo và thông báo đều dùng chung, không tự ghép chữ. Số liệu model (xác suất, SQI, HRV, đếm nhịp) chỉ nằm trong mục "Chi tiết kỹ thuật" thu gọn của `BeatInspectorScreen`.
- `data/SessionAssessment.kt` — nguồn duy nhất để UI xếp phiên vào bình thường / cần chú ý / không kết luận và trạng thái rung nhĩ. `afibValid = false` nghĩa là **chưa đánh giá**, không phải "không có rung nhĩ". `isPoorSignal` tách "Tín hiệu kém, cần đo lại" khỏi "Không thể kết luận"; lời giải thích của đồng hồ nằm ở `resultSummary`/`resultAdvice`.
- `data/EcgStorageManager.kt` — lưu metadata JSON (`ecg_sessions.json`) bằng atomic write + `fd.sync()` và tách `fullWaveform` ra file nhị phân `waveforms/<id>.bin` (Float32 LE), giữ tối đa `MAX_SESSIONS` = 600 phiên (đủ cho 500 phiên có thể còn chờ trên đồng hồ). Kho đầy mà phiên gửi tới cũ hơn mọi phiên đang giữ thì trả `FAILED`, **không ACK**, để đồng hồ giữ bản gốc.
- `EcgStorageManager.loadRecentSessions` đọc vài phiên đầu file để trang chủ hiện ngay, sau đó mới `loadSessions()`; lịch sử chỉ hiện khi đã đọc đủ (`isHistoryLoaded`).
- Màu và biểu tượng: nút chính màu cam `ecgCoral` với chữ `OnCoral`; biểu tượng là file `res/drawable/ic_*.xml` vẽ qua `AppIcon`, không dùng emoji. Logo (`ic_launcher_*`) giống nhau ở hai app; sửa hình thì phải xuất lại cả các file `mipmap-*/*.webp` cho máy Android cũ.
- `ui/screens/` — `LiveMonitorScreen`, `RealtimeRollingEcgMonitor`, `BeatInspectorScreen`, `HistoryAnalyticsScreen`, `ReportsAndSettingsScreen`, `DevicePairingSheet`, `ModelManagementSheet`.

## 7. Build Android

- Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml` (AGP 9.4, Kotlin 2.2.10, LiteRT 2.2.0, compileSdk/targetSdk 37, Java 11).
- Modules: `:wear_os` (minSdk 30), `:mobile_app` (minSdk 24). Cả hai dùng `applicationId = "com.example.doan1"` (bắt buộc trùng để Wearable Data Layer ghép cặp) và phải ký cùng một khóa.
- Ký bản release: tạo `keystore.properties` ở thư mục gốc (đã `.gitignore`) với `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Không có file này thì bản release ký bằng khóa debug, chỉ để cài thử.
- `wear_os` cần `wear_os/libs/samsung-health-sensor-api-1.4.1.aar` (không có trong repo).

```bash
./gradlew :wear_os:assembleDebug
./gradlew :mobile_app:assembleDebug
./gradlew :wear_os:lintDebug :mobile_app:lintDebug
adb pair <IP_WATCH>:<PORT> && adb connect <IP_WATCH>:<PORT>
./gradlew :wear_os:installDebug
```

## 8. Quy ước & Git

- Bật hooks: `git config core.hooksPath .githooks`.
- `commit-msg`: Conventional Commits — `feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert` (+ `(scope)` tùy chọn).
- `pre-commit`: kiểm tra cú pháp Python, chạy `test_filter.py` + `test_device_rules.py` khi sửa `ai_pipeline/*.py`, các file Kotlin phải khớp Python (`EcgSignalProcessor`, `SessionWaveformCleaner`, `SessionRhythm`, `AfibFeatureExtractor`, `BeatContextFeatures`, `BeatDecisionRules`) hoặc file model, và chặn `.tflite` > 2 MB.
- CI (`.github/workflows/ci.yml`): test Python; test, lint và build `:mobile_app`. `:wear_os` không chạy được trên CI vì thiếu `.aar` của Samsung, nên phải chạy `:wear_os:testDebugUnitTest :wear_os:lintDebug` ở máy trước khi merge.
- Comment, log và chuỗi UI chủ yếu viết **tiếng Việt** — giữ nguyên phong cách này.
- Script Python luôn `sys.stdout.reconfigure(encoding='utf-8')` để in tiếng Việt trên Windows.
- Không commit dataset CSV / file `.dat .hea .atr` / `local.properties` / `keystore.properties` / `backup_*/`.

## 9. Tự động hóa cho Agent

### Skills (`.agents/skills/`)

Tất cả các skill đều có YAML frontmatter chuẩn (`name`, `description`) và hướng dẫn thực thi chi tiết:

| Skill | Đường dẫn | Mục đích | Input chính | Output |
|---|---|---|---|---|
| `filter-ecg` | `.agents/skills/filter-ecg/SKILL.md` | Lọc Notch 50 Hz + Butterworth Bandpass 0.5–45 Hz tại 360 Hz, đối chiếu hệ số với `EcgSignalProcessor.kt` | `raw_signal`, `sampling_rate=360`, `lowcut=0.5`, `highcut=45.0` | `filtered_signal` |
| `segment-rpeak` | `.agents/skills/segment-rpeak/SKILL.md` | Dò đỉnh R và cắt nhịp cố định 200 điểm `[R-90, R+110)`, chuẩn hóa Min-Max `[0, 1]` | `clean_signal`, `sampling_rate=360`, `window_size=200`, `pre_r=90` | `segments (N, 200)` |
| `train-1dcnn` | `.agents/skills/train-1dcnn/SKILL.md` | Xây & huấn luyện 1D-CNN 5 lớp AAMI (Inter-patient / Intra-patient) | `dataset_path`, `mode="inter-patient"`, `epochs=10` | `.keras`, `.tflite`, `oof_*.npz`, báo cáo 5-fold |
| `export-tflite` | `.agents/skills/export-tflite/SKILL.md` | Chuyển Keras → `.tflite` (`DEFAULT`/`FLOAT16`/`INT8`) và đồng bộ vào `wear_os` + `mobile_app` | `keras_model_path`, `output_tflite_paths`, `quantization`, `calibration_csv` | `file_size_kb`, `is_success` |
| `adb-benchmark` | `.agents/skills/adb-benchmark/SKILL.md` | Đo latency/RAM thực tế trên Galaxy Watch 7 qua ADB Wireless bằng `benchmark_model` | `device_ip`, `tflite_path`, `num_iterations=100` | `avg_latency_ms` (< 15 ms), `peak_memory_mb` |

### Hooks agent (`.gemini/hooks/hooks.json`)

- `validate-tflite-size-budget` (pre-file-edit trên `wear_os/src/main/assets/*.tflite`) → `python .gemini/hooks/validate_tflite_budget.py` (≤ 2048 KB).
- `check-ecg-privacy-leak` (pre-commit) → `python .gemini/hooks/sanitize_ecg_logs.py` (quét các file staged để chặn dữ liệu sinh trắc học hoặc ID bệnh nhân bị hardcode).

### MCP (`.mcp/server_config.json`)

- `adb-wearos`: `@modelcontextprotocol/server-adb` (dùng biến môi trường `${ANDROID_HOME}`).
- `project-filesystem`: `@modelcontextprotocol/server-filesystem` cho `./wear_os/src/main/assets`, `./mobile_app/src/main/assets/models`, và `./ai_pipeline`.
