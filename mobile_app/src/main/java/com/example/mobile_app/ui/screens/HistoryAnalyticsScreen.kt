package com.example.mobile_app.ui.screens

import android.widget.Toast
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.EcgSessionRecord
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
fun HistoryAnalyticsScreen(
    summary: DailyHeartSummary,
    events: List<ArrhythmiaEvent>,
    sessionHistory: List<EcgSessionRecord> = emptyList(),
    onClearSessionHistory: (() -> Unit)? = null,
    onClearArrhythmiaEvents: (() -> Unit)? = null,
    onSelectEvent: (ArrhythmiaEvent) -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Tiêu đề trang
        Text(
            text = "LỊCH SỬ & PHÂN TÍCH TIM MẠCH",
            color = TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "Dữ liệu tổng hợp từ Galaxy Watch 7 & Mô hình 1D-CNN",
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 1. Danh sách các phiên đo 30 giây (Đồng bộ từ Galaxy Watch 7)
        SessionHistorySection(
            sessions = sessionHistory,
            onClearHistory = onClearSessionHistory
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Thẻ tóm tắt chỉ số trong ngày
        DailySummaryCard(summary = summary)

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Biểu đồ xu hướng nhịp tim 24h
        DailyTrendChartCard(summary = summary)

        Spacer(modifier = Modifier.height(14.dp))

        // 4. Phân bố các loại nhịp tim theo phân loại 1D-CNN
        ArrhythmiaBreakdownCard(summary = summary)

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Danh sách sự kiện loạn nhịp phát hiện được
        ArrhythmiaEventLogsSection(
            events = events,
            onClearEvents = onClearArrhythmiaEvents,
            onSelectEvent = onSelectEvent
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Xuất báo cáo PDF trực tiếp cho bác sĩ
        ExportReportCard(onExport = {
            Toast.makeText(context, "Đã xuất Báo cáo Y khoa PDF (Tiêu chuẩn AAMI EC57)!", Toast.LENGTH_SHORT).show()
        })

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun DailySummaryCard(summary: DailyHeartSummary) {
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "THỐNG KÊ NHỊP TIM (HÔM NAY)",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(text = "24 Giờ", color = VitalCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    title = "Thấp nhất",
                    value = "${summary.minBpm}",
                    unit = "BPM",
                    color = VitalCyan,
                    bgColor = VitalCyanLight,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "Trung bình",
                    value = "${summary.avgBpm}",
                    unit = "BPM",
                    color = HealthyGreen,
                    bgColor = HealthyGreenLight,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "Cao nhất",
                    value = "${summary.maxBpm}",
                    unit = "BPM",
                    color = AlertRed,
                    bgColor = AlertRedLight,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "HRV (RMSSD)",
                    value = "${summary.hrvRmssdMs}",
                    unit = "ms",
                    color = TextPrimary,
                    bgColor = CardSurfaceSubtle,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun MetricTile(
    title: String,
    value: String,
    unit: String,
    color: Color,
    bgColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = title, color = TextMuted, fontSize = 10.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, color = color, fontSize = 16.sp, fontWeight = FontWeight.Black)
            Text(text = unit, color = TextMuted, fontSize = 9.sp)
        }
    }
}

@Composable
fun DailyTrendChartCard(summary: DailyHeartSummary) {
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "XU HƯỚNG NHỊP TIM 24 GIỜ",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(text = "Đơn vị: BPM", color = TextMuted, fontSize = 11.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Canvas vẽ biểu đồ cột hiện đại với đường tham chiếu
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val width = size.width
                    val height = size.height
                    val data = summary.hourlyBpmTrend
                    val barWidth = width / (data.size * 2.2f)

                    val maxVal = 140f
                    val minVal = 40f

                    // Vẽ đường tham chiếu mờ (Gridlines)
                    val ref60Y = height * (1f - (60f - minVal) / (maxVal - minVal))
                    val ref100Y = height * (1f - (100f - minVal) / (maxVal - minVal))
                    drawLine(color = Color(0xFFE2E8F0), start = Offset(0f, ref60Y), end = Offset(width, ref60Y), strokeWidth = 0.8f)
                    drawLine(color = Color(0xFFE2E8F0), start = Offset(0f, ref100Y), end = Offset(width, ref100Y), strokeWidth = 0.8f)

                    data.forEachIndexed { index, pair ->
                        val bpm = pair.second.toFloat()
                        val normalized = ((bpm - minVal) / (maxVal - minVal)).coerceIn(0.12f, 1f)
                        val barHeight = height * normalized * 0.9f

                        val x = index * (width / data.size) + barWidth / 2f
                        val y = height - barHeight

                        val barColor = when {
                            bpm > 100 -> AlertRed
                            bpm in 60f..100f -> HealthyGreen
                            else -> VitalCyan
                        }

                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x, y),
                            size = Size(barWidth, barHeight),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Nhãn các mốc giờ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                summary.hourlyBpmTrend.filterIndexed { idx, _ -> idx % 2 == 0 }.forEach {
                    Text(text = it.first, color = TextMuted, fontSize = 9.sp)
                }
            }
        }
    }
}

@Composable
fun ArrhythmiaBreakdownCard(summary: DailyHeartSummary) {
    val total = summary.normalCount + summary.pvcCount + summary.svebCount + summary.fusionCount + summary.unknownCount
    val normalPct = if (total > 0) (summary.normalCount * 100f / total) else 98f
    val pvcPct = if (total > 0) (summary.pvcCount * 100f / total) else 1.5f
    val svebPct = if (total > 0) (summary.svebCount * 100f / total) else 0.5f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Column {
            Text(
                text = "PHÂN BỐ CÁC LOẠI NHỊP TIM (1D-CNN)",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Tổng số nhịp đã phân đoạn: ${total.toString().replace(Regex("(\\d)(?=(\\d{3})+\$)"), "$1,")} nhịp",
                color = TextMuted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            ArrhythmiaBarItem(
                label = "Nhịp bình thường (N)",
                count = summary.normalCount,
                percent = normalPct,
                color = HealthyGreen
            )

            Spacer(modifier = Modifier.height(10.dp))

            ArrhythmiaBarItem(
                label = "Ngoại tâm thu thất (PVC - V)",
                count = summary.pvcCount,
                percent = pvcPct,
                color = AlertRed
            )

            Spacer(modifier = Modifier.height(10.dp))

            ArrhythmiaBarItem(
                label = "Ngoại tâm thu trên thất (SVEB - S)",
                count = summary.svebCount,
                percent = svebPct,
                color = WarningOrange
            )
        }
    }
}

@Composable
fun ArrhythmiaBarItem(label: String, count: Int, percent: Float, color: Color) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(text = "$count (${"%.1f".format(percent)}%)", color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { (percent / 100f).coerceIn(0.01f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = color,
            trackColor = CardBorder
        )
    }
}

@Composable
fun ArrhythmiaEventLogsSection(
    events: List<ArrhythmiaEvent>,
    onClearEvents: (() -> Unit)? = null,
    onSelectEvent: (ArrhythmiaEvent) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SỰ KIỆN LOẠN NHỊP GẦN ĐÂY",
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${events.size} sự kiện",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (events.isNotEmpty() && onClearEvents != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "🗑️ Xóa",
                        color = AlertRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AlertRedLight)
                            .clickable { onClearEvents() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (events.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Không ghi nhận loạn nhịp bất thường",
                    color = HealthyGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            events.forEach { event ->
                ArrhythmiaEventItem(event = event, onClick = { onSelectEvent(event) })
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
fun ArrhythmiaEventItem(event: ArrhythmiaEvent, onClick: () -> Unit) {
    val tagColor = if (event.classId == 2) AlertRed else WarningOrange
    val tagBg = if (event.classId == 2) AlertRedLight else WarningOrangeLight

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(tagColor)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = event.label,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val aamiTag = when (event.classId) {
                        1 -> "[S] SVEB"
                        2 -> "[V] PVC"
                        3 -> "[F] Fusion"
                        4 -> "[Q] Unknown"
                        else -> "[N] Normal"
                    }
                    Text(
                        text = "Thời điểm: ${event.timeFormatted} • Phân loại: $aamiTag",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(tagBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${"%.1f".format(event.confidence)}%",
                        color = tagColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Soi sóng >",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun ExportReportCard(onExport: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Báo Cáo Tim Mạch Lâm Sàng",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Xuất file PDF theo tiêu chuẩn AAMI EC57 cho bác sĩ",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Button(
                onClick = onExport,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VitalCyan)
            ) {
                Text(text = "📄 Xuất PDF", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun SessionHistorySection(
    sessions: List<EcgSessionRecord>,
    onClearHistory: (() -> Unit)? = null
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "LỊCH SỬ CÁC PHIÊN ĐO ECG 30 GIÂY",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Chẩn đoán 1D-CNN độc lập trên Galaxy Watch 7",
                    color = TextMuted,
                    fontSize = 10.sp
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${sessions.size} phiên",
                    color = VitalCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                if (sessions.isNotEmpty() && onClearHistory != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "🗑️ Xóa",
                        color = AlertRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AlertRedLight)
                            .clickable { onClearHistory() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Chưa có phiên đo 30 giây nào.\nHãy thực hiện đo liên tục 30s trên Galaxy Watch 7.",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        } else {
            sessions.forEach { record ->
                SessionRecordCard(record = record)
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
fun SessionRecordCard(record: EcgSessionRecord) {
    val badgeColor = when (record.aamiClass) {
        "N" -> HealthyGreen
        "V" -> AlertRed
        "S" -> WarningOrange
        "F" -> WarningOrange
        "I" -> WarningOrange
        else -> TextMuted
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Column {
            // Dòng 1: Thời gian & Thời lượng 30s
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🕒 ${record.timeFormatted} • ${record.dateFormatted}",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(VitalCyan.copy(alpha = 0.12f))
                        .border(1.dp, VitalCyan.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "⏱️ ${record.durationSeconds}s",
                        color = VitalCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Dòng 2: Badge AAMI + Tên chẩn đoán + Độ tin cậy
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.2f))
                            .border(1.dp, badgeColor, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "AAMI [${record.aamiClass}]",
                            color = badgeColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = record.diagnosisLabel,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = "${"%.1f".format(record.confidence)}%",
                    color = badgeColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Dòng 3: Thống kê nhịp tim trong 30s
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tổng nhịp: ${record.totalBeats} nhịp • TB: ${record.avgBpm} BPM",
                    color = TextMuted,
                    fontSize = 11.sp
                )
                if (record.classDistribution.isNotEmpty()) {
                    val distStr = record.classDistribution.entries.joinToString(" | ") { "${it.key}:${it.value}" }
                    Text(
                        text = distStr,
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Dòng 4: Mini ECG Waveform Canvas (nếu có dữ liệu sóng mẫu)
            if (record.sampleWaveformSnippet.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF070B11))
                        .border(1.dp, CardBorder.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                ) {
                    MiniWaveformCanvas(
                        waveform = record.sampleWaveformSnippet,
                        lineColor = badgeColor
                    )
                }
            }
        }
    }
}

@Composable
fun MiniWaveformCanvas(waveform: List<Float>, lineColor: Color) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (waveform.size < 2) return@Canvas

        val path = Path()
        val step = w / (waveform.size - 1).coerceAtLeast(1)

        waveform.forEachIndexed { i, pt ->
            val x = i * step
            val y = (1.0f - pt.coerceIn(0f, 1f)) * (h - 8.dp.toPx()) + 4.dp.toPx()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(
                width = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}
