# Kế Hoạch Triển Khai Background Sync & Hướng Dẫn Kích Hoạt BioActive Sensor

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Xây dựng cơ chế nhận báo cáo ECG chạy nền (Background `WearableListenerService`) kèm Push Notification trên điện thoại khi app đang đóng, đồng thời bổ sung giao diện hướng dẫn kích hoạt Developer Mode cho Samsung Health Sensor Service trực quan trên cả Galaxy Watch 7 và điện thoại.

**Architecture:**
- Phía Mobile App: Kế thừa `WearableListenerService` của Google Play Services Wearable Data Layer API đăng ký trong `AndroidManifest.xml` để nhận sự kiện DataClient (`/ecg_session_report`) và MessageClient (`/ecg_session_completed`) ở tầng background hệ thống; tự động lưu vào `EcgStorageManager`, gửi lại `/session_ack` và kích hoạt Android System Notification (kèm `PendingIntent` mở thẳng ứng dụng).
- Phía Wear OS: Bắt mã lỗi `HealthTracker.TrackerError.SDK_POLICY_ERROR`, điều hướng người dùng tới màn hình `SamsungDevModeGuideScreen` được thiết kế riêng cho màn hình tròn để mở Developer Mode và cấp quyền cho package `com.example.doan1`.
- Phía Mobile App UI: Bổ sung Card hướng dẫn các bước kích hoạt cảm biến BioActive trên đồng hồ trong màn hình Cài đặt & Kết nối theo chuẩn One UI.

**Tech Stack:**
- Android SDK (API 34/37, minSdk 24/30), Kotlin Coroutines, Jetpack Compose for Wear OS & Mobile One UI, Google Play Services Wearable API, Android NotificationManager & NotificationCompat.

**Spec:** Quy định kiến trúc tại `GEMINI.md` và các khuyến nghị kỹ thuật từ báo cáo code review.

## Global Constraints
- `applicationId`: Cả hai module phải luôn đồng nhất `com.example.doan1`.
- Không sử dụng nhãn chẩn đoán mang tính khẳng định y khoa tuyệt đối khi chưa có kiểm duyệt lâm sàng; luôn kèm hậu tố "(Tham khảo)" hoặc "Sàng lọc kỹ thuật".
- Tương thích Android 13+ (API 33+) với quyền `POST_NOTIFICATIONS`.
- Không làm block luồng Main/UI: Mọi thao tác I/O lưu file và gửi nhận mạng socket/Data Layer phải chạy trên `Dispatchers.IO`.

## Review Focus
1. **Ứng dụng điện thoại bị đóng hoàn toàn (Killed state):** Đồng hồ đo xong gửi `/ecg_session_report` qua DataClient $\to$ Service background phải tự động thức dậy, parse JSON, lưu trữ an toàn và bắn Notification.
2. **Quyền Notification trên Android 13+:** Nếu chưa có quyền `POST_NOTIFICATIONS`, hệ thống vẫn phải lưu được dữ liệu vào file an toàn mà không làm crash service.
3. **Chống trùng lặp dữ liệu:** Nếu app điện thoại đang mở (foreground listener đang chạy) cùng lúc với background service, phải đảm bảo phiên đo chỉ được lưu 1 lần duy nhất (kiểm tra timestamp).
4. **Trải nghiệm mặt đồng hồ tròn Wear OS:** Màn hình hướng dẫn Developer Mode trên đồng hồ phải cuộn được (`verticalScroll`), chữ rõ ràng, nút bấm lớn dễ thao tác bằng ngón tay.
5. **Gửi lại ACK 2 chiều:** Khi nhận dữ liệu ở background, service vẫn phải gửi lại `/session_ack` về Watch để Watch xóa khỏi offline queue.

---

### Task 1: Xây Dựng Background WearableListenerService & Push Notification Trên Mobile App

