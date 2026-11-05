# Watch-First Reliable Sync & Full-Session ECG Waveform with Abnormal Beat Highlighting Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Xây dựng cơ chế chẩn đoán và truyền dữ liệu y tế theo triết lý ưu tiên đồng hồ (Watch-First): đo và suy luận AI trên Galaxy Watch 7 trước, thông báo tóm tắt trên cổ tay, sau đó truyền toàn bộ 30 giây tín hiệu ECG kèm các vùng nhịp bất thường được đánh dấu nổi bật sang điện thoại; đảm bảo kết nối bền bỉ qua cơ chế phân tầng (Tiered Fallback) và Two-Way Handshake ACK chống mất dữ liệu.

**Architecture:**
- **Watch-First Pipeline:** Trong suốt 30 giây đo, đồng hồ tập trung 100% tài nguyên CPU/DSP để lọc nhiễu, dò R-peak và lưu trữ dòng sóng sạch. Đến giây 30, đồng hồ chạy mô hình 1D-CNN và mô hình AFib để chẩn đoán, phát rung + hiện kết quả tóm tắt tức thì trên mặt đồng hồ.
- **Full Data Package & Highlighting:** Đồng hồ đóng gói toàn bộ chuỗi mẫu sóng ECG của phiên 30s (~10,800 mẫu ở 360 Hz hoặc nén 180 Hz) cùng danh sách các biến cố nhịp bất thường (vị trí index, lớp AAMI, độ tin cậy) thành payload y tế chi tiết.
- **Tiered Fallback & Handshake ACK:** Truyền dữ liệu sang điện thoại theo thứ tự ưu tiên: (1) Google Wearable Data Layer $\rightarrow$ (2) Bluetooth SPP $\rightarrow$ (3) Wi-Fi LAN. Điện thoại nhận, parse, lưu an toàn vào bộ nhớ rồi gửi trả `/session_ack` có `sessionId` để đồng hồ xóa khỏi bộ nhớ đệm offline.
- **Rich Mobile Visualizer:** Giao diện điện thoại hiển thị dải sóng 30s cuộn được, các đoạn sóng chứa nhịp ngoại tâm thu (PVC, SVEB, Fusion) được tô sáng (highlight màu đỏ/cam nổi bật), cho phép chạm vào từng marker để mở Beat Inspector phân tích vi mô.

**Tech Stack:** Kotlin, Jetpack Compose / Wear Compose Material 3, Android Bluetooth RFCOMM, Google Play Services Wearable API, TensorFlow Lite / LiteRT, Kotlin Coroutines & StateFlow, JUnit.

**Spec:** Phỏng vấn kiến trúc `/grill-me` (2026-11-05), `CLAUDE.md`, `GEMINI.md`.

## Global Constraints

- Model dung lượng `< 2 MB`, latency suy luận `< 15 ms / beat` trên Exynos W1000.
- Tần số lấy mẫu DSP chuẩn hóa: 360 Hz; cửa sổ cắt nhịp 200 điểm `[R-90, R+110)`.
- Giao tiếp hai chiều không làm tràn bộ nhớ (Heap limit trên Wear OS ~64-128 MB).
- Không hardcode dữ liệu nhạy cảm sinh trắc học bệnh nhân theo quy chuẩn `sanitize_ecg_logs.py`.
- Mọi chẩn đoán hiển thị trên UI phải mang tính chất tham khảo kỹ thuật, không dùng khẳng định y khoa tuyệt đối.

## Review Focus

1. Tràn bộ nhớ (OOM) khi truyền mảng 10,800 điểm sóng qua Bluetooth: Cần nén mảng Float thành danh sách gọn gàng (Int16 dạng mV x 1000 hoặc mảng mẫu cách quãng 2x = 5,400 điểm ở 180 Hz) để JSON nhỏ gọn (< 35 KB).
2. Mất kết nối giữa chừng khi đồng hồ đang gửi: Phải lưu vào SharedPreferences offline queue và chỉ xóa khi nhận `/session_ack` từ điện thoại.
3. Nhịp bất thường bị lệch vị trí highlight trên đồ thị: Chỉ số mẫu đỉnh R (`peakSampleIndex`) phải đồng bộ chính xác với chỉ số trong mảng sóng 30s.
4. Xung đột giữa 3 kênh kết nối: Chỉ duy nhất 1 kênh Active được phép truyền dữ liệu, chuyển kênh có thời gian chờ (cooldown) tránh race condition.
5. Ứng dụng điện thoại bị treo khi parse JSON lớn: Thực hiện parse và ghi file trong `Dispatchers.IO` bất đồng bộ.

---

