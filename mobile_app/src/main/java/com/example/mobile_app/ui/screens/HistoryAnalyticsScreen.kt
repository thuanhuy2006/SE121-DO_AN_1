package com.example.mobile_app.ui.screens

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalDarkBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.WarningOrange

@Composable
fun HistoryAnalyticsScreen(
    summary: DailyHeartSummary,
    events: List<ArrhythmiaEvent>,
    onSelectEvent: (ArrhythmiaEvent) -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg)
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        // Tiêu đề
        Text(
            text = "LỊCH SỬ & PHÂN TÍCH TIM MẠCH",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "Dữ liệu thống kê tổng hợp từ cảm biến BioActive",
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 1. Thẻ tóm tắt chỉ số trong ngày
        DailySummaryCard(summary = summary)

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Biểu đồ xu hướng nhịp tim 24h
        DailyTrendChartCard(summary = summary)

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Phân bố các loại nhịp tim theo phân loại 1D-CNN
        ArrhythmiaBreakdownCard(summary = summary)

        Spacer(modifier = Modifier.height(16.dp))

        // 4. Danh sách sự kiện loạn nhịp phát hiện được
        ArrhythmiaEventLogsSection(
            events = events,
            onSelectEvent = onSelectEvent
        )

        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
fun DailySummaryCard(summary: DailyHeartSummary) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Column {
            Text(
                text = "THỐNG KÊ NHỊP TIM (HÔM NAY)",
                color = VitalCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricColumn(title = "Thấp nhất", value = "${summary.minBpm} BPM", color = VitalCyan)
                MetricColumn(title = "Trung bình", value = "${summary.avgBpm} BPM", color = HealthyGreen)
                MetricColumn(title = "Cao nhất", value = "${summary.maxBpm} BPM", color = AlertRed)
                MetricColumn(title = "HRV", value = "${summary.hrvRmssdMs} ms", color = Color.White)
            }
        }
    }
}

@Composable
fun MetricColumn(title: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = title, color = TextMuted, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = value, color = color, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun DailyTrendChartCard(summary: DailyHeartSummary) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "XU HƯỚNG NHỊP TIM 24 GIỜ",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(text = "Đơn vị: BPM", color = TextMuted, fontSize = 11.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Canvas vẽ biểu đồ cột đơn giản
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val width = size.width
                    val height = size.height
                    val data = summary.hourlyBpmTrend
                    val barWidth = width / (data.size * 2f)

                    val maxVal = 140f
                    val minVal = 40f

                    data.forEachIndexed { index, pair ->
                        val bpm = pair.second.toFloat()
                        val normalized = ((bpm - minVal) / (maxVal - minVal)).coerceIn(0.1f, 1f)
                        val barHeight = height * normalized * 0.85f

                        val x = index * (width / data.size) + barWidth / 2f
                        val y = height - barHeight

                        drawRoundRect(
                            color = if (bpm > 100) AlertRed else if (bpm in 60f..100f) HealthyGreen else VitalCyan,
                            topLeft = Offset(x, y),
                            size = Size(barWidth, barHeight),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                        )
                    }
                }
            }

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
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Column {
            Text(
                text = "PHÂN BỐ CÁC LOẠI NHỊP TIM (1D-CNN CLASSIFIER)",
                color = Color.White,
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

            Spacer(modifier = Modifier.height(8.dp))

            ArrhythmiaBarItem(
                label = "Ngoại tâm thu thất (PVC - V)",
                count = summary.pvcCount,
                percent = pvcPct,
                color = AlertRed
            )

            Spacer(modifier = Modifier.height(8.dp))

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
            Text(text = label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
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
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${events.size} sự kiện",
                color = VitalCyan,
                fontSize = 11.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (events.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CardSurface)
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Không ghi nhận loạn nhịp bất thường",
                    color = HealthyGreen,
                    fontSize = 12.sp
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

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(12.dp)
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
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Thời điểm: ${event.timeFormatted} • Nhịp tim: ${event.bpm} BPM",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${"%.1f".format(event.confidence)}%",
                    color = tagColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Chi tiết >",
                    color = VitalCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
