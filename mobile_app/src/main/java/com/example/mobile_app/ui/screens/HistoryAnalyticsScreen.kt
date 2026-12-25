package com.example.mobile_app.ui.screens

import com.example.mobile_app.R
import com.example.mobile_app.data.measuredAtText
import com.example.mobile_app.ui.components.AppIcon
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiLoadingIndicator
import com.example.mobile_app.ui.components.summaryToneColor
import com.example.mobile_app.ui.theme.OnCoral
import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.SessionOutcome
import com.example.mobile_app.data.SummaryTone
import com.example.mobile_app.data.outcome
import com.example.mobile_app.data.summary

@Composable
fun HistoryAnalyticsScreen(
    sessionHistory: List<EcgSessionRecord>,
    isLoading: Boolean = false,
    initialInspectSessionId: String? = null,
    onInspectConsumed: () -> Unit = {}
) {
    var inspectingSession by remember { mutableStateOf<EcgSessionRecord?>(null) }

    LaunchedEffect(initialInspectSessionId, sessionHistory) {
        val id = initialInspectSessionId ?: return@LaunchedEffect
        sessionHistory.firstOrNull { it.id == id }?.let {
            inspectingSession = it
            onInspectConsumed()
        }
    }
    var selectedFilter by remember { mutableStateOf("ALL") } // ALL, NORMAL, ABNORMAL

    val filteredSessions = remember(sessionHistory, selectedFilter) {
        when (selectedFilter) {
            "NORMAL" -> sessionHistory.filter { it.outcome() == SessionOutcome.NORMAL }
            "ABNORMAL" -> sessionHistory.filter { it.outcome() != SessionOutcome.NORMAL }
            else -> sessionHistory
        }
    }

    val colors = OneUiTheme.colors

    // Bỏ các phiên không có nhịp tim đáng tin (không đo được hoặc tín hiệu kém), giống thẻ lịch sử bên dưới
    val bpmSessions = remember(sessionHistory) {
        sessionHistory.filter { it.summary().bpm != null }.take(15).reversed()
    }

    // Lịch sử có thể tới vài trăm phiên nên chỉ dựng các thẻ đang hiện trên màn hình
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            OneUiLargeHeader(
                title = "Lịch sử đo"
            )
        }

        // 2. Biểu đồ xu hướng Nhịp tim (BPM) qua các phiên đo lịch sử
        if (bpmSessions.size >= 2) {
            item { BpmHistoryTrendCard(sessions = bpmSessions) }
        }

        // 3. Bộ lọc phân loại phiên đo (Tất cả / Bình thường / Chú ý)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val attentionCount = sessionHistory.count { it.outcome() != SessionOutcome.NORMAL }

                FilterChipItem(
                    label = "Tất cả",
                    selected = selectedFilter == "ALL",
                    onClick = { selectedFilter = "ALL" },
                    modifier = Modifier.weight(1f)
                )
                FilterChipItem(
                    label = "Bình thường",
                    selected = selectedFilter == "NORMAL",
                    onClick = { selectedFilter = "NORMAL" },
                    modifier = Modifier.weight(1f)
                )
                FilterChipItem(
                    label = "Chú ý ($attentionCount)",
                    selected = selectedFilter == "ABNORMAL",
                    onClick = { selectedFilter = "ABNORMAL" },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4. Danh sách chi tiết từng phiên đo
        if (isLoading && sessionHistory.isEmpty()) {
            item { OneUiLoadingIndicator() }
        } else if (filteredSessions.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.cardBg)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIcon(R.drawable.ic_watch, colors.textMuted, size = 36.dp)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Chưa có phiên đo",
                            color = colors.textMuted,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(filteredSessions) { session ->
                SessionHistoryCardItem(
                    session = session,
                    onClick = { inspectingSession = session }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(2.dp)) }
    }

    inspectingSession?.let { session ->
        BeatInspectorScreen(
            session = session,
            onDismiss = { inspectingSession = null }
        )
    }
}

