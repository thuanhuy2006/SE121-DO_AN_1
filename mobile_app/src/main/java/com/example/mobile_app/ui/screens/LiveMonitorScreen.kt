package com.example.mobile_app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.SymptomBadgesRow
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiPillBadge
import com.example.mobile_app.ui.components.OneUiPillButton
import com.example.mobile_app.ui.theme.OneUiTheme

@Composable
fun LiveMonitorScreen(
    packet: LiveEcgPacket? = null,
    latestSession: EcgSessionRecord? = null,
    sessionHistory: List<EcgSessionRecord> = emptyList(),
    dailySummary: DailyHeartSummary = DailyHeartSummary()
) {
    val scrollState = rememberScrollState()
    var inspectingSession by remember { mutableStateOf<EcgSessionRecord?>(null) }
    val colors = OneUiTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Tiêu đề One UI tinh gọn
        OneUiLargeHeader(
            title = "Điện tâm đồ",
            subtitle = if (latestSession != null) "Phiên đo gần nhất: ${latestSession.timeFormatted}" else "Sẵn sàng nhận kết quả từ Galaxy Watch"
        )

        // 1. Thẻ kết quả phiên đo gần nhất (Bao gồm dải sóng ECG 30s)
        if (latestSession != null) {
            LatestSessionReportCard(
                session = latestSession,
                onInspect = { inspectingSession = latestSession }
            )
        } else {
            EmptyLatestReportCard()
        }

        // 2. Thống kê nhanh từ lịch sử đo (nếu có dữ liệu)
        if (sessionHistory.isNotEmpty()) {
            QuickHistorySummaryCard(
                sessionCount = sessionHistory.size,
                dailySummary = dailySummary
            )
        }

        // 3. Khuyến cáo an toàn y tế ngắn gọn chuẩn GEMINI.md
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "ℹ️", fontSize = 14.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Kết quả Lead I mang tính sàng lọc tham khảo, không thay thế chẩn đoán y khoa chuyên sâu.",
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    inspectingSession?.let { session ->
        BeatInspectorScreen(
            session = session,
            onDismiss = { inspectingSession = null }
        )
    }
}

@Composable
private fun LatestSessionReportCard(
    session: EcgSessionRecord,
    onInspect: () -> Unit
) {
    val colors = OneUiTheme.colors
    val isInconclusive = session.aamiClass == "I" || session.diagnosisLabel.contains("Không thể kết luận")
    val isNormal = session.isNormal && !isInconclusive
    val accentColor = when {
        isInconclusive -> colors.warning
        isNormal -> colors.success
        else -> colors.alert
    }
    val badgeBg = when {
        isInconclusive -> colors.warningBg
        isNormal -> colors.successBg
        else -> colors.alertBg
    }

    OneUiCard(
        cornerRadius = 24.dp,
        borderColor = accentColor.copy(alpha = 0.35f)
    ) {
        // Hàng 1: Tiêu đề nhỏ + Ngày giờ đo
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "KẾT QUẢ ĐO GẦN NHẤT",
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            Text(
                text = "${session.timeFormatted} • ${session.dateFormatted}",
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Hàng 2: Hero Metric BPM + Pill Badge kết luận nhịp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${session.avgBpm}",
                    color = colors.textPrimary,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-1).sp
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "BPM",
                    color = colors.ecgCoral,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(bottom = 7.dp)
                )
            }

            OneUiPillBadge(
                text = if (isNormal) "✓ Nhịp xoang" else "⚠️ AAMI [${session.aamiClass}]",
                backgroundColor = badgeBg,
                textColor = accentColor
            )
        }

        // Hàng 3: Kết luận chẩn đoán ngắn gọn
        Text(
            text = session.diagnosisLabel,
            color = accentColor,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Hàng Sàng lọc Rung nhĩ (AFib) chuyên biệt
        val isAfibDetected = session.isAfib
        val afibPct = "%.1f".format(session.afibProbability * 100)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isAfibDetected) colors.alertBg else colors.cardSubtle)
                .border(
                    1.dp,
                    if (isAfibDetected) colors.alert.copy(alpha = 0.5f) else colors.cardBorder,
                    RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isAfibDetected) "⚠️" else "✓",
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = if (isAfibDetected) "Dấu hiệu nghi ngờ Rung nhĩ (AFib)" else "Sàng lọc Rung nhĩ (AFib): Nguy cơ thấp",
                    color = if (isAfibDetected) colors.alert else colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "$afibPct%",
                color = if (isAfibDetected) colors.alert else colors.vitalCyan,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Black
            )
        }

        if (session.symptoms.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            SymptomBadgesRow(symptoms = session.symptoms)
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Hàng 4: 4 chỉ số sinh tồn chính dạng bảng súc tích
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SummaryMetricColumn("ĐỘ TIN CẬY", "${"%.0f".format(session.confidence)}%", colors.vitalCyan)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("SỐ NHỊP (30S)", "${session.totalBeats}", colors.textPrimary)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("HRV RMSSD", if (session.rmssdMs > 0) "${session.rmssdMs} ms" else "--", colors.purple)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("CHẤT LƯỢNG", "SQI ${session.sqiScore}%", colors.success)
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Hàng 5: Đồ thị dải sóng ECG 30s (giữ nguyên dải sóng theo yêu cầu)
        if (session.fullWaveform.isNotEmpty()) {
            FullSessionEcgViewer(
                waveform = session.fullWaveform,
                abnormalBeats = session.abnormalBeats
            )
        } else if (session.sampleWaveformSnippet.size >= 10) {
            SampleWaveformBox(session = session, accentColor = accentColor)
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Nút mở Báo cáo phân tích chi tiết
        OneUiPillButton(
            text = "XEM PHÂN TÍCH CHI TIẾT",
            onClick = onInspect,
            isPrimary = true
        )
    }
}

