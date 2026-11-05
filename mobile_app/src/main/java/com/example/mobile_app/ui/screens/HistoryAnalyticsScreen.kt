package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiPillBadge
import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.ui.theme.*

@Composable
fun HistoryAnalyticsScreen(
    sessionHistory: List<EcgSessionRecord>,
    dailySummary: DailyHeartSummary = DailyHeartSummary(),
    onSyncNow: () -> Unit = {},
    onClearSessionHistory: () -> Unit
) {
    val scrollState = rememberScrollState()
    var inspectingSession by remember { mutableStateOf<EcgSessionRecord?>(null) }
    var selectedFilter by remember { mutableStateOf("ALL") } // ALL, NORMAL, ABNORMAL

    val realSessions = remember(sessionHistory) {
        sessionHistory.filter { !it.isSimulated }
    }
    val displayBase = if (realSessions.isNotEmpty()) realSessions else sessionHistory

    val filteredSessions = remember(displayBase, selectedFilter) {
        when (selectedFilter) {
            "NORMAL" -> displayBase.filter { it.isNormal && it.aamiClass == "N" }
            "ABNORMAL" -> displayBase.filter { !it.isNormal || it.aamiClass != "N" }
            else -> displayBase
        }
    }

    val colors = OneUiTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OneUiLargeHeader(
            title = "Lịch sử đo",
            subtitle = "Tổng hợp từ ${displayBase.size} phiên đo đồng bộ qua Wearable Data Layer"
        )
        // Nút hành động Đồng bộ & Dọn dẹp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.cardSubtle)
                        .border(1.dp, colors.cardBorder, CircleShape)
                        .clickable { onSyncNow() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "↻ Đồng bộ Data Layer",
                        color = colors.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (displayBase.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.alertBg)
                            .border(1.dp, colors.alert.copy(alpha = 0.4f), CircleShape)
                            .clickable { onClearSessionHistory() }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "Xóa lịch sử",
                            color = colors.alert,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 2. Biểu đồ xu hướng Nhịp tim (BPM) & HRV qua các phiên đo lịch sử
        if (displayBase.size >= 2) {
            BpmHistoryTrendCard(sessions = displayBase.take(15).reversed(), dailySummary = dailySummary)
        }

        // 3. Bộ lọc phân loại phiên đo (Tất cả / Nhịp xoang N / Gợi ý bất thường)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val normalCount = displayBase.count { it.isNormal && it.aamiClass == "N" }
            val abnormalCount = displayBase.size - normalCount

            FilterChipItem(
                label = "Tất cả (${displayBase.size})",
                selected = selectedFilter == "ALL",
                onClick = { selectedFilter = "ALL" },
                modifier = Modifier.weight(1f)
            )
            FilterChipItem(
                label = "Nhóm N ($normalCount)",
                selected = selectedFilter == "NORMAL",
                onClick = { selectedFilter = "NORMAL" },
                modifier = Modifier.weight(1f)
            )
            FilterChipItem(
                label = "Chú ý ($abnormalCount)",
                selected = selectedFilter == "ABNORMAL",
                onClick = { selectedFilter = "ABNORMAL" },
                modifier = Modifier.weight(1f)
            )
        }

        // 4. Danh sách chi tiết từng phiên đo
        if (filteredSessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.cardBg)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = "⌚", fontSize = 34.sp)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Chưa có phiên đo nào trong danh mục này",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Sau khi hoàn thành 30 giây đo trên Galaxy Watch 7 và xem kết quả chi tiết trên đồng hồ, báo cáo sẽ tự động đồng bộ vào danh sách này qua Wearable Data Layer API.",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 17.sp
                    )
                }
            }
        } else {
            filteredSessions.forEachIndexed { index, session ->
                SessionHistoryCardItem(
                    index = filteredSessions.size - index,
                    session = session,
                    onClick = { inspectingSession = session }
                )
            }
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
private fun BpmHistoryTrendCard(
    sessions: List<EcgSessionRecord>,
    dailySummary: DailyHeartSummary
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "XU HƯỚNG NHỊP TIM QUA CÁC PHIÊN ĐO",
                color = coral,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = "TB: ${dailySummary.avgBpm} • Min: ${dailySummary.minBpm} • Max: ${dailySummary.maxBpm} BPM",
                color = colors.textSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.cardSubtle)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            val bpms = sessions.map { if (it.avgBpm > 0) it.avgBpm.toFloat() else 72f }
            val minB = (bpms.minOrNull() ?: 60f).coerceAtMost(55f)
            val maxB = (bpms.maxOrNull() ?: 100f).coerceAtLeast(105f)
            val span = (maxB - minB).coerceAtLeast(10f)
            val w = size.width
            val h = size.height
            val stepX = w / (bpms.size - 1).coerceAtLeast(1)

            val path = Path()
            bpms.forEachIndexed { idx, bpm ->
                val x = idx * stepX
                val norm = ((bpm - minB) / span).coerceIn(0f, 1f)
                val y = h * (1f - norm)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }

            drawPath(
                path = path,
                color = coral,
                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            bpms.forEachIndexed { idx, bpm ->
                val x = idx * stepX
                val norm = ((bpm - minB) / span).coerceIn(0f, 1f)
                val y = h * (1f - norm)
                val isAbn = !sessions[idx].isNormal
                drawCircle(
                    color = if (isAbn) alert else success,
                    radius = 5.5f,
                    center = Offset(x, y)
                )
            }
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
            color = if (selected) Color.White else colors.textSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun SessionHistoryCardItem(
    index: Int,
    session: EcgSessionRecord,
    onClick: () -> Unit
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

    val nCount = session.classDistribution["N"] ?: 0
    val sCount = session.classDistribution["S"] ?: 0
    val vCount = session.classDistribution["V"] ?: 0
    val fCount = session.classDistribution["F"] ?: 0
    val qCount = session.classDistribution["Q"] ?: 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (colors.isDark) 0.dp else 4.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = Color(0x0A0F172A)
            )
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Hàng 1: Số thứ tự phiên + Thời gian đo + Nhãn AAMI
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Phiên #$index • ${session.timeFormatted} (${session.dateFormatted})",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeBg)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "AAMI [${session.aamiClass}] • ${"%.1f".format(session.confidence)}%",
                    color = accentColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }

        // Hàng 2: Kết luận 1D-CNN + Nhịp tim trung bình
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.diagnosisLabel,
                    color = accentColor,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Black
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Tổng ${session.totalBeats} nhịp/30s • Phân bố 5 lớp: N:$nCount | S:$sCount | V:$vCount | F:$fCount | Q:$qCount",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${session.avgBpm}",
                    color = colors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "BPM",
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Hàng 3: Thông số HRV & SQI + Gợi ý mở báo cáo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.cardSubtle)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "HRV: ${if (session.rmssdMs > 0) "${session.rmssdMs} ms" else "--"} • Stress: ${session.stressLevel} • SQI: ${session.sqiScore}%",
                color = colors.textSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Chi tiết →",
                color = colors.ecgCoral,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