@Composable
private fun BpmHistoryTrendCard(
    sessions: List<EcgSessionRecord>
) {
    val colors = OneUiTheme.colors
    val coral = colors.ecgCoral
    val alert = colors.alert
    val success = colors.success

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (colors.isDark) 0.dp else 4.dp,
                shape = RoundedCornerShape(24.dp),
                ambientColor = Color(0x0A0F172A)
            )
            .clip(RoundedCornerShape(24.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Nhịp tim gần đây",
            color = colors.textPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(95.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.cardSubtle)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            val bpms = sessions.map { it.avgBpm.toFloat() }
            val minB = (bpms.minOrNull() ?: 60f).coerceAtMost(50f)
            val maxB = (bpms.maxOrNull() ?: 100f).coerceAtLeast(110f)
            val span = (maxB - minB).coerceAtLeast(10f)
            val w = size.width
            val h = size.height
            val stepX = w / (bpms.size - 1).coerceAtLeast(1)

            // Khoảng đệm để vẽ số nhịp tim không bị tràn biên
            val topPadding = 20f
            val bottomPadding = 8f
            val usableH = h - topPadding - bottomPadding

            val path = Path()
            bpms.forEachIndexed { idx, bpm ->
                val x = idx * stepX
                val norm = ((bpm - minB) / span).coerceIn(0f, 1f)
                val y = topPadding + usableH * (1f - norm)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }

            drawPath(
                path = path,
                color = coral,
                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            val textPaint = android.graphics.Paint().apply {
                color = if (colors.isDark) {
                    android.graphics.Color.WHITE
                } else {
                    android.graphics.Color.rgb(30, 41, 59)
                }
                textSize = 24f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.CENTER
                isAntiAlias = true
            }

            // Chỉ ghi số ở lần đo thấp nhất, cao nhất và gần nhất cho đỡ rối
            val labelled = setOf(bpms.indexOf(bpms.min()), bpms.indexOf(bpms.max()), bpms.lastIndex)

            bpms.forEachIndexed { idx, bpm ->
                val x = idx * stepX
                val norm = ((bpm - minB) / span).coerceIn(0f, 1f)
                val y = topPadding + usableH * (1f - norm)
                val isAbn = sessions[idx].outcome() != SessionOutcome.NORMAL

                // Vẽ chấm tròn trạng thái
                drawCircle(
                    color = if (isAbn) alert else success,
                    radius = 5.5f,
                    center = Offset(x, y)
                )

                if (idx in labelled) {
                    drawContext.canvas.nativeCanvas.drawText("${bpm.toInt()}", x, y - 10f, textPaint)
                }
            }
        }

        // Lần đo đầu và cuối của biểu đồ, để biết các số trên thuộc khoảng thời gian nào
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = sessions.first().measuredAtText(), color = colors.textMuted, fontSize = 11.sp)
            Text(text = sessions.last().measuredAtText(), color = colors.textMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun FilterChipItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = OneUiTheme.colors
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) colors.ecgCoral else colors.cardBg)
            .border(1.dp, if (selected) colors.ecgCoral else colors.cardBorder, CircleShape)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) OnCoral else colors.textSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SessionHistoryCardItem(session: EcgSessionRecord, onClick: () -> Unit) {
    val colors = OneUiTheme.colors
    SessionRow(
        session = session,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
}

/** Một phiên trong danh sách: màu mức độ, kết luận, lúc đo và nhịp tim. Dùng chung cho lịch sử và trang chủ. */
@Composable
internal fun SessionRow(session: EcgSessionRecord, modifier: Modifier = Modifier) {
    val colors = OneUiTheme.colors
    val summary = session.summary()
    val toneColor = summaryToneColor(summary.tone)

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(toneColor)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = summary.title,
                color = if (summary.tone == SummaryTone.GOOD) colors.textPrimary else toneColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // Chỉ nêu điều đáng chú ý nhất; các điều còn lại nằm trong chi tiết
            Text(
                text = listOfNotNull(session.measuredAtText(), summary.highlights.firstOrNull()).joinToString("\n"),
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
        summary.bpm?.let { bpm ->
            Spacer(modifier = Modifier.width(12.dp))
            Text(text = "$bpm", color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        Spacer(modifier = Modifier.width(8.dp))
        AppIcon(R.drawable.ic_chevron_right, colors.textMuted, size = 18.dp)
    }
}
