package com.example.mobile_app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.TextSecondary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import com.example.mobile_app.ui.theme.WarningOrange
import com.example.mobile_app.ui.theme.WarningOrangeLight

@Composable
fun BeatInspectorScreen(
    event: ArrhythmiaEvent,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()
    val eventPoints = if (event.waveformSnippet.isNotEmpty()) {
        event.waveformSnippet
    } else {
        WearableDataReceiver.generateSampleBeat(classId = event.classId)
    }
    val normalBaseline = WearableDataReceiver.generateSampleBeat(classId = 0)
    val accentColor = if (event.classId == 2) AlertRed else WarningOrange
    val accentBg = if (event.classId == 2) AlertRedLight else WarningOrangeLight

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Nút quay lại & Tiêu đề
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = VitalCyanLight),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(text = "← Quay lại Lịch sử", color = VitalCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "SOI CHI TIẾT SÓNG",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 1. Thẻ thông tin sự kiện
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardSurface)
                .border(1.2.dp, accentColor.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                .padding(16.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "SỰ KIỆN LÚC ${event.timeFormatted}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(VitalCyanLight)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "Class ID: ${event.classId}",
                            color = VitalCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(accentBg)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = event.label,
                        color = accentColor,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Độ tin cậy mô hình 1D-CNN:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "${"%.1f".format(event.confidence)}%",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val aamiTag = when (event.classId) {
                        1 -> "[S] Ngoại tâm thu trên thất"
                        2 -> "[V] Ngoại tâm thu thất"
                        3 -> "[F] Nhịp kết hợp"
                        4 -> "[Q] Nhịp chưa phân loại"
                        else -> "[N] Bình thường"
                    }
                    Text(text = "Nhóm phân loại AAMI:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = aamiTag,
                        color = VitalCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. Đồ thị phóng to 187 điểm dữ liệu (So sánh đối chiếu Baseline)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "ĐỐI CHIẾU DẠNG SÓNG (187 ĐIỂM DỮ LIỆU)",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Chú thích màu sắc
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng thực tế (Bất thường)", color = TextPrimary, fontSize = 11.sp)

                    Spacer(modifier = Modifier.width(16.dp))

                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(HealthyGreen))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng xoang mẫu (Baseline)", color = TextMuted, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Canvas vẽ đồ thị đối chiếu (Khung chuyên dụng tương phản cao)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0A0F1D))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val width = size.width
                        val height = size.height

                        // Lưới y tế
                        val gridColor = Color(0xFF16253B)
                        for (r in 1 until 6) {
                            val y = height * (r / 6f)
                            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
                        }
                        for (c in 1 until 12) {
                            val x = width * (c / 12f)
                            drawLine(color = gridColor, start = Offset(x, 0f), end = Offset(x, height), strokeWidth = 1f)
                        }

                        // Vẽ sóng chuẩn Normal Baseline (nét đứt xanh lá)
                        val stepXNormal = width / (normalBaseline.size - 1).coerceAtLeast(1)
                        val normalPath = Path()
                        normalBaseline.forEachIndexed { idx, valNormal ->
                            val x = idx * stepXNormal
                            val y = height * (1f - valNormal)
                            if (idx == 0) normalPath.moveTo(x, y) else normalPath.lineTo(x, y)
                        }
                        drawPath(
                            path = normalPath,
                            color = HealthyGreen.copy(alpha = 0.6f),
                            style = Stroke(
                                width = 1.8f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        )

                        // Vẽ sóng thực tế của nhịp bất thường
                        val stepXEvent = width / (eventPoints.size - 1).coerceAtLeast(1)
                        val eventPath = Path()
                        eventPoints.forEachIndexed { idx, valEvent ->
                            val x = idx * stepXEvent
                            val y = height * (1f - valEvent)
                            if (idx == 0) eventPath.moveTo(x, y) else eventPath.lineTo(x, y)
                        }
                        drawPath(
                            path = eventPath,
                            color = accentColor,
                            style = Stroke(width = 3.0f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Giải thích bệnh học & Khuyến cáo
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurfaceSubtle)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "GHI CHÚ CHUYÊN MÔN Y TẾ",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (event.classId == 2) {
                        "Ngoại tâm thu thất (PVC) là nhịp tim phụ phát sinh bất thường từ tâm thất trước khi nhịp xoang thông thường diễn ra. Dạng sóng thể hiện phức hợp QRS giãn rộng và sóng T đảo chiều so với đường cơ sở."
                    } else {
                        "Ngoại tâm thu trên thất (SVEB) xuất phát từ tâm nhĩ hoặc nút nhĩ thất trước chu kỳ tim bình thường. Sóng QRS thường giữ được hình dạng hẹp nhưng xuất hiện sớm hơn chu kỳ thông thường."
                    },
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