**Files:**
- Create: `mobile_app/src/main/java/com/example/mobile_app/service/EcgWearableListenerService.kt`
- Modify: `mobile_app/src/main/AndroidManifest.xml`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/MainActivity.kt`
- Test: `mobile_app/src/test/java/com/example/mobile_app/service/EcgWearableListenerServiceTest.kt`

**Interfaces:**
- Consumes: `WearableListenerService`, `EcgStorageManager`, `EcgDataModels.kt`
- Produces: `EcgWearableListenerService`, Notification Channel `"ecg_reports_channel"`

- [ ] **Step 1: Tạo test xác thực logic phân tích JSON và chống trùng lặp trong Service**
  - Viết file test `EcgWearableListenerServiceTest.kt` xác nhận việc parse payload JSON từ đồng hồ, tạo `EcgSessionRecord`, và chuẩn bị nội dung thông báo thông minh (nhịp tim, cảnh báo bất thường, AFib).

- [ ] **Step 2: Chạy unit test để xác nhận test ban đầu**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest --tests com.example.mobile_app.service.EcgWearableListenerServiceTest`

- [ ] **Step 3: Triển khai `EcgWearableListenerService.kt`**
  - Kế thừa `WearableListenerService()`.
  - Override `onDataChanged(dataEvents: DataEventBuffer)` và `onMessageReceived(event: MessageEvent)`.
  - Tạo kênh thông báo `NotificationChannel("ecg_reports_channel", "Báo cáo Điện tâm đồ ECG", NotificationManager.IMPORTANCE_HIGH)`.
  - Xử lý khi có báo cáo `/ecg_session_report` hoặc `/ecg_session_completed`:
    - Parse JSON thành `EcgSessionRecord`.
    - Kiểm tra và lưu vào `EcgStorageManager(applicationContext)`.
    - Gửi thông điệp `/session_ack` về lại node gửi để Watch xác nhận hoàn tất.
    - Tạo `NotificationCompat.Builder` với tiêu đề: *"Galaxy Watch 7: Báo cáo ECG mới"* và nội dung: *"[Nhãn] • [BPM] bpm • [AFib nếu có] • Chạm để xem chi tiết"*.
    - Gắn `PendingIntent` mở `MainActivity` kèm cờ `FLAG_ACTIVITY_SINGLE_TOP` và extra `session_id`.

- [ ] **Step 4: Khai báo Service & Quyền trong `mobile_app/src/main/AndroidManifest.xml`**
  - Thêm quyền: `<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />`
  - Khai báo `<service android:name=".service.EcgWearableListenerService" android:exported="true">` với `<intent-filter>`:
    - `<action android:name="com.google.android.gms.wearable.DATA_CHANGED" />`
    - `<action android:name="com.google.android.gms.wearable.MESSAGE_RECEIVED" />`
    - `<data android:scheme="wear" android:host="*" android:pathPrefix="/ecg_session" />`
    - `<data android:scheme="wear" android:host="*" android:pathPrefix="/watch_status" />`

- [ ] **Step 5: Bổ sung xin quyền `POST_NOTIFICATIONS` trên Android 13+ trong `mobile_app/MainActivity.kt`**
  - Cập nhật launcher xin quyền trong `MainActivity.kt` để yêu cầu thêm `android.Manifest.permission.POST_NOTIFICATIONS` khi chạy trên Android 13+ (`Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU`).

