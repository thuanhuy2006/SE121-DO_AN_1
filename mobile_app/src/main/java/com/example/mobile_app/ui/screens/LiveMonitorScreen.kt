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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.summary
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiLoadingIndicator
import com.example.mobile_app.ui.components.OneUiPillButton
import com.example.mobile_app.ui.components.SessionSummaryContent
import com.example.mobile_app.ui.components.summaryToneColor
import com.example.mobile_app.ui.theme.OneUiTheme

@Composable
fun LiveMonitorScreen(
    latestSession: EcgSessionRecord? = null,
    isLoading: Boolean = false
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
        } else if (isLoading) {
            OneUiLoadingIndicator()
        } else {
            EmptyLatestReportCard()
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
    val summary = session.summary()
    val toneColor = summaryToneColor(summary.tone)

    OneUiCard(
        cornerRadius = 24.dp,
        borderColor = toneColor.copy(alpha = 0.35f)
    ) {
        SessionSummaryContent(session = session, summary = summary)

        if (session.fullWaveform.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            FullSessionEcgViewer(
                session = session,
                showDetails = false,
                chartHeight = 220.dp
            )
        } else if (session.activeModelId != "quick_heart_rate" && session.sampleWaveformSnippet.size >= 10) {
            Spacer(modifier = Modifier.height(14.dp))
            SampleWaveformBox(session = session, accentColor = toneColor)
        }

        Spacer(modifier = Modifier.height(14.dp))
        OneUiPillButton(
            text = "Xem chi tiết",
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
            text = "Mở app trên đồng hồ và bấm Đo ECG.",
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}
