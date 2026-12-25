package com.example.mobile_app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.mobile_app.R
import com.example.mobile_app.data.AbnormalBeatMarker
import com.example.mobile_app.data.AfibAssessment
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.RESULT_DISCLAIMER
import com.example.mobile_app.data.afibAssessment
import com.example.mobile_app.data.confidenceLevel
import com.example.mobile_app.data.reportedAbnormalBeats
import com.example.mobile_app.data.snippetFor
import com.example.mobile_app.data.summary
import com.example.mobile_app.ui.components.AppIcon
import com.example.mobile_app.ui.components.ExpandIcon
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.SessionSummaryContent
import com.example.mobile_app.ui.components.summaryToneColor
import com.example.mobile_app.ui.theme.OneUiTheme
import java.util.Locale

/**
 * Báo cáo một phiên đo. Thứ tự theo mức người dùng quan tâm: kết luận và điều cần lưu ý, sóng điện tim, nhịp bất thường
 * (chỉ khi có). Số liệu của model nằm trong mục "Chi tiết kỹ thuật", mặc định thu gọn.
 */
@Composable
fun BeatInspectorScreen(
    session: EcgSessionRecord,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        SessionReportContent(session = session, onDismiss = onDismiss)
    }
}

@Composable
private fun SessionReportContent(session: EcgSessionRecord, onDismiss: () -> Unit) {
    val colors = OneUiTheme.colors
    val summary = session.summary()
    val abnormalBeats = session.reportedAbnormalBeats()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "Kết quả đo", color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.cardSubtle)
                    .clickable { onDismiss() }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(R.drawable.ic_close, colors.textPrimary, size = 16.dp)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "Đóng", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        OneUiCard(cornerRadius = 24.dp, borderColor = summaryToneColor(summary.tone).copy(alpha = 0.35f)) {
            SessionSummaryContent(session = session, summary = summary)
        }

        FullSessionEcgViewer(session = session)

        if (abnormalBeats.isNotEmpty()) AbnormalBeatsCard(session = session, beats = abnormalBeats)

        if (session.activeModelId != "quick_heart_rate") TechnicalDetailsCard(session = session)

        Text(
            text = RESULT_DISCLAIMER,
            color = colors.textMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        )
    }
}

/** Chọn từng nhịp thất theo thời điểm để xem sóng phóng to */
@Composable
private fun AbnormalBeatsCard(session: EcgSessionRecord, beats: List<AbnormalBeatMarker>) {
    val colors = OneUiTheme.colors
    var selected by remember(session.id) { mutableIntStateOf(0) }
    val samplesPerSecond = session.waveformSampleRateHz.toFloat().coerceAtLeast(1f)

    OneUiCard(cornerRadius = 24.dp) {
        Text(text = "Nhịp thất", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            beats.forEachIndexed { index, beat ->
                val isSelected = index == selected
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isSelected) colors.alert else colors.cardSubtle)
                        .clickable { selected = index }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "Giây ${(beat.peakSampleIndex / samplesPerSecond).toInt()}",
                        color = if (isSelected) Color.White else colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        BeatChart(points = beats.getOrNull(selected)?.let { session.snippetFor(it) }.orEmpty(), color = colors.alert)
    }
}

/** Sóng của một nhịp, đã chuẩn hóa 0..1. Chỉ vẽ sóng đo thật; không có dữ liệu thì báo rõ. */
@Composable
private fun BeatChart(points: List<Float>, color: Color) {
    val colors = OneUiTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.ecgPaperBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (points.size < 2) {
            Text(text = "Không có dữ liệu sóng cho nhịp này", color = colors.textMuted, fontSize = 13.sp)
            return@Box
        }
        Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 10.dp)) {
            for (row in 1 until 6) {
                val y = size.height * (row / 6f)
                drawLine(color = colors.ecgGridMinor, start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 1f)
            }
            for (column in 1 until 12) {
                val x = size.width * (column / 12f)
                drawLine(color = colors.ecgGridMinor, start = Offset(x, 0f), end = Offset(x, size.height), strokeWidth = 1f)
            }
            val stepX = size.width / (points.size - 1)
            val path = Path()
            points.forEachIndexed { index, value ->
                val y = size.height * (1f - value.coerceIn(0f, 1f))
                if (index == 0) path.moveTo(0f, y) else path.lineTo(index * stepX, y)
            }
            drawPath(path = path, color = color, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Số liệu của model, dành cho người cần đối chiếu; mặc định thu gọn */
@Composable
private fun TechnicalDetailsCard(session: EcgSessionRecord) {
    val colors = OneUiTheme.colors
    var isExpanded by remember(session.id) { mutableStateOf(false) }

    OneUiCard(cornerRadius = 24.dp, onClick = { isExpanded = !isExpanded }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Chi tiết kỹ thuật", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            ExpandIcon(isExpanded)
        }
        if (isExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            technicalDetails(session).forEach { (label, value) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = label, color = colors.textSecondary, fontSize = 13.sp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(text = value, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun technicalDetails(session: EcgSessionRecord): List<Pair<String, String>> {
    fun percent(value: Float) = String.format(Locale.US, "%.1f%%", value)
    fun beats(vararg codes: String) = "${codes.sumOf { session.classDistribution[it] ?: 0 }} nhịp"
    fun milliseconds(value: Int) = if (value > 0) "$value ms" else "--"
    return listOf(
        "Thời gian đo" to "${session.durationSeconds} giây",
        "Số nhịp phân tích" to "${session.totalBeats} nhịp",
        "Bình thường (N)" to beats("N"),
        "Ngoại tâm thu thất (V)" to beats("V"),
        // S và F gộp lại: model chưa đủ chính xác để nêu riêng (DS2 Se_S 12.98%)
        "Nhịp khác (tham khảo)" to beats("S", "F"),
        "Chưa xác định (Q)" to beats("Q"),
        "Xác suất rung nhĩ" to
            if (session.afibAssessment() == AfibAssessment.NOT_ASSESSED) "Chưa đánh giá" else percent(session.afibProbability * 100f),
        "Độ tin cậy kết quả" to (session.confidenceLevel() ?: "--"),
        "Độ tin cậy mô hình" to if (session.confidence > 0f) percent(session.confidence) else "--",
        "Chất lượng tín hiệu (SQI)" to "${session.sqiScore}%",
        "HRV RMSSD" to milliseconds(session.rmssdMs),
        "HRV SDNN" to milliseconds(session.sdnnMs),
        "Căng thẳng" to if (session.stressScore > 0) "${session.stressLevel} (${session.stressScore}/100)" else session.stressLevel
    )
}
