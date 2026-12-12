package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.components.OneUiLargeHeader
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
import androidx.compose.ui.graphics.nativeCanvas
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
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.AfibAssessment
import com.example.mobile_app.data.SessionOutcome
import com.example.mobile_app.data.afibAssessment
import com.example.mobile_app.data.outcome

@Composable
fun HistoryAnalyticsScreen(
    sessionHistory: List<EcgSessionRecord>,
    initialInspectSessionId: String? = null,
    onInspectConsumed: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OneUiLargeHeader(
            title = "Lịch sử đo"
        )

        // 2. Biểu đồ xu hướng Nhịp tim (BPM) qua các phiên đo lịch sử
        // Bỏ các phiên không đo được BPM (avgBpm = 0) thay vì thay bằng một giá trị giả định
        val bpmSessions = remember(sessionHistory) {
            sessionHistory.filter { it.avgBpm > 0 }.take(15).reversed()
        }
        if (bpmSessions.size >= 2) {
            BpmHistoryTrendCard(sessions = bpmSessions)
        }

        // 3. Bộ lọc phân loại phiên đo (Tất cả / Nhịp xoang N / Gợi ý bất thường)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val normalCount = sessionHistory.count { it.outcome() == SessionOutcome.NORMAL }
            val abnormalCount = sessionHistory.size - normalCount

            FilterChipItem(
                label = "Tất cả (${sessionHistory.size})",
                selected = selectedFilter == "ALL",
                onClick = { selectedFilter = "ALL" },
                modifier = Modifier.weight(1f)
            )
            FilterChipItem(
                label = "Bình thường ($normalCount)",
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
            filteredSessions.forEach { session ->
                SessionHistoryCardItem(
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
            text = "XU HƯỚNG NHỊP TIM (BPM)",
            color = coral,
            fontSize = 11.sp,
            fontWeight = FontWeight.Black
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

                // Hiển thị số nhịp tim ngay phía trên mỗi chấm
                drawContext.canvas.nativeCanvas.drawText(
                    "${bpm.toInt()}",
                    x,
                    y - 10f,
                    textPaint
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
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SessionHistoryCardItem(
    session: EcgSessionRecord,
    onClick: () -> Unit
) {
    val colors = OneUiTheme.colors
    val isQuickBpm = session.activeModelId == "quick_heart_rate"
    val isInconclusive = session.outcome() == SessionOutcome.INCONCLUSIVE
    val isNormal = session.outcome() == SessionOutcome.NORMAL
    val isAfibSuspected = session.afibAssessment() == AfibAssessment.SUSPECTED
    val accentColor = if (isQuickBpm) {
        when {
            session.avgBpm < 60 -> colors.warning
            session.avgBpm <= 100 -> colors.success
            else -> colors.alert
        }
    } else {
        when {
            isInconclusive -> colors.warning
            isNormal -> colors.success
            else -> colors.alert
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Cột bên trái: Thời gian, kết luận ngắn gọn, chỉ số tóm tắt
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Hàng 1: Dấu chấm trạng thái + Thời gian đo
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${session.timeFormatted} • ${session.dateFormatted}",
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }

                // Hàng 2: Kết luận chẩn đoán súc tích (1 dòng, không tràn)
                val displayDiagnosis = if (isQuickBpm) {
                    when {
                        session.avgBpm < 60 -> "Nhịp tim chậm (Đo nhanh PPG)"
                        session.avgBpm <= 100 -> "Nhịp tim bình thường (Đo nhanh PPG)"
                        else -> "Nhịp tim nhanh (Đo nhanh PPG)"
                    }
                } else if (session.isLowConfidence && session.outcome() != SessionOutcome.INCONCLUSIVE) {
                    "${session.diagnosisLabel} • Độ tin cậy thấp"
                } else {
                    session.diagnosisLabel
                }
                Text(
                    text = displayDiagnosis,
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )

                // Hàng 3: Chỉ số tóm tắt đọc lướt (AFib, SQI, HRV hoặc PPG Mode)
                val summaryText = if (isQuickBpm) {
                    "Đo nhanh PPG 5s • Nhịp tim tức thời"
                } else {
                    val afibTag = when (session.afibAssessment()) {
                        AfibAssessment.SUSPECTED -> "⚠️ AFib (${"%.0f".format(session.afibProbability * 100)}%)"
                        AfibAssessment.LOW -> "AFib: Nguy cơ thấp"
                        AfibAssessment.NOT_ASSESSED -> "AFib: Chưa đánh giá"
                    }
                    val hrvStr = if (session.rmssdMs > 0) "${session.rmssdMs}ms" else "--"
                    "$afibTag • SQI ${session.sqiScore}% • HRV $hrvStr"
                }
                Text(
                    text = summaryText,
                    color = if (isAfibSuspected) colors.alert else colors.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (isAfibSuspected) FontWeight.Bold else FontWeight.Normal
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Cột bên phải: Nhịp tim BPM to rõ + Mũi tên điều hướng
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${session.avgBpm}",
                        color = accentColor,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "BPM",
                        color = colors.textMuted,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "›",
                    color = colors.textMuted,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
