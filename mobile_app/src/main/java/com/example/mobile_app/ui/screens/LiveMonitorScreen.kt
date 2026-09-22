package com.example.mobile_app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.LiveEcgPacket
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
import com.example.mobile_app.ui.theme.TextSecondary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import com.example.mobile_app.ui.theme.WarningOrange
import com.example.mobile_app.ui.theme.WarningOrangeLight

@Composable
fun LiveMonitorScreen(
    packet: LiveEcgPacket,
    isSimulating: Boolean,
    onToggleSimulation: (Boolean) -> Unit,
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
        // 1. Thanh trạng thái kết nối Bluetooth Galaxy Watch 7
        WatchConnectionHeader(
            packet = packet,
            isSimulating = isSimulating,
            onToggleSimulation = onToggleSimulation,
            onOpenDevicePairing = onOpenDevicePairing
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 2. Chỉ số nhịp tim trung tâm (BPM) & Icon đập theo nhịp
        HeartRateHeroSection(
            bpm = packet.bpm,
            isMeasuring = packet.isMeasuring
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Cảnh báo khẩn cấp nếu phát hiện loạn nhịp
        AnimatedVisibility(
            visible = !packet.aiResult.isNormal && packet.bpm > 0,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Column {
                EmergencyAlertCard(packet = packet)
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // 4. Thẻ chẩn đoán AI 1D-CNN On-Device
        AiDiagnosticCard(packet = packet)

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Đồ thị sóng ECG cuộn động thời gian thực (Real-time Rolling Monitor)
        RealtimeRollingEcgMonitor(
            packet = packet,
            isSimulating = isSimulating
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 6. Thống kê nhanh thông số sinh hiệu
        VitalsQuickStatsRow(packet = packet)

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun WatchConnectionHeader(
    packet: LiveEcgPacket,
    isSimulating: Boolean,
    onToggleSimulation: (Boolean) -> Unit,
    onOpenDevicePairing: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (packet.isWatchConnected) HealthyGreen else WarningOrange)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        val deviceTitle = if (packet.isWatchConnected) {
                            "Đã kết nối: ${packet.connectedDeviceName ?: "Galaxy Watch 7"}"
                        } else {
                            "GALAXY WATCH 7 (Wear OS)"
                        }
                        Text(
                            text = deviceTitle,
                            color = if (packet.isWatchConnected) HealthyGreen else TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = packet.statusMessage,
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isSimulating) "Demo" else "Live",
                        color = if (isSimulating) VitalCyan else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = isSimulating,
                        onCheckedChange = onToggleSimulation,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = VitalCyan,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = CardBorder
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Nút bấm mở trung tâm ghép nối thiết bị
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(VitalCyanLight)
                    .border(1.dp, VitalCyan.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                    .clickable { onOpenDevicePairing() }
                    .padding(vertical = 8.dp, horizontal = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "📶", fontSize = 13.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Quản lý kết nối & Ghép nối Bluetooth",
                            color = VitalCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "Cấu hình ❯",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun HeartRateHeroSection(bpm: Int, isMeasuring: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "HeartPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (bpm > 0) 1.25f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (bpm > 0) (60000 / bpm).coerceIn(400, 1200) else 800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseScale"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
            .padding(vertical = 20.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(AlertRedLight)
                        .border(1.dp, AlertRed.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "❤️", fontSize = 22.sp)
                }

                Spacer(modifier = Modifier.width(14.dp))

                Text(
                    text = if (bpm > 0) bpm.toString() else "--",
                    color = TextPrimary,
                    fontSize = 56.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.SansSerif
                )

                Spacer(modifier = Modifier.width(8.dp))

                Column(modifier = Modifier.padding(top = 18.dp)) {
                    Text(
                        text = "BPM",
                        color = VitalCyan,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Nhịp/phút",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val statusText = when {
                bpm in 60..100 -> "Nhịp tim trong ngưỡng nghỉ ngơi bình thường"
                bpm > 100 -> "Nhịp tim đang nhanh (> 100 BPM)"
                bpm in 1..59 -> "Nhịp tim đang chậm (< 60 BPM)"
                else -> "Đang chờ dữ liệu cảm biến BioActive..."
            }
            val statusColor = when {
                bpm in 60..100 -> HealthyGreen
                bpm > 100 -> AlertRed
                bpm in 1..59 -> WarningOrange
                else -> TextMuted
            }
            val statusBg = when {
                bpm in 60..100 -> HealthyGreenLight
                bpm > 100 -> AlertRedLight
                bpm in 1..59 -> WarningOrangeLight
                else -> CardSurfaceSubtle
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(statusBg)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun AiDiagnosticCard(packet: LiveEcgPacket) {
    val ai = packet.aiResult
    val badgeColor = when {
        packet.bpm <= 0 -> TextMuted
        ai.isNormal -> HealthyGreen
        else -> AlertRed
    }
    val badgeBg = when {
        packet.bpm <= 0 -> CardSurfaceSubtle
        ai.isNormal -> HealthyGreenLight
        else -> AlertRedLight
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.2.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "1D-CNN CHẨN ĐOÁN (ON-DEVICE)",
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (packet.bpm > 0) "Độ trễ: ${ai.latencyMs} ms" else "--",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (packet.bpm > 0) ai.label else "Đang chờ phân đoạn nhịp tim...",
                    color = badgeColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Độ tin cậy của AI",
                    color = TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = if (packet.bpm > 0) "${"%.1f".format(ai.confidence)}%" else "--%",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            LinearProgressIndicator(
                progress = { (ai.confidence / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = badgeColor,
                trackColor = CardBorder
            )
        }
    }
}

@Composable
fun EmergencyAlertCard(packet: LiveEcgPacket) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AlertRedLight)
            .border(1.dp, AlertRed.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "⚠️", fontSize = 26.sp)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "PHÁT HIỆN RỐI LOẠN NHỊP TIM",
                    color = AlertRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Mô hình 1D-CNN ghi nhận dạng sóng ${packet.aiResult.label}. Hãy ngồi nghỉ ngơi thư giãn, thở đều và kiểm tra lại.",
                    color = Color(0xFF7F1D1D),
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
fun VitalsQuickStatsRow(packet: LiveEcgPacket) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StatBox(
            title = "Biến thiên HRV",
            value = if (packet.bpm > 0) "48 ms" else "--",
            subtitle = "RMSSD Tối ưu",
            modifier = Modifier.weight(1f)
        )
        StatBox(
            title = "Độ chính xác",
            value = if (packet.bpm > 0) "99.2%" else "--",
            subtitle = "BioActive Lead I",
            modifier = Modifier.weight(1f)
        )
        StatBox(
            title = "Nhiệt độ cổ tay",
            value = if (packet.bpm > 0) "36.4°C" else "--",
            subtitle = "Ổn định",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun StatBox(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Column {
            Text(text = title, color = TextMuted, fontSize = 10.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = VitalCyan, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
    }
}
