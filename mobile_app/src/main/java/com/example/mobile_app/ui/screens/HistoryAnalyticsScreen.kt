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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.getFriendlyDiagnosis
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import com.example.mobile_app.ui.theme.WarningOrange

@Composable
fun HistoryAnalyticsScreen(
    sessionHistory: List<EcgSessionRecord> = emptyList(),
    onClearSessionHistory: (() -> Unit)? = null
) {
    var selectedSession by remember { mutableStateOf<EcgSessionRecord?>(null) }

    if (selectedSession != null) {
        BeatInspectorScreen(
            session = selectedSession,
            onBack = { selectedSession = null }
        )
    } else {
        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MedicalWhiteBg)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Danh sách các phiên đo
            SessionHistorySection(
                sessions = sessionHistory,
                onClearHistory = onClearSessionHistory,
                onSelectSession = { selectedSession = it }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun SessionHistorySection(
    sessions: List<EcgSessionRecord>,
    onClearHistory: (() -> Unit)? = null,
    onSelectSession: (EcgSessionRecord) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "LỊCH SỬ CÁC LẦN ĐO",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Chạm vào một phiên đo để soi chi tiết dạng sóng",
                    color = TextMuted,
                    fontSize = 11.sp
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
                    text = "Chưa có dữ liệu đo nào.\nHãy chạm ngón tay vào phím trên của đồng hồ để bắt đầu đo.",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        } else {
            sessions.forEach { record ->
                SessionRecordCard(
                    record = record,
                    onClick = { onSelectSession(record) }
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
fun SessionRecordCard(
    record: EcgSessionRecord,
    onClick: () -> Unit
) {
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
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Column {
            // Dòng 1: Thời gian đo + Nút Soi sóng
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
                        .background(VitalCyanLight)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Soi chi tiết ❯",
                        color = VitalCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Dòng 2: Badge tình trạng + Tên chẩn đoán dễ hiểu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (friendlyLabel, _) = getFriendlyDiagnosis(record.aamiClass, record.diagnosisLabel)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.15f))
                        .border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (record.isNormal) "Bình thường" else "Lưu ý",
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = friendlyLabel,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Dòng 3: Thông số chi tiết: Thời lượng đo + Nhịp tim + HRV
            val dur = if (record.durationSeconds > 0) record.durationSeconds else 30
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Đo: ${dur}s • ${record.avgBpm} BPM",
                    color = TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "HRV: ${record.rmssdMs}ms • Stress: ${record.stressLevel}",
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium
                )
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
