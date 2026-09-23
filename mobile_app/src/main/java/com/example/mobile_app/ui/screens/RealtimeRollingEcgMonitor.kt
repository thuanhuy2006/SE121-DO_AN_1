package com.example.mobile_app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.LiveEcgPacket
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.TextSecondary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import com.example.mobile_app.ui.theme.WarningOrange
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Biểu đồ ECG Cuộn Động Thời Gian Thực (Real-Time Rolling ECG Monitor)
 * Thiết kế chuẩn thiết bị y tế hiện đại, hài hòa trên nền Card trắng sáng tinh tế
 */
@Composable
fun RealtimeRollingEcgMonitor(
    packet: LiveEcgPacket,
    isSimulating: Boolean,
    modifier: Modifier = Modifier
) {
    val isOffBody = packet.isOffBody
    val isContactActive = packet.isEcgLeadContact || isSimulating || packet.isSimulated
    val displayBuffer = remember(packet.waveform, packet.isMeasuring, isOffBody, isContactActive) {
        if (packet.isMeasuring && !isOffBody && isContactActive && packet.waveform.isNotEmpty()) {
            packet.waveform
        } else {
            List(187) { 0.5f }
        }
    }

    // Thời gian thực để hiển thị trục X
    var currentTimeMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            currentTimeMs = System.currentTimeMillis()
            delay(500)
        }
    }

    // Nhịp quét phát sáng cho con trỏ đầu sóng
    val infiniteTransition = rememberInfiniteTransition(label = "PulseTransition")
    val pulseGlowScale by infiniteTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = if (packet.isMeasuring && !isOffBody && isContactActive) 1.5f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseGlowScale"
    )

    // Xác định trạng thái cảnh báo loạn nhịp
    val isAbnormal = !packet.aiResult.isNormal && packet.isMeasuring && !isOffBody && isContactActive
    val warningThreshold = 0.82f
    val isCrossingThreshold = if (isOffBody || !isContactActive) false else displayBuffer.takeLast(40).any { it >= warningThreshold }

    val themeColor by animateColorAsState(
        targetValue = when {
            isOffBody -> TextMuted
            !isContactActive -> WarningOrange.copy(alpha = 0.7f)
            isAbnormal || isCrossingThreshold -> AlertRed
            else -> VitalCyan
        },
        animationSpec = tween(durationMillis = 350),
        label = "ThemeColor"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .border(
                width = 1.2.dp,
                color = if (isAbnormal || isCrossingThreshold) AlertRed.copy(alpha = 0.6f) else CardBorder,
                shape = RoundedCornerShape(20.dp)
            )
            .padding(14.dp)
    ) {
        Column {
            // 1. Tiêu đề & Badges trạng thái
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
                            .background(if (isAbnormal) AlertRed else HealthyGreen)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "ĐỒ THỊ ECG BIẾN THIÊN THỜI GIAN THỰC",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp
                        )
                        Text(
                            text = if (isSimulating) "Dòng chảy mô phỏng (Demo 60 FPS)" else "Kênh trực tiếp từ BioActive Sensor",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }

                // Badge tốc độ quét chuẩn y tế
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "25 mm/s • 10 mm/mV",
                        color = VitalCyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Màn hình Canvas chính (Khung hiển thị sóng Oscilloscope độ tương phản cao chuẩn y tế)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(165.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0A0F1D))
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    // A. Vẽ lưới y tế (Medical Grid)
                    val majorRows = 5
                    val majorCols = 10
                    val gridColor = Color(0xFF16253B)
                    val minorGridColor = Color(0xFF0F1B2C)

                    // Lưới phụ
                    val subRows = majorRows * 5
                    val subCols = majorCols * 5
                    for (r in 1 until subRows) {
                        val y = h * (r.toFloat() / subRows)
                        drawLine(color = minorGridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 0.6f)
                    }
                    for (c in 1 until subCols) {
                        val x = w * (c.toFloat() / subCols)
                        drawLine(color = minorGridColor, start = Offset(x, 0f), end = Offset(x, h), strokeWidth = 0.6f)
                    }

                    // Lưới chính
                    for (r in 1 until majorRows) {
                        val y = h * (r.toFloat() / majorRows)
                        drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1.1f)
                    }
                    for (c in 1 until majorCols) {
                        val x = w * (c.toFloat() / majorCols)
                        drawLine(color = gridColor, start = Offset(x, 0f), end = Offset(x, h), strokeWidth = 1.1f)
                    }

                    // B. Đường Ngưỡng Cảnh Báo (Warning Threshold Line)
                    val thresholdY = h * (1f - warningThreshold)
                    val thresholdColor = if (isCrossingThreshold || isAbnormal) AlertRed else WarningOrange.copy(alpha = 0.6f)
                    drawLine(
                        color = thresholdColor,
                        start = Offset(0f, thresholdY),
                        end = Offset(w, thresholdY),
                        strokeWidth = 1.4f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                    )

                    if (displayBuffer.size < 2) return@Canvas

                    // C. Dựng đường sóng (Wave Path) và Vùng đổ bóng Gradient
                    val stepX = w / (displayBuffer.size - 1).coerceAtLeast(1)
                    val wavePath = Path()
                    val areaPath = Path()

                    displayBuffer.forEachIndexed { index, value ->
                        val x = index * stepX
                        val y = h * (1f - value)
                        if (index == 0) {
                            wavePath.moveTo(x, y)
                            areaPath.moveTo(x, h)
                            areaPath.lineTo(x, y)
                        } else {
                            wavePath.lineTo(x, y)
                            areaPath.lineTo(x, y)
                        }
                    }

                    val lastX = (displayBuffer.size - 1) * stepX
                    val lastY = h * (1f - (displayBuffer.lastOrNull() ?: 0.5f))
                    areaPath.lineTo(lastX, h)
                    areaPath.close()

                    // D. Vẽ vùng đổ bóng Gradient hiện đại
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                themeColor.copy(alpha = if (isAbnormal) 0.35f else 0.22f),
                                themeColor.copy(alpha = 0.05f),
                                Color.Transparent
                            ),
                            startY = h * 0.1f,
                            endY = h
                        )
                    )

                    // E. Vẽ đường nét sóng chính
                    drawPath(
                        path = wavePath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                themeColor.copy(alpha = 0.25f),
                                themeColor.copy(alpha = 0.7f),
                                themeColor,
                                themeColor
                            )
                        ),
                        style = Stroke(
                            width = 2.8f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )

                    // F. Con trỏ quét phát sáng ở đầu sóng (Leading Pulse Glow Point)
                    if ((packet.isMeasuring || isSimulating) && !isOffBody && isContactActive) {
                        // Vòng hào quang nhấp nháy theo nhịp tim
                        drawCircle(
                            color = themeColor.copy(alpha = 0.4f),
                            radius = 9f * pulseGlowScale,
                            center = Offset(lastX, lastY)
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 3.6f,
                            center = Offset(lastX, lastY)
                        )
                    }
                }

                // Nhãn chỉ dẫn Ngưỡng Cảnh Báo góc trên phải bên trong Canvas
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isCrossingThreshold || isAbnormal) AlertRed else WarningOrange)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Ngưỡng Cảnh Báo (0.82)",
                        color = if (isCrossingThreshold || isAbnormal) AlertRed else WarningOrange.copy(alpha = 0.85f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Thang đo biên độ điện áp Y-Axis (bên trái Canvas)
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                ) {
                    Text(text = "+1.0 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(text = " 0.0 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(text = "-0.5 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                }

                // Lớp phủ cảnh báo trực quan khi tháo đồng hồ hoặc chưa chạm phím
                if (isOffBody) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xEA05080E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Text(
                                text = "⚠️ ĐỒNG HỒ ĐÃ THÁO KHỎI CỔ TAY",
                                color = AlertRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Vui lòng đeo lại đồng hồ để tiếp tục theo dõi ECG thời gian thực",
                                color = TextMuted,
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (packet.isMeasuring && !isContactActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xD905080E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Text(
                                text = "👆 CHẠM NGÓN TAY VÀO PHÍM TRÊN",
                                color = WarningOrange,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Giữ ngón tay trên điện cực kim loại để ghi nhận đạo trình ECG Lead I",
                                color = TextMuted,
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 3. Trục thời gian thực dạng chuỗi (Real-time Time-Series X-Axis)
            val timeSdf = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
            val tNow = currentTimeMs
            val tMinus1 = tNow - 1000L
            val tMinus2 = tNow - 2000L
            val tMinus3 = tNow - 2500L

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = timeSdf.format(Date(tMinus3)), color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text(text = timeSdf.format(Date(tMinus2)), color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text(text = timeSdf.format(Date(tMinus1)), color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(VitalCyan))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = timeSdf.format(Date(tNow)),
                        color = VitalCyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 4. Thanh ghi chú thông số kỹ thuật y khoa
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CardSurfaceSubtle)
                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Lọc: Butterworth (0.5 - 45 Hz)",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                Text(
                    text = "Lấy mẫu: 125 Hz",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                Text(
                    text = when {
                        isAbnormal -> "⚠️ LOẠN NHỊP"
                        isOffBody -> "⚠️ ĐÃ THÁO ĐỒNG HỒ"
                        !isContactActive -> "Chờ điện cực"
                        else -> "Đẳng điện ổn định"
                    },
                    color = when {
                        isAbnormal || isOffBody -> AlertRed
                        !isContactActive -> WarningOrange
                        else -> HealthyGreen
                    },
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