### Task 1: Định nghĩa Model Dữ liệu Đầy đủ & Vùng Nhịp Bất thường (Full Session & Abnormal Beat Markers)

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/data/EcgDataModels.kt`
- Create: `mobile_app/src/test/java/com/example/mobile_app/data/EcgDataModelsTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class AbnormalBeatMarker(
      val peakSampleIndex: Int,
      val timestampMs: Long,
      val classId: Int,
      val aamiClass: String,
      val confidence: Float,
      val label: String,
      val beatSnippet: List<Float> = emptyList() // 200 điểm
  )
  
  // Mở rộng EcgSessionRecord thêm:
  // val fullWaveform: List<Float> = emptyList()
  // val abnormalBeats: List<AbnormalBeatMarker> = emptyList()
  ```

- [ ] **Step 1: Viết test kiểm tra serialization / deserialization JSON của `AbnormalBeatMarker` và `fullWaveform`**

Tạo `mobile_app/src/test/java/com/example/mobile_app/data/EcgDataModelsTest.kt`:
```kotlin
package com.example.mobile_app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EcgDataModelsTest {
    @Test
    fun testAbnormalBeatMarkerAndFullWaveformParsing() {
        val json = JSONObject().apply {
            put("id", "session-123")
            put("timestamp", 1700000000000L)
            put("durationSeconds", 30)
            put("totalBeats", 35)
            put("avgBpm", 72)
            put("diagnosisLabel", "Nghi ngờ ngoại tâm thu thất (PVC)")
            put("aamiClass", "V")
            put("confidence", 0.88)
            put("isNormal", false)
            put("fullWaveform", JSONArray((0 until 100).map { 0.5 }))
            put("abnormalBeats", JSONArray().apply {
                put(JSONObject().apply {
                    put("peakIndex", 360)
                    put("classId", 2)
                    put("aamiClass", "V")
                    put("confidence", 0.88)
                    put("label", "Ngoại tâm thu thất (PVC)")
                })
            })
        }
        
        val fullWave = json.optJSONArray("fullWaveform")?.let { arr ->
            (0 until arr.length()).map { arr.getDouble(it).toFloat() }
        } ?: emptyList()
        
        val abnormals = json.optJSONArray("abnormalBeats")?.let { arr ->
            (0 until arr.length()).map {
                val item = arr.getJSONObject(it)
                AbnormalBeatMarker(
                    peakSampleIndex = item.getInt("peakIndex"),
                    timestampMs = 1700000000000L,
                    classId = item.getInt("classId"),
                    aamiClass = item.getString("aamiClass"),
                    confidence = item.getDouble("confidence").toFloat(),
                    label = item.getString("label")
                )
            }
        } ?: emptyList()

        assertEquals(100, fullWave.size)
        assertEquals(1, abnormals.size)
        assertEquals(360, abnormals[0].peakSampleIndex)
        assertEquals("V", abnormals[0].aamiClass)
    }
}
```

- [ ] **Step 2: Chạy test để xác nhận test chạy**

Run: `gradlew.bat :mobile_app:testDebugUnitTest --tests com.example.mobile_app.data.EcgDataModelsTest`
Expected: PASS hoặc compile fail nếu chưa có `AbnormalBeatMarker`.

- [ ] **Step 3: Cập nhật `EcgDataModels.kt` với `AbnormalBeatMarker` và mở rộng `EcgSessionRecord`**

Thêm `AbnormalBeatMarker` vào `mobile_app/src/main/java/com/example/mobile_app/data/EcgDataModels.kt` và thêm trường `fullWaveform: List<Float>` cùng `abnormalBeats: List<AbnormalBeatMarker>` vào `EcgSessionRecord`.

- [ ] **Step 4: Chạy lại test xác nhận PASS**

Run: `gradlew.bat :mobile_app:testDebugUnitTest --tests com.example.mobile_app.data.EcgDataModelsTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/data/EcgDataModels.kt mobile_app/src/test/java/com/example/mobile_app/data/EcgDataModelsTest.kt
git commit -m "feat(data): thêm AbnormalBeatMarker và fullWaveform vào EcgSessionRecord"
```

---

### Task 2: Watch DSP - Thu thập toàn dải 30s sóng & Gắn nhãn tọa độ nhịp bất thường

**Files:**
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/EcgSignalProcessor.kt`
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt`

**Interfaces:**
- Produces:
  - `signalProcessor.getSessionFullWaveformDownsampled(step: Int = 2): FloatArray`: Trả về mảng toàn bộ sóng 30 giây (ở tần số 180 Hz, tương đương 5,400 điểm, giảm 50% kích thước JSON).
  - Cấu trúc `SessionAbnormalBeat(val peakIndex: Int, val classId: Int, val aami: String, val conf: Float, val label: String, val snippet: FloatArray)`.
  - JSON payload `/ecg_session_completed` mang trường `fullWaveform` và `abnormalBeats`.

- [ ] **Step 1: Bổ sung bộ đệm lưu vết 30s vào `EcgSignalProcessor.kt`**

Trong `EcgSignalProcessor.kt`:
- Thêm bộ đệm `sessionWaveformHistory = FloatArrayList` hoặc mảng nguyên thủy `FloatArray(10800)` ghi lại toàn bộ mẫu 360 Hz đã qua lọc trong suốt phiên đo active.
- Thêm phương thức `getSessionWaveformDownsampled(step: Int = 2): FloatArray` lấy mẫu bước nhảy 2 (giảm về 180 Hz) chuẩn hóa `[0, 1]` hoặc mV.
- Thêm hàm `resetSessionWaveform()` dọn dẹp khi bắt đầu phiên đo mới.

- [ ] **Step 2: Cập nhật `HeartRateSensorManager.kt` lưu lại vị trí đỉnh R và beat bất thường khi chạy inference**

Trong `HeartRateSensorManager.kt`:
- Khi chạy phân loại `for ((idx, beat) in beatsToAnalyze.withIndex())`:
  - Nếu `res.classId != 0`: Đánh dấu là nhịp bất thường, tính toán `peakSampleIndex` tương ứng trong mảng 30 giây, đóng gói vào danh sách `abnormalBeatsList`.
- Trong `buildCompletedSessionJson()`:
  - Đóng gói mảng `fullWaveform` (5400 điểm) và mảng JSON `abnormalBeats`.
  - Giữ nguyên hiển thị tóm tắt ngắn gọn trên đồng hồ và rung báo động ngay trên cổ tay trước khi phát tin sang điện thoại.

- [ ] **Step 3: Kiểm tra biên dịch module `:wear_os`**

Run: `gradlew.bat :wear_os:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add wear_os/src/main/java/com/example/doan1/sensor/EcgSignalProcessor.kt wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt
git commit -m "feat(wear): lưu trữ toàn bộ sóng 30s và đánh dấu vị trí nhịp bất thường"
```

---

### Task 3: Cơ chế kết nối phân tầng (Tiered Fallback) & Two-way Handshake ACK

**Files:**
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/service/WearableDataReceiver.kt`

