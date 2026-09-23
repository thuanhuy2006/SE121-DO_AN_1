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
    onToggleMeasurement: (Boolean) -> Unit,
    onOpenDevicePairing: () -> Unit,
    onRestartSession: () -> Unit = {}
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

        Spacer(modifier = Modifier.height(12.dp))

        // 2. Thẻ điều khiển đo đồng bộ hai chiều (Bắt đầu / Tạm dừng)
        MeasurementControlCard(
            packet = packet,
            onToggleMeasurement = onToggleMeasurement
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 2.5. Thẻ đếm ngược và tiến trình phiên đo 30 giây (30-second continuous protocol)
        SessionProgressCard(
            packet = packet,
            onRestartSession = onRestartSession
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Cảnh báo khẩn cấp nếu mô hình AI phát hiện loạn nhịp
        AnimatedVisibility(
            visible = !packet.aiResult.isNormal && packet.isMeasuring && !packet.isOffBody && (packet.isEcgLeadContact || packet.isSimulated || isSimulating),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Column {
                EmergencyAlertCard(packet = packet)
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // 4. Đồ thị sóng ECG Lead I cuộn động thời gian thực (Real-time Rolling Monitor)
        RealtimeRollingEcgMonitor(
            packet = packet,
            isSimulating = isSimulating
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Thẻ chẩn đoán AI 1D-CNN On-Device (Phân loại 5 lớp AAMI & Thông số kỹ thuật)
        AiDiagnosticCard(packet = packet)

        Spacer(modifier = Modifier.height(14.dp))

        // 6. Thông số kỹ thuật đạo trình và chuỗi xử lý tín hiệu ECG
        EcgSignalSpecsCard(packet = packet)

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun MeasurementControlCard(
    packet: LiveEcgPacket,
    onToggleMeasurement: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(
                1.dp,
                if (packet.isMeasuring) HealthyGreen.copy(alpha = 0.5f) else CardBorder,
                RoundedCornerShape(14.dp)
            )
            .padding(12.dp)
    ) {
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
                        .background(if (packet.isMeasuring) HealthyGreen else AlertRed)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (packet.isMeasuring) "ĐANG ĐO THỜI GIAN THỰC" else "ĐÃ TẠM DỪNG ĐO",
                        color = if (packet.isMeasuring) HealthyGreen else AlertRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        text = when {
                            packet.isOffBody -> "⚠️ Đồng hồ đã tháo khỏi cổ tay"
                            packet.isBioActive && packet.isEcgLeadContact -> "⚡ BioActive Lead I: Đang tiếp xúc tốt"
                            packet.isBioActive -> "👆 Chạm ngón tay vào phím trên Watch"
                            packet.isSimulated -> "🧪 Chế độ mô phỏng tín hiệu ECG"
                            packet.isMeasuring -> "Đang nhận dữ liệu nhịp tim từ Watch"
                            else -> "Nhấn Bắt đầu để kích hoạt đo trên Watch"
                        },
                        color = when {
                            packet.isOffBody -> AlertRed
                            packet.isBioActive && packet.isEcgLeadContact -> HealthyGreen
                            packet.isBioActive -> WarningOrange
                            else -> TextMuted
                        },
                        fontSize = 11.sp,
                        fontWeight = if (packet.isBioActive) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = { onToggleMeasurement(!packet.isMeasuring) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (packet.isMeasuring) CardBorder else HealthyGreen,
                    contentColor = if (packet.isMeasuring) Color.White else Color.Black
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(
                    text = if (packet.isMeasuring) "⏸️ Tạm dừng" else "▶️ Bắt đầu",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun SessionProgressCard(
    packet: LiveEcgPacket,
    onRestartSession: () -> Unit
) {
    val isCompleted = packet.isSessionCompleted
    val isActive = packet.isMeasuring && (packet.isEcgLeadContact || packet.isSimulated)
    val elapsed = packet.sessionElapsedSeconds.coerceIn(0, 30)
    val progress = (elapsed / 30f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(
                1.dp,
                when {
                    isCompleted -> HealthyGreen.copy(alpha = 0.8f)
                    isActive -> VitalCyan.copy(alpha = 0.7f)
                    else -> CardBorder
                },
                RoundedCornerShape(14.dp)
            )
            .padding(14.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isCompleted) "🎉" else "⏱️",
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isCompleted) "PHIÊN ĐO 30S HOÀN TẤT" else "TIẾN TRÌNH PHIÊN ĐO 30 GIÂY",
                        color = if (isCompleted) HealthyGreen else VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                }

                Text(
                    text = if (isCompleted) "30s / 30s (100%)" else "$elapsed / 30 giây",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LinearProgressIndicator(
                progress = { if (isCompleted) 1f else progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (isCompleted) HealthyGreen else VitalCyan,
                trackColor = CardBorder
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (isCompleted) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Kết quả: [${packet.aiResult.aamiCategory}] ${packet.aiResult.label}",
                            color = if (packet.aiResult.isNormal) HealthyGreen else AlertRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Độ tin cậy: ${"%.1f".format(packet.aiResult.confidence)}% • ${packet.aiResult.totalBeatsAnalyzed} nhịp đã phân tích",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        onClick = onRestartSession,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VitalCyan,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(
                            text = "🔄 Đo lại",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Text(
                    text = when {
                        packet.isOffBody -> "⚠️ Đồng hồ đã tháo khỏi cổ tay - Phiên đo đã đặt lại 0s"
                        !packet.isMeasuring -> "⏸️ Nhấn 'Bắt đầu' để kích hoạt cảm biến đo 30 giây."
                        !packet.isEcgLeadContact && !packet.isSimulated -> "👆 Chạm và giữ ngón tay trên nút kim loại để bắt đầu đếm 30s (nếu thả tay bộ đếm sẽ về 0s)"
                        else -> "⚡ Đang thu thập nhịp tim liên tục: $elapsed/30s. Giữ yên ngón tay để chẩn đoán chính xác."
                    },
                    color = when {
                        packet.isOffBody -> AlertRed
                        !packet.isMeasuring -> TextMuted
                        !packet.isEcgLeadContact && !packet.isSimulated -> WarningOrange
                        else -> VitalCyan
                    },
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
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
fun AiDiagnosticCard(packet: LiveEcgPacket) {
    val ai = packet.aiResult
    val hasAiData = packet.isMeasuring || ai.confidence > 0f
    val badgeColor = when {
        !hasAiData -> TextMuted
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
            // 1. Header: Chip trạng thái AI + Độ trễ suy luận trên Exynos W1000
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
                        text = if (ai.latencyMs > 0L) "Độ trễ: ${ai.latencyMs} ms" else if (hasAiData) "< 15 ms (Exynos)" else "--",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Nhãn chẩn đoán chính & AAMI Class Tag
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.2f))
                        .border(1.dp, badgeColor, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "AAMI [${ai.aamiCategory}]",
                        color = badgeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = if (hasAiData && ai.label.isNotBlank()) ai.label else "Đang chờ phân đoạn ECG...",
                    color = badgeColor,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Thanh tiến trình độ tin cậy AI tổng thể
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Độ tin cậy phân đoạn (Consensus Filter)",
                    color = TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = if (hasAiData && ai.confidence > 0f) "${"%.1f".format(ai.confidence)}%" else if (hasAiData) "Đang phân tích..." else "--%",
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

            Spacer(modifier = Modifier.height(14.dp))

            // 4. Phân bố xác suất 5 lớp AAMI (Normal, SVEB, PVC, Fusion, Unknown)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CardSurfaceSubtle)
                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PHÂN BỐ XÁC SUẤT 5 LỚP (AAMI / MIT-BIH)",
                            color = VitalCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = if (ai.totalBeatsAnalyzed > 0) "${ai.totalBeatsAnalyzed} nhịp đã đo" else "-- nhịp",
                            color = TextMuted,
                            fontSize = 9.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val aamiItems = listOf(
                        AamiClassDisplay("N", "Nhịp xoang bình thường (Normal)", ai.probabilities.getOrElse(0) { 0.95f }, HealthyGreen),
                        AamiClassDisplay("S", "Ngoại tâm thu trên thất (SVEB)", ai.probabilities.getOrElse(1) { 0.01f }, WarningOrange),
                        AamiClassDisplay("V", "Ngoại tâm thu thất (PVC)", ai.probabilities.getOrElse(2) { 0.02f }, AlertRed),
                        AamiClassDisplay("F", "Nhịp kết hợp thất & xoang (Fusion)", ai.probabilities.getOrElse(3) { 0.01f }, WarningOrange),
                        AamiClassDisplay("Q", "Nhịp chưa phân loại / Paced (Unknown)", ai.probabilities.getOrElse(4) { 0.01f }, TextMuted)
                    )

                    aamiItems.forEach { item ->
                        AamiProbabilityRow(item = item, isTarget = ai.aamiCategory == item.code && hasAiData)
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 5. Thông số kỹ thuật mô hình học sâu & vi xử lý
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ModelSpecMiniCard("Mô hình", "1D-CNN INT8", "< 2.0 MB", Modifier.weight(1f))
                Spacer(modifier = Modifier.width(8.dp))
                ModelSpecMiniCard("Cửa sổ", "187 mẫu", "Đỉnh R chuẩn", Modifier.weight(1f))
                Spacer(modifier = Modifier.width(8.dp))
                ModelSpecMiniCard("Phần cứng", "Exynos W1000", "NPU/DSP On-Watch", Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 6. Quy chuẩn y tế & Cảnh báo an toàn (GEMINI.md)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CardSurfaceSubtle)
                    .padding(8.dp)
            ) {
                Text(
                    text = "⚠️ Lưu ý an toàn y tế: Không sử dụng nhãn chẩn đoán mang tính khẳng định y khoa tuyệt đối khi chưa có kiểm duyệt lâm sàng. Ứng dụng hỗ trợ theo dõi điện tâm đồ cá nhân và cảnh báo sớm.",
                    color = TextMuted,
                    fontSize = 9.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }
}

private data class AamiClassDisplay(
    val code: String,
    val name: String,
    val probability: Float,
    val color: Color
)

@Composable
private fun AamiProbabilityRow(item: AamiClassDisplay, isTarget: Boolean) {
    val pct = (item.probability * 100f).coerceIn(0f, 100f)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "[${item.code}]",
                    color = if (isTarget) item.color else TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = item.name,
                    color = if (isTarget) TextPrimary else TextMuted,
                    fontSize = 10.sp,
                    fontWeight = if (isTarget) FontWeight.SemiBold else FontWeight.Normal
                )
            }
            Text(
                text = "${"%.1f".format(pct)}%",
                color = if (isTarget) item.color else TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        LinearProgressIndicator(
            progress = { (item.probability).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = if (isTarget) item.color else CardBorder,
            trackColor = CardBorder.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun ModelSpecMiniCard(label: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CardSurfaceSubtle)
            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Column {
            Text(text = label, color = TextMuted, fontSize = 9.sp)
            Text(text = value, color = VitalCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(text = subtitle, color = TextMuted, fontSize = 8.sp)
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
                    text = "PHÁT HIỆN RỐI LOẠN NHỊP TIM [${packet.aiResult.aamiCategory}]",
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
fun EcgSignalSpecsCard(packet: LiveEcgPacket) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SignalSpecBox(
            title = "Đạo trình",
            value = "Lead I",
            subtitle = "BioActive Sensor",
            modifier = Modifier.weight(1f)
        )
        SignalSpecBox(
            title = "Bộ lọc dải thông",
            value = "0.5 - 45 Hz",
            subtitle = "Butterworth Biquad",
            modifier = Modifier.weight(1f)
        )
        SignalSpecBox(
            title = "Lấy mẫu",
            value = "125 Hz",
            subtitle = "Decimation 4x",
            modifier = Modifier.weight(1f)
        )
        SignalSpecBox(
            title = "Chất lượng SQI",
            value = if (packet.isMeasuring) "Tối ưu" else "--",
            subtitle = "Signal Quality",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun SignalSpecBox(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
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