@Composable
private fun SampleWaveformBox(
    session: EcgSessionRecord,
    accentColor: Color
) {
    val colors = OneUiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.ecgPaperBg)
            .border(1.dp, colors.ecgGridMajor, RoundedCornerShape(14.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Phức hợp QRS mẫu (200 điểm @ 360 Hz)",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Đỉnh R tại mẫu 90",
                color = colors.textMuted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            val pts = session.sampleWaveformSnippet
            val w = size.width
            val h = size.height
            val rPeakX = w * (90f / pts.size.coerceAtLeast(1))
            drawLine(
                color = Color(0xFFFFB4A9),
                start = Offset(rPeakX, 0f),
                end = Offset(rPeakX, h),
                strokeWidth = 1.5f
            )
            val stepX = w / (pts.size - 1).coerceAtLeast(1)
            val path = Path()
            pts.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = h * (1f - v.coerceIn(0f, 1f))
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = accentColor,
                style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
private fun EmptyLatestReportCard() {
    val colors = OneUiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(22.dp))
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = "⌚", fontSize = 36.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Chưa có kết quả đo",
            color = colors.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = "Hãy thực hiện đo ECG 30 giây trên Galaxy Watch 7. Sau khi hoàn thành, kết quả sẽ tự động hiển thị tại đây.",
            color = colors.textSecondary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun QuickHistorySummaryCard(
    sessionCount: Int,
    dailySummary: DailyHeartSummary
) {
    val colors = OneUiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "TỔNG QUAN LỊCH SỬ",
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QuickStatBox(
                title = "TỔNG PHIÊN",
                value = "$sessionCount",
                color = colors.vitalCyan,
                modifier = Modifier.weight(1f)
            )
            QuickStatBox(
                title = "NHỊP XOANG",
                value = "${"%.0f".format(dailySummary.normalRatioPercent)}%",
                color = colors.success,
                modifier = Modifier.weight(1f)
            )
            QuickStatBox(
                title = "BPM TRUNG BÌNH",
                value = if (dailySummary.avgBpm > 0) "${dailySummary.avgBpm}" else "--",
                color = colors.ecgCoral,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickStatBox(
    title: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val colors = OneUiTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.cardSubtle)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(12.dp))
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = colors.textMuted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            color = color,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SummaryMetricColumn(
    label: String,
    value: String,
    valueColor: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val colors = OneUiTheme.colors
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
    }
}
