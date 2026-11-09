# Kế Hoạch Triển Khai Tính Năng Ghi Nhận Triệu Chứng (Symptom Logging) Chuẩn Samsung Health Monitor

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Bổ sung tính năng ghi nhận triệu chứng cơ thể sau khi đo ECG 30s trực tiếp trên Galaxy Watch 7 (chọn đa mục: Đánh trống ngực, Mệt mỏi, Chóng mặt, Khó thở, Tức ngực, Không có triệu chứng), tự động đồng bộ sang điện thoại và hiển thị huy hiệu triệu chứng kèm khuyến cáo an toàn trong giao diện One UI.

**Architecture:**
- Phía Wear OS: Mở rộng `EcgSessionResultScreen` với khối chọn triệu chứng đa mục dạng chip bấm trực quan tối ưu cho mặt tròn đồng hồ; khi người dùng chọn xong, gửi gói tin cập nhật triệu chứng `/update_symptoms` hoặc kèm sẵn trong `/ecg_session_completed` qua Wearable Data Layer (`MessageClient` & `DataClient`).
- Data Model & Storage: Bổ sung trường `symptoms: List<String>` vào `EcgSessionRecord` trong cả 2 module, cập nhật serializer/deserializer JSON trong `EcgStorageManager` và các receiver.
- Phía Mobile App UI: Hiển thị các chip triệu chứng dạng huy hiệu One UI trong thẻ phiên gần nhất (`LiveMonitorScreen`), chi tiết nhịp (`BeatInspectorScreen`) và danh sách lịch sử (`HistoryAnalyticsScreen`), kèm cảnh báo y tế đặc biệt khi có triệu chứng đau ngực/khó thở kết hợp với loạn nhịp thất hoặc rung nhĩ.

**Tech Stack:**
- Kotlin, Jetpack Compose for Wear OS & Mobile One UI, Google Play Services Wearable API, JSON persistence.

**Spec:** Quy chuẩn thiết kế trải nghiệm Samsung Health Monitor ECG trên Galaxy Watch 7 và quy định y tế tại `GEMINI.md`.

## Global Constraints
- `applicationId`: Cả hai module luôn giữ nguyên `com.example.doan1`.
- Không khẳng định chẩn đoán y khoa tuyệt đối; luôn ghi rõ triệu chứng do người dùng tự báo cáo và mang tính tham khảo lâm sàng.
- Giữ logic chọn triệu chứng trực quan: Chọn "Không có triệu chứng" sẽ tự động xóa các triệu chứng khác; chọn bất kỳ triệu chứng nào khác sẽ tự động bỏ chọn "Không có triệu chứng".
- Đảm bảo tương thích ngược: Các bản ghi cũ không có trường `symptoms` vẫn nạp bình thường và nhận giá trị mặc định là danh sách rỗng `emptyList()`.

## Review Focus
1. **Tương thích ngược dữ liệu (Backward compatibility):** Các phiên đo đã lưu trước đó trong `ecg_sessions.json` không có trường `"symptoms"` không được gây crash khi parse.
2. **Trải nghiệm chọn trên màn hình tròn Wear OS:** Các chip chọn triệu chứng phải cuộn được dễ dàng, khoảng cách bấm đủ lớn cho ngón tay, trạng thái đã chọn (Active/Inactive) phân biệt màu rõ ràng.
3. **Đồng bộ thời gian thực (Out-of-order updates):** Nếu điện thoại đã nhận phiên đo trước, khi đồng hồ gửi tiếp gói tin `/update_symptoms`, điện thoại phải cập nhật đúng session theo `sessionId` và lưu lại vào đĩa.
4. **Cảnh báo an toàn y tế kết hợp:** Khi triệu chứng có "Tức ngực" hoặc "Khó thở" đi kèm với nhịp AAMI nhóm `V` hoặc `AFib`, phải kích hoạt cảnh báo lưu ý cấp tính trên giao diện điện thoại.
5. **Chống duplicate khi flush offline:** Triệu chứng phải được lưu cùng hàng đợi offline trên đồng hồ nếu điện thoại tạm thời mất kết nối.

---

### Task 1: Cập Nhật Data Models & Lưu Trữ Trên Cả Hai Module

