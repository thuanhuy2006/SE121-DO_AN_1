package com.example.mobile_app.ui.theme

import androidx.compose.ui.graphics.Color

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF0284C7)
val PurpleGrey40 = Color(0xFF64748B)
val Pink40 = Color(0xFF0EA5E9)

// Modern Medical Light Palette (Tương thích ngược)
val MedicalWhiteBg = Color(0xFFF8FAFC)
val MedicalDarkBg = Color(0xFFF8FAFC)
val CardSurface = Color(0xFFFFFFFF)
val CardSurfaceSubtle = Color(0xFFF1F5F9)
val SurfaceMuted = Color(0xFFF1F5F9)
val CardBorder = Color(0xFFE2E8F0)
val CardBorderFocused = Color(0xFFCBD5E1)

// Typography Colors (Tương thích ngược)
val TextPrimary = Color(0xFF0F172A)
val TextSecondary = Color(0xFF475569)
val TextMuted = Color(0xFF64748B)

// Clinical Accent Colors (Tương thích ngược)
val VitalCyan = Color(0xFF0284C7)
val VitalCyanLight = Color(0xFFE0F2FE)
val HealthyGreen = Color(0xFF10B981)
val HealthyGreenLight = Color(0xFFECFDF5)
val AlertRed = Color(0xFFEF4444)
val AlertRedLight = Color(0xFFFEF2F2)
val WarningOrange = Color(0xFFF59E0B)
val WarningOrangeLight = Color(0xFFFFFBEB)
val WarningAmber = Color(0xFFF59E0B)
val WarningAmberLight = Color(0xFFFFFBEB)
val FusionPurple = Color(0xFF8B5CF6)
val MedicalGridColor = Color(0xFFE2E8F0)

// ========================================================
// Bảng màu Samsung Health & One UI Design System (Sáng / Tối Dịu Mắt)
// ========================================================

// 1. Màu nhận diện ECG (Samsung Health Coral Orange)
val SamsungEcgCoralLight = Color(0xFFFA5A32)
val SamsungEcgCoralDark = Color(0xFFFA7252)       // Cam san hô êm mắt, tránh chói lóa trên nền tối
/** Chữ trên nền cam: chữ trắng chỉ đạt tương phản khoảng 3:1, chữ sẫm đạt trên 6:1 */
val OnCoral = Color(0xFF1C0D08)
val SamsungEcgCoralLightBg = Color(0xFFFFF0EC)
val SamsungEcgCoralDarkBg = Color(0xFF331F1B)     // Nền cam trầm dịu

// 2. Nền ứng dụng (Background)
val OneUiBgLight = Color(0xFFF4F6F8)
val OneUiBgDark = Color(0xFF121316)              // Đen xám sâu mềm dịu mắt, tránh tương phản quá gắt

// 3. Thẻ nội dung (Cards)
val OneUiCardLight = Color(0xFFFFFFFF)
val OneUiCardDark = Color(0xFF1E2025)             // Xám đen cao cấp, tạo độ phân lớp nhẹ nhàng
val OneUiCardSubtleLight = Color(0xFFF8F9FA)
val OneUiCardSubtleDark = Color(0xFF262930)
val OneUiCardBorderLight = Color(0xFFE5E7EB)
val OneUiCardBorderDark = Color(0xFF2E323B)

// 4. Chữ (Typography - Dịu Mắt Trong Đêm, Độ Tương Phản Rõ Nét Chuẩn WCAG)
val OneUiTextPrimaryLight = Color(0xFF101828)
val OneUiTextPrimaryDark = Color(0xFFF1F5F9)      // Slate-100 trắng ngà dịu, tương phản sắc nét ~13:1 không lóa
val OneUiTextSecondaryLight = Color(0xFF475467)
val OneUiTextSecondaryDark = Color(0xFFCBD5E1)    // Slate-300 sáng rõ, đọc dễ chịu không mờ tối ~9.5:1
val OneUiTextMutedLight = Color(0xFF667085)
val OneUiTextMutedDark = Color(0xFF94A3B8)        // Slate-400 phụ đề rõ ràng, không bị chìm vào nền đen ~5.5:1

// 5. Trạng thái ngữ nghĩa (Semantic Health Status - Pastel Dịu Nhẹ)
val OneUiSuccessLight = Color(0xFF039855)
val OneUiSuccessDark = Color(0xFF34D399)         // Emerald-400 mềm mại
val OneUiSuccessBgLight = Color(0xFFEDFDF5)
val OneUiSuccessBgDark = Color(0xFF132E22)

val OneUiAlertLight = Color(0xFFD92D20)
val OneUiAlertDark = Color(0xFFF87171)           // Red-400 dịu nhẹ, không gay gắt
val OneUiAlertBgLight = Color(0xFFFEF3F2)
val OneUiAlertBgDark = Color(0xFF331818)

val OneUiWarningLight = Color(0xFFF79009)
val OneUiWarningDark = Color(0xFFFBBF24)         // Amber-400 ấm áp
val OneUiWarningBgLight = Color(0xFFFFFAEB)
val OneUiWarningBgDark = Color(0xFF30230F)

val OneUiPurpleLight = Color(0xFF7F56D9)
val OneUiPurpleDark = Color(0xFFA78BFA)          // Violet-400 êm dịu
val OneUiPurpleBgLight = Color(0xFFF4F3FF)
val OneUiPurpleBgDark = Color(0xFF221838)

// 6. Lưới giấy kẻ ô ECG y tế (Medical Paper Grid)
val EcgPaperGridLight = Color(0xFFFFCFBE)
val EcgPaperSubGridLight = Color(0xFFFFECE6)
val EcgPaperBgLight = Color(0xFFFFF9F8)

val EcgPaperGridDark = Color(0xFF2A3245)         // Lưới tối mờ dịu
val EcgPaperSubGridDark = Color(0xFF1F2533)
val EcgPaperBgDark = Color(0xFF161922)           // Nền giấy tối êm mắt

// 7. Xanh lam ngọc y tế (Medical Vital Cyan)
val OneUiCyanLight = Color(0xFF0284C7)           // Sky-600 đậm nét trên nền sáng
val OneUiCyanDark = Color(0xFF38BDF8)            // Sky-400 xanh ngọc sáng rõ trên nền tối, tương phản 8.2:1
val OneUiCyanBgLight = Color(0xFFE0F2FE)
val OneUiCyanBgDark = Color(0xFF132D42)          // Nền xanh lam trầm
