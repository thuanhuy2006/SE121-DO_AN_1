# Samsung Health & One UI Mobile App Redesign Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Làm mới toàn diện giao diện ứng dụng điện thoại Android (`mobile_app`) theo chuẩn thiết kế Samsung Health và ngôn ngữ Samsung One UI: Hỗ trợ tự động chuyển đổi Sáng / Tối (Adaptive Light/Dark Theme), thanh tiêu đề lớn One UI, thẻ Card Squircle 24dp, đồ thị ECG dạng giấy kẻ ô y tế milimet, nút bấm viên thuốc (Pill Shape), và thanh điều hướng đáy dùng Vector Icons y tế chuyên nghiệp.

**Architecture:** Mở rộng hệ thống Theme Compose hỗ trợ đồng thời Dark/Light mode dựa trên `isSystemInDarkTheme()`. Tái cấu trúc thanh điều hướng đáy `OneUiBottomNavBar` với Vector Icons và typography chuẩn One UI. Nâng cấp các Composable hiển thị (`LiveMonitorScreen`, `RealtimeRollingEcgMonitor`, `BeatInspectorScreen`, `HistoryAnalyticsScreen`) sử dụng thẻ Card bo góc 24dp, Hero Metric số to cho nhịp tim BPM, lưới ô ECG y tế milimet thích ứng màu nền và nút bấm Pill bo tròn 50%.

**Tech Stack:** Jetpack Compose, Material 3, Android Compose Canvas, Kotlin 2.2 / AGP 9.4.

**Spec:** Đã thống nhất 100% qua phỏng vấn `/grill-me` ngày 2026-11-05: Chuẩn thiết kế Samsung Health Monitor & Samsung One UI Design System.

## Global Constraints

- **Medical Disclaimer:** Luôn duy trì dòng khuyến cáo y tế: *"Kết quả phân loại 1D-CNN trên đạo trình duy nhất (Lead I) chỉ mang tính sàng lọc tham khảo kỹ thuật, chưa qua kiểm duyệt lâm sàng và không thay thế chẩn đoán y khoa."*
- **Theme Adaptivity:** Toàn bộ màn hình, thẻ Card, đồ thị và thanh điều hướng phải tự động thích ứng hoàn hảo giữa Chế độ Sáng (Light) và Chế độ Tối (Dark One UI AMOLED).
- **No Emojis in Core Navigation:** Thay thế toàn bộ emoji ở thanh điều hướng đáy bằng Icons Vector y tế chuyên nghiệp.
- **Waveform Integrity:** Không làm thay đổi logic xử lý tín hiệu DSP hoặc dữ liệu trong `EcgSessionRecord`, `AbnormalBeatMarker` và `LiveEcgPacket`.

## Review Focus

1. **Dark/Light Contrast:** Văn bản và đường sóng ECG phải đạt chuẩn tương phản WCAG AA trên cả 2 nền Sáng (`#F4F6F8`) và Tối (`#000000`).
2. **ECG Grid Readability:** Lưới ô milimet y tế trên Canvas không được làm rối mắt hoặc che khuất đường sóng chính Lead I.
3. **Smooth Scroll & Insets:** Màn hình không bị che khuất bởi Status Bar hoặc Gesture Navigation Bar (`navigationBarsPadding()`).
4. **Beat Selector Responsiveness:** Khi chuyển đổi giữa các nhịp ngoại tâm thu trên `BeatInspectorScreen`, đồ thị phóng to 200 điểm và nhãn Softmax cập nhật tức thì.
5. **No Broken Builds / Regressions:** Biên dịch Kotlin và toàn bộ Unit test phải PASS không lỗi.

---

### Task 1: Xây dựng Hệ thống Màu sắc Thích ứng Sáng/Tối Chuẩn Samsung One UI & Samsung Health

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/theme/Color.kt`
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/theme/Theme.kt`
- Test: `mobile_app/src/test/java/com/example/mobile_app/ui/theme/OneUiThemeTest.kt`

