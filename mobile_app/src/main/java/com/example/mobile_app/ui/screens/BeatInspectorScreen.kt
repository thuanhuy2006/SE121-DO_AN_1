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
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalDarkBg
import com.example.mobile_app.ui.theme.MedicalGridColor
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.WarningOrange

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg)
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        // Nút quay lại & Tiêu đề
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = CardSurface),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(text = "← Quay lại", color = VitalCyan, fontSize = 12.sp)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "SOI CHI TIẾT DẠNG SÓNG",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 1. Thẻ thông tin sự kiện
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.5.dp, accentColor.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "SỰ KIỆN GHI NHẬN LÚC ${event.timeFormatted}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Class ID: ${event.classId}",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = event.label,
                    color = accentColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Độ tin cậy mô hình 1D-CNN:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "${"%.1f".format(event.confidence)}%",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Nhịp tim lúc xảy ra:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "${event.bpm} BPM",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Đồ thị phóng to 187 điểm dữ liệu (So sánh đối chiếu Baseline)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "ĐỐI CHIẾU DẠNG SÓNG (187 ĐIỂM DỮ LIỆU)",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Chú thích màu sắc
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng thực tế (Bất thường)", color = Color.White, fontSize = 10.sp)

                    Spacer(modifier = Modifier.width(16.dp))

                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(HealthyGreen))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng xoang mẫu (Baseline)", color = TextMuted, fontSize = 10.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Canvas vẽ đồ thị đối chiếu
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF070B10))
                        .border(1.dp, Color(0xFF13222E), RoundedCornerShape(10.dp))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val width = size.width
                        val height = size.height

                        // Lưới y tế
                        for (r in 1 until 6) {
                            val y = height * (r / 6f)
                            drawLine(color = MedicalGridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
                        }
                        for (c in 1 until 12) {
                            val x = width * (c / 12f)
                            drawLine(color = MedicalGridColor, start = Offset(x, 0f), end = Offset(x, height), strokeWidth = 1f)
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
                            color = HealthyGreen.copy(alpha = 0.5f),
                            style = Stroke(
                                width = 1.8f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        )

                        // Vẽ sóng thực tế của nhịp bất thường (nét liền đỏ/vàng nổi bật)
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
                            style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Giải thích bệnh học & Khuyến cáo
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "GHI CHÚ CHUYÊN MÔN",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (event.classId == 2) {
                        "Ngoại tâm thu thất (PVC) là một nhịp tim phụ phát sinh bất thường từ tâm thất trước khi nhịp xoang thông thường diễn ra. Dạng sóng thể hiện phức hợp QRS giãn rộng và sóng T đảo chiều so với đường cơ sở."
                    } else {
                        "Ngoại tâm thu trên thất (SVEB) xuất phát từ tâm nhĩ hoặc nút nhĩ thất trước chu kỳ tim bình thường. Sóng QRS thường giữ được hình dạng hẹp nhưng xuất hiện sớm hơn chu kỳ thông thường."
                    },
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}
