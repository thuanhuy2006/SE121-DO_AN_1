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
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.WarningOrange
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Biểu đồ ECG Cuộn Động Thời Gian Thực (Real-Time Rolling ECG Monitor)
 *
 * Tính năng chính:
 * 1. Bộ đệm trượt FIFO (Rolling Window): Tín hiệu trôi liên tục từ phải sang trái ở tốc độ 60 FPS.
 * 2. Trục thời gian thực (hh:mm:ss) tự động cập nhật theo nhịp giây.
 * 3. Đường Ngưỡng Cảnh Báo (Warning Threshold Line) phát sáng khi có biên độ bất thường.
 * 4. Đổ bóng diện tích dạng chuyển sắc (Area Fill Gradient) cao cấp chuẩn y tế.
 * 5. Con trỏ quét phát sáng (Leading Pulse Glow) ở đầu sóng mới nhất.
 * 6. Tự động đổi màu: Cyan/Xanh lá khi bình thường -> Đỏ cảnh báo khi AI phát hiện loạn nhịp.
 */
@Composable
fun RealtimeRollingEcgMonitor(
    packet: LiveEcgPacket,
    isSimulating: Boolean,
    modifier: Modifier = Modifier
) {
    val windowCapacity = 280 // Số điểm hiển thị trên khung nhìn (~2.5 giây tín hiệu)
    val displayBuffer = remember {
        mutableStateListOf<Float>().apply {
            repeat(windowCapacity) { add(0.5f) }
        }
    }

    // Thời gian thực để hiển thị trục X
    var currentTimeMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Quản lý hàng đợi nhận mẫu tín hiệu để đẩy mượt mà vào buffer
    val pendingSamples = remember { java.util.concurrent.ConcurrentLinkedQueue<Float>() }
    var lastWaveformRef by remember { mutableStateOf<List<Float>?>(null) }

    // Theo dõi khi có gói waveform mới từ Watch hoặc Simulation
    LaunchedEffect(packet.waveform) {
        if (packet.waveform !== lastWaveformRef && packet.waveform.isNotEmpty()) {
            lastWaveformRef = packet.waveform
            if (isSimulating) {
                // Trong chế độ mô phỏng, mỗi tick đưa vào mẫu mới nhất
                val latest = packet.waveform.lastOrNull() ?: 0.5f
                pendingSamples.offer(latest)
            } else {
                // Khi nhận từ đồng hồ thật (batch 187 điểm mỗi ~400ms):
                // Lấy các điểm mới (khoảng 50 điểm tương đương 400ms ở 125 Hz)
                val newCount = 45.coerceAtMost(packet.waveform.size)
                val chunk = packet.waveform.takeLast(newCount)
                chunk.forEach { pendingSamples.offer(it) }
            }
        }
    }

    // Coroutine động cơ cuộn 60 FPS (16ms/frame)
    LaunchedEffect(Unit) {
        while (isActive) {
            currentTimeMs = System.currentTimeMillis()

            if (!pendingSamples.isEmpty()) {
                // Tiêu thụ mẫu từ hàng đợi
                val sample = pendingSamples.poll() ?: 0.5f
                if (displayBuffer.size >= windowCapacity) {
                    displayBuffer.removeAt(0)
                }
                displayBuffer.add(sample)
            } else if (packet.bpm > 0 || isSimulating) {
                // Nếu chưa có mẫu mới nhưng đang đo: duy trì đường cơ sở ổn định
                val lastVal = displayBuffer.lastOrNull() ?: 0.5f
                val baselineRelax = lastVal + (0.5f - lastVal) * 0.1f
                if (displayBuffer.size >= windowCapacity) {
                    displayBuffer.removeAt(0)
                }
                displayBuffer.add(baselineRelax)
            }

            delay(16) // ~60 FPS
        }
    }

    // Nhịp tim nhấp nháy cho con trỏ quét
    val infiniteTransition = rememberInfiniteTransition(label = "PulseTransition")
    val pulseGlowScale by infiniteTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = if (packet.bpm > 0) 1.6f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (packet.bpm > 0) (60000 / packet.bpm).coerceIn(400, 1200) else 800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseGlowScale"
    )

    // Xác định trạng thái cảnh báo loạn nhịp
    val isAbnormal = !packet.aiResult.isNormal && packet.bpm > 0
    val themeColor by animateColorAsState(
        targetValue = if (isAbnormal) AlertRed else VitalCyan,
        animationSpec = tween(durationMillis = 350),
        label = "ThemeColor"
    )

    // Ngưỡng cảnh báo y khoa (0.82 tương đương sóng QRS cao bất thường hoặc nhịp thất)
    val warningThreshold = 0.82f
    val isCrossingThreshold = displayBuffer.takeLast(40).any { it >= warningThreshold }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(
                width = 1.2.dp,
                color = if (isAbnormal || isCrossingThreshold) AlertRed.copy(alpha = 0.7f) else CardBorder,
                shape = RoundedCornerShape(18.dp)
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
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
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
                        .background(Color(0xFF0C1624))
                        .border(1.dp, CardBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "25 mm/s • 10 mm/mV",
                        color = VitalCyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Màn hình Canvas chính (Medical Oscilloscope Grid)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF05080E))
                    .border(1.dp, Color(0xFF13222E), RoundedCornerShape(10.dp))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    // A. Vẽ lưới y tế (Medical Grid)
                    val majorRows = 5
                    val majorCols = 10
                    val gridColor = Color(0xFF0A1F22)
                    val minorGridColor = Color(0xFF071417)

                    // Lưới phụ (Sub-grid 5x5 bên trong mỗi ô lớn)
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

                    // C. Dựng đường sóng (Wave Path) và Vùng đổ bóng Gradient (Area Fill Path)
                    val stepX = w / (displayBuffer.size - 1).coerceAtLeast(1)
                    val wavePath = Path()
                    val areaPath = Path()

                    displayBuffer.forEachIndexed { index, value ->
                        val x = index * stepX
                        val y = h * (1f - value)
                        if (index == 0) {
                            wavePath.moveTo(x, y)
                            areaPath.moveTo(x, h) // Bắt đầu diện tích ở đáy
                            areaPath.lineTo(x, y)
                        } else {
                            wavePath.lineTo(x, y)
                            areaPath.lineTo(x, y)
                        }
                    }

                    // Khép kín vùng diện tích đổ bóng về mép phải và chân đáy
                    val lastX = (displayBuffer.size - 1) * stepX
                    val lastY = h * (1f - (displayBuffer.lastOrNull() ?: 0.5f))
                    areaPath.lineTo(lastX, h)
                    areaPath.close()

                    // D. Vẽ vùng đổ bóng Gradient hiện đại (Area Shading)
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                themeColor.copy(alpha = if (isAbnormal) 0.35f else 0.22f),
                                themeColor.copy(alpha = 0.06f),
                                Color.Transparent
                            ),
                            startY = h * 0.1f,
                            endY = h
                        )
                    )

                    // E. Vẽ đường nét sóng chính (Main Waveform Stroke)
                    drawPath(
                        path = wavePath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                themeColor.copy(alpha = 0.18f),
                                themeColor.copy(alpha = 0.65f),
                                themeColor,
                                themeColor
                            )
                        ),
                        style = Stroke(
                            width = 3.0f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )

                    // F. Con trỏ quét phát sáng ở đầu sóng (Leading Pulse Glow Point)
                    if (packet.bpm > 0 || isSimulating) {
                        // Vòng hào quang nhấp nháy theo nhịp tim
                        drawCircle(
                            color = themeColor.copy(alpha = 0.35f),
                            radius = 9f * pulseGlowScale,
                            center = Offset(lastX, lastY)
                        )
                        // Tâm điểm sáng trắng neon
                        drawCircle(
                            color = Color.White,
                            radius = 3.8f,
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
                    Text(text = "+1.0 mV", color = TextMuted.copy(alpha = 0.5f), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(28.dp))
                    Text(text = " 0.0 mV", color = TextMuted.copy(alpha = 0.5f), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(28.dp))
                    Text(text = "-0.5 mV", color = TextMuted.copy(alpha = 0.5f), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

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
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF090E17))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Lọc: Butterworth (0.5 - 45 Hz)",
                    color = TextMuted,
                    fontSize = 9.sp
                )
                Text(
                    text = "Lấy mẫu: 125 Hz (Downsample 4x)",
                    color = TextMuted,
                    fontSize = 9.sp
                )
                Text(
                    text = if (isAbnormal) "⚠️ LOẠN NHỊP" else "Đẳng điện ổn định",
                    color = if (isAbnormal) AlertRed else HealthyGreen,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