**Interfaces:**
- Produces:
  - `SamsungEcgCoral = Color(0xFFFA5A32)` (Light) & `Color(0xFFFF6B4A)` (Dark).
  - `OneUiBg = Color(0xFFF4F6F8)` (Light) & `Color(0xFF000000)` (Dark AMOLED).
  - `OneUiCardBg = Color(0xFFFFFFFF)` (Light) & `Color(0xFF1C1E22)` (Dark).
  - `OneUiTextPrimary = Color(0xFF101828)` (Light) & `Color(0xFFF9FAFB)` (Dark).
  - `OneUiTextSecondary = Color(0xFF475467)` (Light) & `Color(0xFF98A2B3)` (Dark).
  - `OneUiCardBorder = Color(0xFFE5E7EB)` (Light) & `Color(0xFF282C34)` (Dark).
  - `OneUiSuccess = Color(0xFF039855)` (Light) & `Color(0xFF32D74B)` (Dark).
  - `OneUiAlert = Color(0xFFD92D20)` (Light) & `Color(0xFFFF453A)` (Dark).
  - `OneUiWarning = Color(0xFFF79009)` (Light) & `Color(0xFFFF9F0A)` (Dark).
  - `EcgGridMajor = Color(0xFFFFD5CC)` (Light) & `Color(0xFF1E283A)` (Dark).
  - `EcgGridMinor = Color(0xFFFFEBE6)` (Light) & `Color(0xFF131B2A)` (Dark).

- [ ] **Step 1: Viết Unit Test kiểm tra giá trị và tương phản màu sắc trong `OneUiThemeTest.kt`**

```kotlin
package com.example.mobile_app.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class OneUiThemeTest {
    @Test
    fun testSamsungHealthBrandColorsDefined() {
        assertEquals(0xFFFA5A32.toInt(), SamsungEcgCoralLight.value.toInt())
        assertEquals(0xFFFF6B4A.toInt(), SamsungEcgCoralDark.value.toInt())
        assertEquals(0xFF000000.toInt(), OneUiBgDark.value.toInt())
    }
}
```

- [ ] **Step 2: Chạy test để xác nhận FAIL (RED)**

Run: `gradlew.bat :mobile_app:testDebugUnitTest --tests com.example.mobile_app.ui.theme.OneUiThemeTest`
Expected: FAIL do chưa định nghĩa các biến màu mới.

- [ ] **Step 3: Khai báo đầy đủ bảng màu One UI và cấu hình `DoAn1Theme` trong `Color.kt` & `Theme.kt`**

- Trong `Color.kt`: Khai báo các biến màu Light và Dark chuẩn One UI Samsung Health.
- Trong `Theme.kt`: Cung cấp `CompositionLocalProvider` hoặc hàm lấy màu động `oneUiColors(isDark: Boolean)`.

- [ ] **Step 4: Chạy lại test để xác nhận PASS (GREEN)**

Run: `gradlew.bat :mobile_app:testDebugUnitTest --tests com.example.mobile_app.ui.theme.OneUiThemeTest`
Expected: BUILD SUCCESSFUL - Test PASSED.

- [ ] **Step 5: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/theme/Color.kt mobile_app/src/main/java/com/example/mobile_app/ui/theme/Theme.kt mobile_app/src/test/java/com/example/mobile_app/ui/theme/OneUiThemeTest.kt
git commit -m "feat(theme): xay dung he mau thich ung sang toi chuan samsung health va one ui"
```

---

### Task 2: Thanh Điều Hướng Đáy Chuẩn One UI (OneUiBottomNavBar) & Nút Bấm Viên Thuốc (Pill Buttons)

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/MainActivity.kt`
- Create: `mobile_app/src/main/java/com/example/mobile_app/ui/components/OneUiComponents.kt`

**Interfaces:**
- Produces:
  - `@Composable fun OneUiBottomNavBar(selectedTab: Int, onTabSelected: (Int) -> Unit)`
  - `@Composable fun OneUiPillButton(text: String, onClick: () -> Unit, isPrimary: Boolean = true, icon: @Composable (() -> Unit)? = null)`
  - `@Composable fun OneUiCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit)`

- [ ] **Step 1: Tạo các Composable chuẩn One UI trong `OneUiComponents.kt`**

- Tạo `OneUiCard`: Bo góc lớn `24.dp`, đổ bóng mềm mại `4.dp`, viền siêu mỏng `1.dp`, thích ứng Light/Dark tự động.
- Tạo `OneUiPillButton`: Bo tròn hoàn toàn dạng con nhộng `CircleShape` hoặc `RoundedCornerShape(50)`, độ cao chuẩn 48dp, màu cam Samsung `#FA5A32` cho nút chính và xám nhạt cho nút phụ.
- Tạo `OneUiPillBadge`: Badge trạng thái bo tròn mềm cho nhãn AAMI, kết quả nhịp xoang, rung nhĩ.

