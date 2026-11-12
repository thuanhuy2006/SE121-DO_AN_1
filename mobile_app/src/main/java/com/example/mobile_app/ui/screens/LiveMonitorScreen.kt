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
            title = "Điện tâm đồ"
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

        // 2. Khuyến cáo an toàn y tế ngắn gọn chuẩn GEMINI.md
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
    val isQuickBpmMode = session.activeModelId == "quick_heart_rate"
    val isInconclusive = session.aamiClass == "I" || session.diagnosisLabel.contains("Không thể kết luận")
    val isNormal = session.isNormal && !isInconclusive

    val bpmColor = when {
        session.avgBpm < 60 -> colors.warning
        session.avgBpm <= 100 -> colors.success
        else -> colors.alert
    }
    val bpmLabel = when {
        session.avgBpm < 60 -> "Nhịp tim chậm"
        session.avgBpm <= 100 -> "Nhịp tim bình thường"
        else -> "Nhịp tim nhanh"
    }
    val bpmBadgeBg = when {
        session.avgBpm < 60 -> colors.warningBg
        session.avgBpm <= 100 -> colors.successBg
        else -> colors.alertBg
    }

    val ecgAccentColor = when {
        isInconclusive -> colors.warning
        isNormal -> colors.success
        else -> colors.alert
    }
    val ecgBadgeBg = when {
        isInconclusive -> colors.warningBg
        isNormal -> colors.successBg
        else -> colors.alertBg
    }

    val cardBorderColor = if (isQuickBpmMode) bpmColor.copy(alpha = 0.35f) else ecgAccentColor.copy(alpha = 0.35f)

    OneUiCard(
        cornerRadius = 24.dp,
        borderColor = cardBorderColor
    ) {
        // Hàng 1: Tiêu đề nhỏ + Ngày giờ đo
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isQuickBpmMode) "KẾT QUẢ ĐO NHANH (QUICK BPM)" else "KẾT QUẢ ĐIỆN TÂM ĐỒ (ECG 30S)",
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

        Spacer(modifier = Modifier.height(10.dp))

        if (isQuickBpmMode) {
            // UI CHO MODEL "ĐO NHỊP TIM NHANH": Tập trung số nhịp tim kết quả (BPM)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (session.avgBpm > 0) "${session.avgBpm}" else "--",
                        color = bpmColor,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 40.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "BPM",
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }

                OneUiPillBadge(
                    text = bpmLabel,
                    backgroundColor = bpmBadgeBg,
                    textColor = bpmColor
                )
            }
        } else {
            // UI CHO MODEL ECG CHUẨN: Hiển thị nhãn chẩn đoán AAMI & Độ tin cậy
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.diagnosisLabel,
                        color = colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Độ tin cậy: ${"%.0f".format(session.confidence)}%",
                        color = colors.vitalCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OneUiPillBadge(
                    text = if (isNormal) "✓ Bình thường" else "⚠️ Bất thường",
                    backgroundColor = ecgBadgeBg,
                    textColor = ecgAccentColor
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Hàng 3: Đồ thị dải sóng ECG 30s
        if (session.fullWaveform.isNotEmpty()) {
            FullSessionEcgViewer(
                waveform = session.fullWaveform,
                abnormalBeats = session.abnormalBeats,
                showDetails = false,
                chartHeight = 250.dp
            )
        } else if (session.sampleWaveformSnippet.size >= 10) {
            SampleWaveformBox(session = session, accentColor = bpmColor)
        }

        Spacer(modifier = Modifier.height(14.dp))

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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.ecgPaperBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
    ) {
        Canvas(
            modifier = Modifier.fillMaxSize()
        ) {
            val pts = session.sampleWaveformSnippet
            val w = size.width
            val h = size.height

            // Lưới milimet
            for (step in 1..4) {
                val y = h * (step / 5f)
                drawLine(
                    color = colors.ecgGridMajor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 0.8f
                )
            }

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