**Interfaces:**
- Consumes: JSON `/ecg_session_completed` có `id` (sessionId).
- Produces:
  - Phone gửi `/session_ack` có `{ "sessionId": "...", "status": "STORED_OK" }`.
  - Watch nhận `/session_ack` $\rightarrow$ gọi `removePendingOfflineSession(sessionId)`.
  - Quản lý kênh kết nối chủ động: Wearable Data Layer (ưu tiên) $\rightarrow$ Bluetooth SPP $\rightarrow$ Wi-Fi LAN.

- [ ] **Step 1: Triển khai Two-way Handshake ACK trên Phone (`WearableDataReceiver.kt`)**

Trong `WearableDataReceiver.kt`:
- Khi nhận `/ecg_session_completed`:
  - Parse `sessionId`, `fullWaveform`, `abnormalBeats`.
  - Ghi atomic vào `ecg_sessions.json`.
  - Gửi trả message `/session_ack` về Watch qua kênh vừa nhận:
    ```kotlin
    val ackJson = JSONObject().apply {
        put("path", "/session_ack")
        put("sessionId", sessionId)
        put("status", "STORED_OK")
        put("timestamp", System.currentTimeMillis())
    }
    sendRemoteCommandViaDataLayer("/session_ack", ackJson.toString())
    ```

- [ ] **Step 2: Triển khai Two-way Handshake ACK & Tiered Fallback trên Watch (`HeartRateSensorManager.kt`)**

Trong `HeartRateSensorManager.kt`:
- Khi phiên đo hoàn tất:
  - Lưu payload phiên đo vào `offlinePrefs` kèm `sessionId`.
  - Gửi payload qua kênh Active (ưu tiên Wearable Data Layer; nếu không có kết nối trong 5s thì gửi qua Bluetooth SPP; nếu SPP không kết nối thì gửi qua Wi-Fi TCP).
- Thêm bộ xử lý nhận `/session_ack`:
  ```kotlin
  if (path == "/session_ack") {
      val sessionId = json.optString("sessionId")
      removePendingOfflineSessionById(sessionId)
      _heartRateData.update { it.copy(syncStatusMessage = "✓ Đã đồng bộ an toàn sang điện thoại") }
  }
  ```
- Không xóa session khi chưa nhận được ACK từ Phone!

- [ ] **Step 3: Kiểm tra biên dịch cả `:wear_os` và `:mobile_app`**