- [ ] **Step 2: Cập nhật `OneUiBottomNavBar` trong `MainActivity.kt`**

- Thay thế toàn bộ emoji `📋`, `📊`, `⚙️` bằng Vector Icons Canvas hoặc Material Icons (Trang chủ/Đo ECG, Lịch sử phân tích, Cài đặt).
- Bố cục icon đặt phía trên, nhãn chữ nhỏ tinh tế đặt phía dưới.
- Áp dụng `navigationBarsPadding()` và hiệu ứng chuyển tab mượt mà.

- [ ] **Step 3: Kiểm tra biên dịch `:mobile_app`**

Run: `gradlew.bat :mobile_app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/components/OneUiComponents.kt mobile_app/src/main/java/com/example/mobile_app/MainActivity.kt
git commit -m "feat(ui): thanh dieu huong day va he thong nut bam pill chuan samsung one ui"
```

---

### Task 3: Tái Thiết Kế Khung Đồ Thị Sóng ECG 30s Giấy Kẻ Ô Y Tế Chuẩn Samsung Health Monitor

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/RealtimeRollingEcgMonitor.kt`

**Interfaces:**
- Produces:
  - `@Composable fun FullSessionEcgViewer(waveform: List<Float>, abnormalBeats: List<AbnormalBeatMarker>, isDarkTheme: Boolean = isSystemInDarkTheme(), onBeatSelected: ((AbnormalBeatMarker) -> Unit)? = null)`
  - `@Composable fun WatchMeasuringProgressCard(packet: LiveEcgPacket, isDarkTheme: Boolean = isSystemInDarkTheme())`

- [ ] **Step 1: Nâng cấp `FullSessionEcgViewer` với lưới kẻ milimet y tế chuẩn thích ứng Sáng/Tối**

- Ở Light Mode:
  - Nền giấy ECG màu hồng cam kem siêu nhạt: `Color(0xFFFFF9F8)`.
  - Lưới chính (cứ 1s / 50dp): `Color(0xFFFFCFBE)`.
  - Lưới phụ milimet (cứ 0.2s / 10dp): `Color(0xFFFFECE6)`.
  - Đường sóng Lead I: Màu cam san hô đậm sắc nét `Color(0xFFE0451E)`.
- Ở Dark Mode:
  - Nền tối chiều sâu: `Color(0xFF0B0F19)`.
  - Lưới chính: `Color(0xFF1E283A)`, lưới phụ: `Color(0xFF131B2A)`.
  - Đường sóng Lead I: Màu cam neon phát sáng `Color(0xFFFF6B4A)`.
- Vùng Highlight loạn nhịp: Dải phủ mờ đỏ (PVC), cam (SVEB), tím (Fusion) kèm đường gióng đỉnh R và nhãn cờ tương phản cao.

- [ ] **Step 2: Nâng cấp `WatchMeasuringProgressCard` theo ngôn ngữ One UI**

- Thẻ bo góc 24dp, thanh tiến trình đo $0 \rightarrow 30$s bo tròn 50% với gradient cam Samsung, hiển thị nhịp tim tức thời BPM và khuyến cáo áp ngón tay vào cảm biến BioActive.

- [ ] **Step 3: Kiểm tra biên dịch `:mobile_app`**

Run: `gradlew.bat :mobile_app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/screens/RealtimeRollingEcgMonitor.kt
git commit -m "feat(ui): do thi song ecg 30s giay ke o y te chuan samsung health monitor"
```

---

### Task 4: Nâng Cấp Màn Hình Trang Chủ Giám Sát (`LiveMonitorScreen.kt`) Theo Bố Cục One UI

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/LiveMonitorScreen.kt`

**Interfaces:**
- Produces:
  - One UI Large Collapsible Header: Tiêu đề lớn "Điện tâm đồ (ECG)", phụ đề "Galaxy Watch 7 • BioActive Lead I".
  - Thẻ Hero Metric Nhịp tim BPM (con số 48sp, icon tim đập, Pill Badge kết luận nhịp xoang hoặc ngoại tâm thu).
  - Tích hợp thẻ `FullSessionEcgViewer` giấy kẻ ô y tế.
  - Thẻ phân tích 5 lớp AAMI trực quan với thanh tiến trình Softmax bo tròn.
  - Nút mở báo cáo chi tiết `OneUiPillButton` màu cam Samsung.

