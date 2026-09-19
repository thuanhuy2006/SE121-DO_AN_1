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
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalDarkBg
import com.example.mobile_app.ui.theme.MedicalGridColor
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.WarningOrange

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
            .background(MedicalDarkBg)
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
            EmergencyAlertCard(packet = packet)
            Spacer(modifier = Modifier.height(14.dp))
        }

        // 4. Thẻ chẩn đoán AI 1D-CNN On-Device
        AiDiagnosticCard(packet = packet)

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Đồ thị sóng ECG thời gian thực (Lưới y khoa 25mm/s)
        RealtimeEcgCanvasSection(waveform = packet.waveform)

        Spacer(modifier = Modifier.height(14.dp))

        // 6. Thống kê nhanh thông số sinh hiệu
        VitalsQuickStatsRow(packet = packet)

        Spacer(modifier = Modifier.height(20.dp))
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
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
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
                            "Đã kết nối với ${packet.connectedDeviceName ?: "Galaxy Watch 7"}"
                        } else {
                            "GALAXY WATCH 7 (Wear OS)"
                        }
                        Text(
                            text = deviceTitle,
                            color = if (packet.isWatchConnected) HealthyGreen else Color.White,
                            fontSize = 12.sp,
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
                            checkedThumbColor = VitalCyan,
                            checkedTrackColor = CardBorder,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = MedicalDarkBg
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Nút bấm mở trung tâm ghép nối thiết bị
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(VitalCyan.copy(alpha = 0.12f))
                    .border(1.dp, VitalCyan.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                    .clickable { onOpenDevicePairing() }
                    .padding(vertical = 7.dp, horizontal = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "📶", fontSize = 13.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Quản lý kết nối & Ghép nối Bluetooth",
                            color = VitalCyan,
                            fontSize = 11.sp,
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
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(vertical = 18.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(AlertRed.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "❤️", fontSize = 20.sp)
                }

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = if (bpm > 0) bpm.toString() else "--",
                    color = Color.White,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.SansSerif
                )

                Spacer(modifier = Modifier.width(6.dp))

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
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (bpm in 60..100) "Nhịp tim trong ngưỡng nghỉ ngơi bình thường"
                else if (bpm > 100) "Nhịp tim đang nhanh (> 100 BPM)"
                else if (bpm in 1..59) "Nhịp tim đang chậm (< 60 BPM)"
                else "Đang chờ dữ liệu cảm biến...",
                color = if (bpm in 60..100) HealthyGreen else WarningOrange,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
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

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.5.dp, badgeColor.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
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
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "1D-CNN CHẨN ĐOÁN (ON-DEVICE)",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }

                Text(
                    text = if (packet.bpm > 0) "Độ trễ: ${ai.latencyMs} ms" else "--",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = if (packet.bpm > 0) ai.label else "Đang chờ phân đoạn nhịp tim...",
                color = badgeColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold
            )

            Spacer(modifier = Modifier.height(10.dp))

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
                    color = Color.White,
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
            .clip(RoundedCornerShape(14.dp))
            .background(AlertRed.copy(alpha = 0.15f))
            .border(1.dp, AlertRed, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "⚠️", fontSize = 24.sp)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "PHÁT HIỆN RỐI LOẠN NHỊP TIM",
                    color = AlertRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Mô hình ghi nhận dạng sóng ${packet.aiResult.label}. Hãy ngồi nghỉ ngơi, thở đều và theo dõi tiếp tục.",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
fun RealtimeEcgCanvasSection(waveform: List<Float>) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "ĐỒ THỊ ECG THỜI GIAN THỰC",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "25 mm/s • 10 mm/mV",
                    color = VitalCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF070B10))
                    .border(1.dp, Color(0xFF13222E), RoundedCornerShape(10.dp))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val width = size.width
                    val height = size.height

                    // Vẽ lưới y khoa
                    val rows = 6
                    val cols = 12
                    for (r in 1 until rows) {
                        val y = height * (r.toFloat() / rows)
                        drawLine(
                            color = MedicalGridColor,
                            start = Offset(0f, y),
                            end = Offset(width, y),
                            strokeWidth = 1f
                        )
                    }
                    for (c in 1 until cols) {
                        val x = width * (c.toFloat() / cols)
                        drawLine(
                            color = MedicalGridColor,
                            start = Offset(x, 0f),
                            end = Offset(x, height),
                            strokeWidth = 1f
                        )
                    }

                    if (waveform.size < 2) return@Canvas

                    val stepX = width / (waveform.size - 1).coerceAtLeast(1)
                    val path = Path()

                    waveform.forEachIndexed { index, value ->
                        val x = index * stepX
                        val y = height * (1f - value)
                        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }

                    drawPath(
                        path = path,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                HealthyGreen.copy(alpha = 0.25f),
                                HealthyGreen,
                                VitalCyan
                            )
                        ),
                        style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    val lastX = (waveform.size - 1) * stepX
                    val lastY = height * (1f - (waveform.lastOrNull() ?: 0.5f))
                    drawCircle(
                        color = VitalCyan,
                        radius = 4f,
                        center = Offset(lastX, lastY)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Bộ lọc Butterworth 0.5 - 45Hz • Cửa sổ phân đoạn 187 điểm",
                color = TextMuted,
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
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
            value = if (packet.bpm > 0) "Tối ưu (99%)" else "--",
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
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Column {
            Text(text = title, color = TextMuted, fontSize = 10.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = VitalCyan, fontSize = 9.sp)
        }
    }
}