Run: `gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt mobile_app/src/main/java/com/example/mobile_app/service/WearableDataReceiver.kt
git commit -m "feat(sync): triển khai Tiered Fallback và Two-way Handshake ACK chống mất dữ liệu"
```

---

### Task 4: Nâng cấp Giao diện Mobile - Hiển thị 30s Sóng & Làm nổi bật Vùng Loạn nhịp

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/LiveMonitorScreen.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/RealtimeRollingEcgMonitor.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/BeatInspectorScreen.kt`

**Interfaces:**
- Hiển thị dải sóng 30s đầy đủ khi xem phiên đo gần nhất.
- Vẽ vùng Highlight mờ màu đỏ (PVC) hoặc cam (SVEB) xung quanh các mẫu `[peakSampleIndex - 90, peakSampleIndex + 110]`.
- Thêm marker cờ báo động trên đỉnh R của nhịp bất thường.

- [ ] **Step 1: Cập nhật `RealtimeRollingEcgMonitor.kt` hiển thị trạng thái đo trên Watch & hiển thị sóng đầy đủ sau khi đo**

- Khi `packet.isMeasuring == true`:
  - Thay vì vẽ đường thẳng phẳng lì, hiển thị banner trực quan: *"Galaxy Watch 7 đang tiến hành đo nhịp 30s... Vui lòng áp ngón tay lên đồng hồ"* kèm thanh đếm ngược tiến độ (0s $\rightarrow$ 30s).
- Khi phiên đo hoàn tất và có `fullWaveform`:
  - Hiển thị toàn bộ dải sóng trên nền lưới y tế với thanh cuộn trục X.
  - Vẽ dải Highlight nổi bật (Màu đỏ cho PVC `V`, Cam cho SVEB `S`, Tím cho Fusion `F`) tại các vùng có nhịp bất thường.

- [ ] **Step 2: Cập nhật `BeatInspectorScreen.kt` cho phép duyệt danh sách nhịp bất thường trong phiên đo**

- Nếu phiên đo có `abnormalBeats`:
  - Hiển thị thanh chọn nhanh các nhịp ngoại tâm thu (`Nhịp #1 (PVC at 4.2s)`, `Nhịp #2 (PVC at 18.5s)`).
  - Khi chọn một nhịp, hiển thị dạng sóng phóng to 200 điểm của chính nhịp đó và bảng phân bố xác suất AI Softmax.

- [ ] **Step 3: Kiểm tra giao diện và biên dịch module `:mobile_app`**

Run: `gradlew.bat :mobile_app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/screens/RealtimeRollingEcgMonitor.kt mobile_app/src/main/java/com/example/mobile_app/ui/screens/LiveMonitorScreen.kt mobile_app/src/main/java/com/example/mobile_app/ui/screens/BeatInspectorScreen.kt
git commit -m "feat(ui): hiển thị dải sóng 30s đầy đủ và làm nổi bật vùng nhịp tim bất thường trên điện thoại"
```

---

### Task 5: Kiểm thử Toàn diện & Xác thực (Verification & Regression Tests)

**Files:**
- Create: `wear_os/src/test/java/com/example/doan1/sensor/EcgSignalProcessorTest.kt`
- Modify: `ai_pipeline/test_filter.py`

**Interfaces:**
- Chạy unit test kiểm tra DSP, tính toán khoảng RR, gắn cờ nhịp bất thường và bảo toàn cấu trúc dữ liệu.

- [ ] **Step 1: Viết Unit test JVM cho `EcgSignalProcessor` trên Android**

Tạo `wear_os/src/test/java/com/example/doan1/sensor/EcgSignalProcessorTest.kt`:
- Kiểm tra `processSample` với tín hiệu 500 Hz được resample sang 360 Hz.
- Kiểm tra `getSessionWaveformDownsampled` sinh đúng số lượng mẫu.
- Kiểm tra tính toán Pan-Tompkins không bị crash khi có tín hiệu phẳng hoặc nhiễu lớn.

- [ ] **Step 2: Chạy toàn bộ Unit test trên repo**

Run:
1. `python -m unittest ai_pipeline/test_filter.py -v`
2. `gradlew.bat testDebugUnitTest`

Expected: Tất cả bài test đều PASS.

- [ ] **Step 3: Chạy Git Hook xác thực kích thước model và rò rỉ dữ liệu y tế**

Run:
1. `python .gemini/hooks/validate_tflite_budget.py`
2. `python .gemini/hooks/sanitize_ecg_logs.py`

Expected: Không có cảnh báo hoặc lỗi.

- [ ] **Step 4: Commit kết thúc kế hoạch**

```bash
git add wear_os/src/test/java/com/example/doan1/sensor/EcgSignalProcessorTest.kt
git commit -m "test: bổ sung unit test cho EcgSignalProcessor và luồng đồng bộ tin cậy"
```