- [ ] **Step 6: Kiểm tra biên dịch và chạy unit test**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest` và `./gradlew :mobile_app:assembleDebug`

- [ ] **Step 7: Commit Task 1**
  ```bash
  git add mobile_app/
  git commit -m "feat(mobile): tich hop background WearableListenerService va Push Notification cho ECG"
  ```

---

### Task 2: Hướng Dẫn Kích Hoạt Developer Mode Samsung Health Sensor Trên Galaxy Watch 7

**Files:**
- Modify: `wear_os/src/main/java/com/example/doan1/sensor/HeartRateSensorManager.kt`
- Modify: `wear_os/src/main/java/com/example/doan1/presentation/MainActivity.kt`

**Interfaces:**
- Consumes: `HealthTracker.TrackerError.SDK_POLICY_ERROR`, `HeartRateData.isDevModeRequired`
- Produces: Composable `SamsungDevModeGuideScreen`, state `isDevModeRequired`

- [ ] **Step 1: Cập nhật `HeartRateData` và `HeartRateSensorManager` để quản lý trạng thái Dev Mode**
  - Bổ sung trường `val isDevModeRequired: Boolean = false` trong data class `HeartRateData`.
  - Trong `samsungEcgListener.onError(trackerError)`: Nếu `trackerError == HealthTracker.TrackerError.SDK_POLICY_ERROR`, gán `isDevModeRequired = true`.
  - Thêm hàm `fun dismissDevModeGuide()` để người dùng đóng màn hình hướng dẫn và thử kết nối lại (`connectSamsungHealthService()`).

- [ ] **Step 2: Xây dựng Composable `SamsungDevModeGuideScreen` trong `wear_os/src/main/java/com/example/doan1/presentation/MainActivity.kt`**
  - Giao diện tối ưu cho mặt đồng hồ tròn với `verticalScroll`:
    - Biểu tượng cài đặt ⚙️ kèm tiêu đề màu cam cảnh báo `Cần bật Developer Mode`.
    - Danh sách 4 bước ngắn gọn, dễ đọc:
      1. Vào *Cài đặt đồng hồ* $\to$ *Ứng dụng*.
      2. Mở *Samsung Health Sensor Service*.
      3. Chạm 10 lần vào dòng *Phiên bản (Version)*.
      4. Bật *Developer mode* & cấp quyền cho app.
    - Nút bấm *"ĐÃ BẬT • THỬ LẠI"* gọi `currentSensorManager.dismissDevModeGuide()`.
  - Tích hợp vào `HeartRateApp`: Khi `heartRateData.isDevModeRequired` bật, ưu tiên hiển thị `SamsungDevModeGuideScreen`.

- [ ] **Step 3: Biên dịch và chạy unit test kiểm tra module Wear OS**
  - Chạy `./gradlew :wear_os:testDebugUnitTest` và `./gradlew :wear_os:assembleDebug`

- [ ] **Step 4: Commit Task 2**
  ```bash
  git add wear_os/
  git commit -m "feat(wear): bo sung giao dien huong dan bat Developer Mode cho Samsung Health Sensor Service"
  ```

---

### Task 3: Bổ Sung Thẻ Hướng Dẫn Cảm Biến BioActive Trên Màn Hình Điện Thoại

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/ReportsAndSettingsScreen.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/DevicePairingSheet.kt`

**Interfaces:**
- Consumes: One UI Card components, Samsung Health Sensor Service guidance steps
- Produces: Composable `BioActiveSetupGuideCard`

- [ ] **Step 1: Xây dựng Composable `BioActiveSetupGuideCard` trong `ReportsAndSettingsScreen.kt`**
  - Thiết kế Card theo chuẩn One UI với khả năng mở rộng/thu gọn (Accordion):
    - Tiêu đề: *"Kích hoạt Cảm biến ECG trên Galaxy Watch 7"*.
    - Mô tả: Hướng dẫn chi tiết bằng hình tượng trực quan các bước thao tác trên đồng hồ để mở quyền truy cập BioActive Sensor cho sinh viên/nhà phát triển.
    - Lưu ý kỹ thuật về kết nối Wearable Data Layer và tài khoản Samsung Health.

- [ ] **Step 2: Thêm nút liên kết nhanh từ `DevicePairingSheet.kt`**
  - Tại bảng ghép nối thiết bị, khi trạng thái đồng hồ báo chưa nhận diện được BioActive hoặc chưa có tín hiệu, cung cấp nút nhấn mở trực tiếp hướng dẫn kích hoạt này.

- [ ] **Step 3: Biên dịch và chạy unit test kiểm tra module Mobile App**
  - Chạy `./gradlew :mobile_app:testDebugUnitTest` và `./gradlew :mobile_app:assembleDebug`

- [ ] **Step 4: Commit Task 3**
  ```bash
  git add mobile_app/
  git commit -m "feat(mobile): them the huong dan kich hoat sensor BioActive chuan One UI tren dien thoai"
  ```

---

### Task 4: Kiểm Thử Tích Hợp Toàn Bộ Hệ Thống & Xác Thực

**Files:**
- Toàn bộ repository

- [ ] **Step 1: Chạy toàn bộ test suite của cả 2 module**
  - Chạy `./gradlew :wear_os:testDebugUnitTest :mobile_app:testDebugUnitTest`

- [ ] **Step 2: Biên dịch trọn gói cả 2 APK Debug**
  - Chạy `./gradlew :wear_os:assembleDebug :mobile_app:assembleDebug`

- [ ] **Step 3: Kiểm tra tính toàn vẹn Manifest & APK Analyzer**
  - Đảm bảo service `EcgWearableListenerService` đã xuất hiện trong APK manifest sau khi merge.

- [ ] **Step 4: Commit và tổng kết**
  ```bash
  git commit --allow-empty -m "chore(release): hoan thanh tich hop background sync va huong dan bioactive sensor"
  ```