**Files:**
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/data/EcgDataModels.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/data/EcgStorageManager.kt`
- Test: `mobile_app/src/test/java/com/example/mobile_app/data/EcgDataModelsTest.kt`

**Interfaces:**
- Consumes: `EcgSessionRecord`, `EcgStorageManager`
- Produces: `EcgSessionRecord.symptoms: List<String>`, JSON serialization `symptoms`

- [ ] **Step 1: Viết unit test xác thực tương thích ngược và serialize triệu chứng**
  - Viết test trong `EcgDataModelsTest.kt`:
    1. Parse JSON cũ không có `"symptoms"` $\to$ `symptoms` là `emptyList()`.
    2. Parse JSON mới có `"symptoms": ["Mệt mỏi", "Đánh trống ngực"]` $\to$ `symptoms` chứa đúng 2 phần tử.
    3. `sessionRecordToJson` ghi đúng mảng `"symptoms"`.

- [ ] **Step 2: Chạy test để xác nhận test chạy**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest --tests com.example.mobile_app.data.EcgDataModelsTest`

- [ ] **Step 3: Cập nhật `EcgDataModels.kt` trong `mobile_app`**
  - Thêm `val symptoms: List<String> = emptyList()` vào `EcgSessionRecord`.

- [ ] **Step 4: Cập nhật `EcgStorageManager.kt` trong `mobile_app`**
  - Trong `sessionRecordToJson`: thêm `put("symptoms", JSONArray(record.symptoms))`.
  - Trong `parseSessionRecord`: đọc `json.optJSONArray("symptoms")`, trích xuất thành `List<String>`.

- [ ] **Step 5: Cập nhật `HeartRateSensorManager.kt` trong `wear_os`**
  - Bổ sung `val sessionSymptoms = mutableListOf<String>()`.
  - Thêm hàm `fun updateSessionSymptoms(sessionId: String, symptoms: List<String>)`.
  - Thêm trường `"symptoms"` trong JSON của hàm `sendSessionCompletedToPhone`.

- [ ] **Step 6: Chạy lại test suite để kiểm tra tính toàn vẹn**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest`

- [ ] **Step 7: Commit Task 1**
  ```bash
  git add wear_os/ mobile_app/
  git commit -m "feat(data): them truong symptoms vao EcgSessionRecord va dong bo hoa luu tru"
  ```

---

### Task 2: Giao Diện Chọn Triệu Chứng Chuẩn Samsung Health Monitor Trên Galaxy Watch 7

**Files:**
- Modify: `wear_os/src/main/java/com/example/doan1/presentation/MainActivity.kt`
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt`

**Interfaces:**
- Consumes: `HeartRateSensorManager.updateSessionSymptoms`
- Produces: Composable `SymptomSelectorBlock`, chip tương tác đa mục

- [ ] **Step 1: Thêm danh sách triệu chứng chuẩn y tế trong `MainActivity.kt`**
  - Danh sách 6 triệu chứng chuẩn:
    - `"Không có triệu chứng"`
    - `"Đánh trống ngực"`
    - `"Mệt mỏi"`
    - `"Chóng mặt"`
    - `"Khó thở"`
    - `"Tức ngực"`

- [ ] **Step 2: Xây dựng Composable `SymptomSelectorSection` trong `EcgSessionResultScreen`**
  - Hiển thị tiêu đề nhỏ: *"Cảm giác của bạn lúc này:"*
  - Danh sách chip chọn nhanh với logic tương tác:
    - Nếu bấm *"Không có triệu chứng"*: xóa toàn bộ các triệu chứng khác, chỉ giữ mục này.
    - Nếu bấm một triệu chứng cụ thể: tự động bỏ chọn *"Không có triệu chứng"* và toggle trạng thái triệu chứng đó.
  - Màu sắc: Chip được chọn hiển thị nền `VitalCyan` (chữ đen, đậm), chip chưa chọn hiển thị nền xám đen `0xFF1E2638` (chữ xám nhạt).
  - Khi người dùng thay đổi lựa chọn, tự động gọi `currentSensorManager.updateSessionSymptoms(currentSessionId, selectedSymptoms)`.