- [ ] **Step 1: Áp dụng One UI Large Header và phân tầng bố cục trong `LiveMonitorScreen.kt`**

- Thay thế thanh trạng thái cũ bằng header One UI thanh lịch, tinh gọn.
- Bố trí thẻ Báo cáo phiên đo mới nhất với con số BPM cực đại (Hero Metric) và Pill Badge chuẩn Samsung Health.
- Thêm thẻ hiển thị dải sóng 30s giấy kẻ ô y tế.

- [ ] **Step 2: Kiểm tra biên dịch `:mobile_app`**

Run: `gradlew.bat :mobile_app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/screens/LiveMonitorScreen.kt
git commit -m "feat(ui): tai thiet ke live monitor screen theo bo cuc va hero metric one ui"
```

---

### Task 5: Nâng Cấp Màn Hình Báo Cáo Chi Tiết & So Sánh Nhịp (`BeatInspectorScreen.kt`)

**Files:**
- Modify: `mobile_app/src/main/java/com/example/mobile_app/ui/screens/BeatInspectorScreen.kt`

**Interfaces:**
- Produces:
  - Header chuẩn Samsung Health Monitor: Biểu tượng y tế, kết luận lâm sàng dạng viên thuốc, khuyến cáo y tế.
  - Dải sóng 30s toàn màn hình có thể cuộn ngang.
  - Bộ chọn nhịp ngoại tâm thu dạng Pill Chips: Cho phép bấm chọn từng nhịp ngoại tâm thu (`Nhịp #1: [V] tại 6.2s`) để đối chiếu với sóng xoang Baseline chuẩn.
  - Nút đóng báo cáo dạng Pill Button One UI.

- [ ] **Step 1: Cập nhật giao diện `BeatInspectorScreen.kt` thích ứng Sáng/Tối**

- Thẻ kết luận đầu trang với icon y tế chuẩn (dấu tích xanh lá hoặc tam giác cảnh báo cam/đỏ).
- Đồng bộ màu sắc đường sóng 200 điểm phóng to và sóng mẫu Baseline theo bảng màu thích ứng Sáng/Tối.
- Bo góc các thẻ phân tích HRV, SQI và giải thích bệnh học theo chuẩn Squircle 24dp.

- [ ] **Step 2: Kiểm tra biên dịch `:mobile_app`**

Run: `gradlew.bat :mobile_app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add mobile_app/src/main/java/com/example/mobile_app/ui/screens/BeatInspectorScreen.kt
git commit -m "feat(ui): tai thiet ke beat inspector chuan bao cao samsung health monitor"
```

---

### Task 6: Kiểm Thử Toàn Diện, Build APK & Chạy Thực Tế Trên Thiết Bị

**Files:**
- Test all: `gradlew testDebugUnitTest`
- Install: `adb -s lb4l7lfusgmfov59 install -r mobile_app/build/outputs/apk/debug/mobile_app-debug.apk`

- [ ] **Step 1: Chạy toàn bộ Unit test của project**

Run: `gradlew.bat testDebugUnitTest`
Expected: ALL TESTS PASSED.

- [ ] **Step 2: Build APK Debug cho `:mobile_app`**

Run: `gradlew.bat :mobile_app:assembleDebug`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Cài đặt và khởi chạy lên điện thoại thật (`lb4l7lfusgmfov59`)**

Run:
1. `adb -s lb4l7lfusgmfov59 install -r mobile_app\build\outputs\apk\debug\mobile_app-debug.apk`
2. `adb -s lb4l7lfusgmfov59 shell am start -n com.example.doan1/com.example.mobile_app.MainActivity`
Expected: App khởi chạy thành công với giao diện mới chuẩn Samsung Health / One UI.

- [ ] **Step 4: Chạy git hooks xác thực và commit kết thúc kế hoạch**

Run:
1. `python .gemini/hooks/sanitize_ecg_logs.py`
Expected: Không có vi phạm.

```bash
git add docs/superpowers/plans/2026-11-05-samsung-health-oneui-redesign.md
git commit -m "docs(plan): ke hoach tai thiet ke giao dien mobile chuan samsung health va one ui"
```
