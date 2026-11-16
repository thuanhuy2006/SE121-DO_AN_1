package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiPillBadge
import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import com.example.mobile_app.data.AbnormalBeatMarker
import com.example.mobile_app.ui.theme.FusionPurple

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
import androidx.compose.ui.unit.Dp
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
    modifier: Modifier = Modifier
) {
    val isOffBody = packet.isOffBody
    val isContactActive = packet.isEcgLeadContact || packet.isSimulated
    val isActivelyStreaming = packet.isWatchConnected && packet.isMeasuring && !isOffBody && isContactActive

    val flatBaseline = remember { List(360) { 0.5f } }
    val wavePath = remember { Path() }
    val areaPath = remember { Path() }

    val displayBuffer = remember(packet.waveform, isOffBody) {
        if (!isOffBody && packet.waveform.isNotEmpty()) {
            packet.waveform
        } else {
            flatBaseline
        }
    }

    // Chỉ cập nhật đồng hồ trục X mỗi 1 giây KHI đang thực sự nhận luồng đo (tránh recompose ngầm khi nghỉ)
    var currentTimeMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(isActivelyStreaming) {
        currentTimeMs = System.currentTimeMillis()
        while (isActive && isActivelyStreaming) {
            delay(1000)
            currentTimeMs = System.currentTimeMillis()
        }
    }

    // Tính độ nở con trỏ đầu sóng theo nhịp gói tin thực tế (~10 FPS khi đo, 0 FPS khi nghỉ),
    // loại bỏ hoàn toàn infiniteRepeatable 60-120 FPS gây nóng GPU/CPU điện thoại
    val pulseGlowScale = if (isActivelyStreaming && displayBuffer.size > 10) {
        1.0f + 0.4f * kotlin.math.abs(kotlin.math.sin((packet.timestamp % 900L) / 900.0 * Math.PI)).toFloat()
    } else {
        1.0f
    }

    val colors = OneUiTheme.colors
    // Xác định trạng thái cảnh báo loạn nhịp
    val isAbnormal = !packet.aiResult.isNormal && !isOffBody
    val ecgAccentColor = colors.ecgCoral

    val themeColor by animateColorAsState(
        targetValue = when {
            isOffBody -> colors.textMuted
            isAbnormal -> colors.alert
            else -> ecgAccentColor
        },
        animationSpec = tween(durationMillis = 350),
        label = "ThemeColor"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(
                width = 1.2.dp,
                color = if (isAbnormal) colors.alert.copy(alpha = 0.6f) else colors.cardBorder,
                shape = RoundedCornerShape(20.dp)
            )
            .padding(14.dp)
    ) {
        Column {
            // 1. Tiêu đề & Badges trạng thái (Không hiển thị BPM)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isAbnormal) colors.alert else ecgAccentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ĐỒ THỊ SÓNG ECG (LEAD I)",
                    color = colors.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.3.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Màn hình Canvas chính (Khung hiển thị sóng Oscilloscope độ tương phản cao chuẩn y tế)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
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

                    if (displayBuffer.size < 2) return@Canvas

                    // C. Dựng đường sóng (Wave Path) và Vùng đổ bóng Gradient (tái sử dụng Path chống cấp phát GC)
                    val stepX = w / (displayBuffer.size - 1).coerceAtLeast(1)
                    wavePath.rewind()
                    areaPath.rewind()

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
                    if (!isOffBody && displayBuffer.size > 10) {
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



                // Thang đo biên độ điện áp Y-Axis (Lead I chuẩn hóa)
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                ) {
                    Text(text = "+0.5 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(text = " 0.0 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(text = "-0.2 mV", color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                }

                // Lớp phủ cảnh báo trực quan khi tháo đồng hồ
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
                                color = colors.textMuted,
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
                Text(text = timeSdf.format(Date(tMinus3)), color = colors.textMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text(text = timeSdf.format(Date(tMinus2)), color = colors.textMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text(text = timeSdf.format(Date(tMinus1)), color = colors.textMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(colors.vitalCyan))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = timeSdf.format(Date(tNow)),
                        color = colors.vitalCyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}


/**
 * Hiển thị toàn bộ dải sóng ECG 30 giây (Lead I) thu nhận từ đồng hồ
 * theo chuẩn giấy kẻ ô y tế của Samsung Health Monitor,
 * thích ứng hoàn hảo giữa Chế độ Sáng và Chế độ Tối (One UI AMOLED).
 */
@Composable
fun FullSessionEcgViewer(
    waveform: List<Float>,
    abnormalBeats: List<AbnormalBeatMarker> = emptyList(),
    modifier: Modifier = Modifier,
    showDetails: Boolean = true,
    chartHeight: Dp = if (showDetails) 190.dp else 250.dp,
    onBeatSelected: ((AbnormalBeatMarker) -> Unit)? = null
) {
    if (waveform.isEmpty()) return

    val colors = OneUiTheme.colors
    val scrollState = rememberScrollState()
    val totalSamples = waveform.size
    val durationSeconds = (totalSamples / 180f).coerceAtLeast(1f)
    val canvasWidthDp = maxOf(340.dp, (durationSeconds * 52).dp)

    val content = @Composable {
        if (showDetails) {
            // Tiêu đề & Thông tin dải sóng
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (abnormalBeats.isNotEmpty()) colors.alert else colors.success)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "DẢI SÓNG ECG 30S (LEAD I)",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.4.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = "${totalSamples} mẫu • ${String.format(Locale.US, "%.1f", durationSeconds)}s",
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Chú thích nhãn phân loại (Legend) với FlowRow linh hoạt
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(colors.ecgCoral))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng Lead I", color = colors.textSecondary, fontSize = 10.sp)
                }
                if (abnormalBeats.any { it.aamiClass == "V" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(colors.alert))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "PVC (Thất)", color = colors.alert, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (abnormalBeats.any { it.aamiClass == "S" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(colors.warning))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "SVEB (Trên thất)", color = colors.warning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (abnormalBeats.any { it.aamiClass == "F" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(colors.purple))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Fusion", color = colors.purple, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }

        // Khung Giấy Kẻ Ô Y Tế Cuộn Ngang (Medical Paper Grid Canvas)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.ecgPaperBg)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                .horizontalScroll(scrollState)
        ) {
            Canvas(
                modifier = Modifier
                    .width(canvasWidthDp)
                    .fillMaxHeight()
            ) {
                val w = size.width
                val h = size.height

                // 1. Vẽ lưới ô milimet y tế chuẩn Samsung Health Monitor
                val majorColor = colors.ecgGridMajor
                val minorColor = colors.ecgGridMinor

                val seconds = durationSeconds.toInt().coerceAtLeast(1)
                for (s in 0..seconds) {
                    val secX = w * (s / durationSeconds)
                    drawLine(color = majorColor, start = Offset(secX, 0f), end = Offset(secX, h), strokeWidth = 1.2f)
                    for (sub in 1..4) {
                        val subX = secX + (w / durationSeconds) * (sub / 5f)
                        if (subX < w) {
                            drawLine(color = minorColor, start = Offset(subX, 0f), end = Offset(subX, h), strokeWidth = 0.6f)
                        }
                    }
                }
                for (r in 1..4) {
                    val y = h * (r / 5f)
                    drawLine(color = majorColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 0.9f)
                }

                val stepX = w / (totalSamples - 1).coerceAtLeast(1)

                // 2. Vẽ dải Highlight và cờ nhận diện các nhịp ngoại tâm thu
                abnormalBeats.forEach { beat ->
                    val peakX = beat.peakSampleIndex * stepX
                    val startX = (beat.peakSampleIndex - 45).coerceAtLeast(0) * stepX
                    val endX = (beat.peakSampleIndex + 55).coerceAtMost(totalSamples - 1) * stepX
                    val hlWidth = (endX - startX).coerceAtLeast(14f)

                    val hlColor = when (beat.aamiClass) {
                        "V" -> colors.alert
                        "S" -> colors.warning
                        "F" -> colors.purple
                        else -> colors.textMuted
                    }

                    // Vùng mờ highlight
                    drawRect(
                        color = hlColor.copy(alpha = 0.20f),
                        topLeft = Offset(startX, 0f),
                        size = androidx.compose.ui.geometry.Size(hlWidth, h)
                    )
                    // Viền dải highlight
                    drawRect(
                        color = hlColor.copy(alpha = 0.70f),
                        topLeft = Offset(startX, 0f),
                        size = androidx.compose.ui.geometry.Size(hlWidth, h),
                        style = Stroke(width = 1.2f)
                    )
                    // Vạch gióng đỉnh R đứt nét
                    drawLine(
                        color = hlColor,
                        start = Offset(peakX, 0f),
                        end = Offset(peakX, h),
                        strokeWidth = 1.6f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    )
                }

                // 3. Đường sóng chính Lead I
                val wavePath = Path()
                waveform.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = h * (1f - v.coerceIn(0.02f, 0.98f))
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                drawPath(
                    path = wavePath,
                    color = colors.ecgCoral,
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        if (showDetails) {
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "← Vuốt ngang để kiểm tra toàn bộ 30 giây →",
                    color = colors.textMuted,
                    fontSize = 10.5.sp
                )
                if (abnormalBeats.isNotEmpty()) {
                    Text(
                        text = "⚠️ Phát hiện ${abnormalBeats.size} nhịp ngoại tâm thu",
                        color = colors.alert,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Text(
                        text = "✓ 100% nhịp xoang đều đặn",
                        color = colors.success,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showDetails) {
        OneUiCard(
            modifier = modifier,
            cornerRadius = 24.dp
        ) {
            content()
        }
    } else {
        Box(modifier = modifier) {
            content()
        }
    }
}

/**
 * Thẻ trạng thái trực tiếp hiển thị khi Galaxy Watch 7 đang tiến hành đo 30 giây
 * Thiết kế chuẩn Samsung One UI với thanh tiến trình viên thuốc bo tròn 50%.
 */
@Composable
fun WatchMeasuringProgressCard(
    packet: LiveEcgPacket,
    modifier: Modifier = Modifier
) {
    val colors = OneUiTheme.colors
    val progress = (packet.sessionElapsedSeconds.toFloat() / packet.sessionTargetSeconds.coerceAtLeast(1)).coerceIn(0f, 1f)

    OneUiCard(
        modifier = modifier,
        cornerRadius = 24.dp,
        borderColor = colors.ecgCoral.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.ecgCoral)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ĐANG ĐO TRÊN GALAXY WATCH 7",
                    color = colors.ecgCoral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
            }

            Text(
                text = "${packet.sessionElapsedSeconds}s / ${packet.sessionTargetSeconds}s",
                color = colors.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Thanh tiến trình dạng viên thuốc bo tròn 50%
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(colors.cardSubtle)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(colors.ecgCoral, Color(0xFFFF8566))
                        )
                    )
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (packet.isEcgLeadContact) "BioActive: Đang đo tín hiệu Lead I..." else "Vui lòng giữ yên ngón tay trên phím...",
                color = colors.textSecondary,
                fontSize = 12.sp
            )
            if (packet.bpm > 0) {
                Text(
                    text = "♥ ${packet.bpm} BPM",
                    color = colors.alert,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "ℹ️ Đồng hồ đang phân tích trực tiếp trên vi xử lý Exynos W1000. Kết quả tóm tắt sẽ hiện trên cổ tay trước, sau đó toàn bộ dải sóng 30s sẽ được chuyển sang điện thoại.",
            color = colors.textMuted,
            fontSize = 10.5.sp,
            lineHeight = 15.sp
        )
    }
}
