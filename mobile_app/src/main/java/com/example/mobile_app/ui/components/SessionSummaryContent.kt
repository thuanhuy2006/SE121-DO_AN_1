package com.example.mobile_app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.SessionSummary
import com.example.mobile_app.data.SummaryTone
import com.example.mobile_app.data.measuredAtText
import com.example.mobile_app.ui.theme.OneUiTheme

@Composable
fun summaryToneColor(tone: SummaryTone): Color = when (tone) {
    SummaryTone.GOOD -> OneUiTheme.colors.success
    SummaryTone.CAUTION -> OneUiTheme.colors.warning
    SummaryTone.ALERT -> OneUiTheme.colors.alert
}

/** Kết luận, nhịp tim, một câu giải thích và những điều đáng chú ý của một phiên đo */
@Composable
fun SessionSummaryContent(session: EcgSessionRecord, summary: SessionSummary) {
    val colors = OneUiTheme.colors
    val toneColor = summaryToneColor(summary.tone)

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = summary.title, color = toneColor, fontSize = 20.sp, fontWeight = FontWeight.Black, lineHeight = 25.sp)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = session.measuredAtText(), color = colors.textMuted, fontSize = 12.sp)
        }
        summary.bpm?.let { bpm ->
            Spacer(modifier = Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(text = "$bpm", color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Black, lineHeight = 36.sp)
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "BPM",
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))
    Text(text = summary.message, color = colors.textSecondary, fontSize = 14.sp, lineHeight = 20.sp)

    summary.highlights.forEach { highlight ->
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(colors.warning))
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = highlight, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
