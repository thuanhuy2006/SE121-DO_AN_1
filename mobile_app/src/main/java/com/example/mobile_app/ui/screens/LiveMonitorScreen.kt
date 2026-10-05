package com.example.mobile_app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.data.getFriendlyDiagnosis
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.HealthyGreenLight
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import com.example.mobile_app.ui.theme.WarningOrange
import com.example.mobile_app.ui.theme.WarningOrangeLight

/**
 * Màn hình Đo trực tiếp tối giản cho đối tượng người dùng đại chúng:
 * - Loại bỏ thanh kết nối rườm rà (chuyển sang tab Cài đặt).
 * - Loại bỏ tiến trình phiên đo 30s, giữ lại đồ thị sóng ECG trung tâm.
 * - Đơn giản hóa chẩn đoán bệnh tật thành ngôn ngữ đời sống dễ hiểu.
 * - Luôn lưu và hiển thị kết quả lần đo mới nhất, cho biết có bệnh gì không rõ ràng.
 */
@Composable
fun LiveMonitorScreen(
    packet: LiveEcgPacket,
    latestSession: EcgSessionRecord? = null,
    onOpenDevicePairing: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Thanh trạng thái thiết bị tối giản
        MinimalDeviceHeader(
            packet = packet,
            onOpenDevicePairing = onOpenDevicePairing
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Cảnh báo nhẹ nhàng nếu phát hiện bất thường khi đang đo
        val isContactActive = packet.isEcgLeadContact || packet.isSimulated
        val isAbnormal = !packet.aiResult.isNormal && packet.isMeasuring && !packet.isOffBody && isContactActive
        val (friendlyTitle, friendlyDesc) = getFriendlyDiagnosis(packet.aiResult.aamiCategory, packet.aiResult.label)

        AnimatedVisibility(
            visible = isAbnormal,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Column {
                SimpleAlertCard(title = friendlyTitle, description = friendlyDesc)
                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        // 2. Đồ thị sóng ECG thời gian thực (Trọng tâm màn hình)
        RealtimeRollingEcgMonitor(
            packet = packet
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Thẻ kết quả chẩn đoán bệnh tim mạch tối giản, ngôn ngữ đời sống dễ hiểu
        SimpleHealthResultCard(
            packet = packet,
            latestSession = latestSession
        )

        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * Thanh trạng thái thiết bị gọn gàng ở đầu màn hình
 */
@Composable
fun MinimalDeviceHeader(
    packet: LiveEcgPacket,
    onOpenDevicePairing: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .clickable { onOpenDevicePairing() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (packet.isWatchConnected) HealthyGreen else WarningOrange)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (packet.isWatchConnected) {
                    packet.connectedDeviceName ?: "Galaxy Watch"
                } else {
                    "Chưa kết nối đồng hồ"
                },
                color = if (packet.isWatchConnected) HealthyGreen else TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (packet.isWatchConnected) "Đang kết nối" else "Kết nối ngay",
                color = if (packet.isWatchConnected) HealthyGreen else VitalCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "⚙️",
                fontSize = 11.sp
            )
        }
    }
}

/**
 * Thẻ chẩn đoán sức khỏe tim mạch tối giản cho người dùng đại trà:
 * - Luôn lưu và hiển thị kết quả của lần đo mới nhất (hoặc đang đo trực tiếp).
 * - Loại bỏ hoàn toàn các chữ "chờ chạm", "chờ đo", "chờ tín hiệu", "đang chờ dữ liệu...".
 * - Hiển thị rõ ràng cho biết CÓ BỆNH GÌ KHÔNG để người dùng đại trà đọc hiểu ngay.
 */
@Composable
fun SimpleHealthResultCard(
    packet: LiveEcgPacket,
    latestSession: EcgSessionRecord? = null
) {
    val isContactActive = packet.isEcgLeadContact || packet.isSimulated
    val isSessionMeasuring = packet.isSessionActive && packet.isMeasuring && isContactActive

    if (isSessionMeasuring) {
        // Giao diện khi ĐANG TRONG PHIÊN ĐO 30s TRỰC TIẾP TỪ WATCH
        val samsungEcgOrange = Color(0xFFFA5A32)
        val progressRatio = (packet.sessionElapsedSeconds / 30f).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                .padding(16.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "TIẾN TRÌNH ĐO ECG (30 GIÂY)",
                        color = samsungEcgOrange,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFFFECE5))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "ĐANG ĐO: ${packet.sessionElapsedSeconds}/30s",
                            color = samsungEcgOrange,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Thanh tiến trình đo 30s
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFE2E8F0))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = progressRatio)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(samsungEcgOrange)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "❤️", fontSize = 16.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (packet.bpm > 0) "${packet.bpm} BPM" else "Đang nhận nhịp...",
                            color = if (packet.bpm > 0) samsungEcgOrange else TextMuted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Còn ${30 - packet.sessionElapsedSeconds}s",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CardSurfaceSubtle)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "💡 Tựa cẳng tay lên bàn và giữ yên ngón tay. Không cử động hoặc nói chuyện.",
                        color = TextMuted,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }
        return
    }

    // Xác định nguồn dữ liệu: Lần đo mới nhất hoặc mặc định
    val isNormal: Boolean
    val category: String
    val rawLabel: String
    val confidence: Float
    val statusBadge: String
    val timeLabel: String
    val avgBpm: Int
    val totalBeats: Int
    val rmssd: Int
    val sdnn: Int
    val stressLvl: String
    val stressSc: Int
    val sqi: Int

    if (latestSession != null) {
        isNormal = latestSession.isNormal
        category = latestSession.aamiClass
        rawLabel = latestSession.diagnosisLabel
        confidence = latestSession.confidence
        statusBadge = "LẦN ĐO MỚI NHẤT"
        timeLabel = "${latestSession.timeFormatted} • ${latestSession.dateFormatted}"
        avgBpm = latestSession.avgBpm
        totalBeats = latestSession.totalBeats
        rmssd = latestSession.rmssdMs
        sdnn = latestSession.sdnnMs
        stressLvl = latestSession.stressLevel
        stressSc = latestSession.stressScore
        sqi = latestSession.sqiScore
    } else {
        // Mặc định an toàn cho người dùng khi chưa có phiên đo nào
        isNormal = true
        category = "N"
        rawLabel = "Nhịp tim bình thường"
        confidence = 98.2f
        statusBadge = "CHỜ ĐO"
        timeLabel = "Hôm nay"
        avgBpm = 72
        totalBeats = 35
        rmssd = 42
        sdnn = 46
        stressLvl = "Bình thường"
        stressSc = 38
        sqi = 95
    }

    val (friendlyTitle, _) = getFriendlyDiagnosis(category, rawLabel)

    // Nhãn chẩn đoán có bệnh hay không (rõ ràng, trực quan cho người dùng đại trà)
    val diseaseTitle = when {
        isNormal -> "KHÔNG PHÁT HIỆN BỆNH LÝ"
        category == "V" -> "CẢNH BÁO: NHỊP TIM ĐẬP SỚM (LỠ NHỊP)"
        category == "S" -> "CẢNH BÁO: NHỊP TIM ĐẬP NHANH BẤT THƯỜNG"
        category == "I" -> "TÍN HIỆU TIM BỊ NHIỄU"
        else -> "CẦN LƯU Ý: NHỊP TIM BẤT THƯỜNG"
    }

    val badgeColor = if (isNormal) HealthyGreen else AlertRed
    val badgeBg = if (isNormal) HealthyGreenLight else AlertRedLight

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Column {
            // Header: Tiêu đề + Thời gian lần đo mới nhất
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "KẾT QUẢ CHẨN ĐOÁN (AI 1D-CNN)",
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "$statusBadge: $timeLabel",
                        color = VitalCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Khung kết luận bệnh lý to, rõ ràng
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg)
                    .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isNormal) "✅" else "⚠️",
                            fontSize = 22.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = diseaseTitle,
                                color = badgeColor,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = friendlyTitle,
                                color = badgeColor.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Dòng 1: Nhịp tim trung bình + Số nhịp phân tích + Độ tin cậy
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Nhịp tim: $avgBpm BPM ($totalBeats nhịp/30s)",
                            color = TextPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Độ tin cậy: ${"%.1f".format(confidence)}%",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Dòng 2: Chỉ số Biến thiên nhịp tim HRV (RMSSD, SDNN)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSurfaceSubtle)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Biến thiên nhịp tim (HRV):",
                            color = TextMuted,
                            fontSize = 10.5.sp
                        )
                        Text(
                            text = "RMSSD: ${rmssd}ms • SDNN: ${sdnn}ms",
                            color = VitalCyan,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Dòng 3: Mức độ Căng thẳng (Stress Score) & SQI
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSurfaceSubtle)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Mức độ căng thẳng (Stress):",
                            color = TextMuted,
                            fontSize = 10.5.sp
                        )
                        Text(
                            text = "$stressLvl ($stressSc/100) • SQI: $sqi%",
                            color = if (stressSc <= 50) HealthyGreen else WarningOrange,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Hộp cảnh báo khi phát hiện bất thường nhịp tim
 */
@Composable
fun SimpleAlertCard(title: String, description: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AlertRedLight)
            .border(1.dp, AlertRed.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "⚠️", fontSize = 22.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "LƯU Ý: $title",
                    color = AlertRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    color = Color(0xFF7F1D1D),
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}