- [ ] **Step 3: Xử lý truyền thông điệp cập nhật `/update_symptoms` qua Wearable Data Layer**
  - Trong `HeartRateSensorManager.kt`: hàm `updateSessionSymptoms` đóng gói `{ "sessionId": sessionId, "symptoms": [...] }` gửi qua `MessageClient.sendMessage("/update_symptoms")` và cập nhật lại cache offline.

- [ ] **Step 4: Biên dịch và chạy unit test cho module Wear OS**
  - Chạy `./gradlew :wear_os:testDebugUnitTest :wear_os:assembleDebug`

- [ ] **Step 5: Commit Task 2**
  ```bash
  git add wear_os/
  git commit -m "feat(wear): bo sung giao dien chon trieu chung da muc chuan Samsung Health Monitor tren dong ho"
  ```

---

### Task 3: Tiếp Nhận & Hiển Thị Huy Hiệu Triệu Chứng Kèm Cảnh Báo Trên Điện Thoại

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/service/WearableDataReceiver.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/service/EcgWearableListenerService.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/LiveMonitorScreen.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/HistoryAnalyticsScreen.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/BeatInspectorScreen.kt`

**Interfaces:**
- Consumes: `/update_symptoms` message, `EcgSessionRecord.symptoms`
- Produces: UI component `SymptomBadgesRow`, cảnh báo y tế tức ngực/khó thở

- [ ] **Step 1: Xử lý thông điệp `/update_symptoms` trong `WearableDataReceiver.kt` và `EcgWearableListenerService.kt`**
  - Khi nhận thông điệp path `/update_symptoms`:
    - Đọc `sessionId` và mảng `symptoms`.
    - Tìm session tương ứng trong danh sách lịch sử, cập nhật trường `symptoms`.
    - Lưu lại danh sách cập nhật vào đĩa qua `EcgStorageManager`.

- [ ] **Step 2: Xây dựng Composable `SymptomBadgesRow` hiển thị các huy hiệu triệu chứng**
  - Hiển thị các tag bo tròn xinh xắn chuẩn One UI:
    - Nếu không có triệu chứng: tag xanh lá mờ *"✓ Không có triệu chứng"*.
    - Nếu có triệu chứng thông thường: tag màu xanh cyan nhạt (ví dụ *"Mệt mỏi"*, *"Đánh trống ngực"*).
    - Nếu có triệu chứng tức ngực hoặc khó thở: tag cảnh báo màu cam đỏ (ví dụ *"⚠️ Tức ngực"*, *"⚠️ Khó thở"*).

- [ ] **Step 3: Tích hợp `SymptomBadgesRow` vào các màn hình điện thoại**
  - Trong `LiveMonitorScreen.kt` (thẻ kết quả phiên gần nhất): Hiển thị huy hiệu triệu chứng ngay dưới kết luận chẩn đoán.
  - Trong `HistoryAnalyticsScreen.kt` (từng thẻ phiên đo trong danh sách lịch sử): Hiển thị tóm tắt triệu chứng.
  - Trong `BeatInspectorScreen.kt`: Hiển thị chi tiết triệu chứng kèm cảnh báo y tế nổi bật nếu có đau ngực/khó thở.

- [ ] **Step 4: Biên dịch và chạy unit test cho module Mobile App**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest :mobile_app:assembleDebug`

- [ ] **Step 5: Commit Task 3**
  ```bash
  git add mobile_app/
  git commit -m "feat(mobile): tiep nhan va hien thi huy hieu trieu chung kem canh bao y te tren dien thoai"
  ```

---

### Task 4: Kiểm Thử Tích Hợp Toàn Bộ & Xác Thực Hệ Thống

**Files:**
- Toàn bộ repository

- [ ] **Step 1: Chạy toàn bộ test suite của cả 2 module**
  - Chạy `./gradlew :wear_os:testDebugUnitTest :mobile_app:testDebugUnitTest`

- [ ] **Step 2: Biên dịch cả hai APK Debug**
  - Chạy `./gradlew :wear_os:assembleDebug :mobile_app:assembleDebug`

- [ ] **Step 3: Commit và đóng gói tài liệu**
  ```bash
  git commit --allow-empty -m "chore(release): hoan thanh tich hop tinh nang ghi nhan trieu chung sau do"
  ```
