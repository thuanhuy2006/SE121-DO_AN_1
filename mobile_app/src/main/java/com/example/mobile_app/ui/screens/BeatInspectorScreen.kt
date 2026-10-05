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
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.getFriendlyDiagnosis
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.HealthyGreenLight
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
    session: EcgSessionRecord? = null,
    event: ArrhythmiaEvent? = null,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()

    // 1. Phân giải thông tin từ session hoặc event
    val timeFormatted: String
    val dateFormatted: String
    val aamiClass: String
    val rawLabel: String
    val confidence: Float
    val bpm: Int
    val isNormal: Boolean
    val waveformPoints: List<Float>
    val rmssdMs: Int
    val sdnnMs: Int
    val stressLevel: String
    val stressScore: Int
    val sqiScore: Int
    val totalBeats: Int

    if (session != null) {
        timeFormatted = session.timeFormatted
        dateFormatted = session.dateFormatted
        aamiClass = session.aamiClass
        rawLabel = session.diagnosisLabel
        confidence = session.confidence
        bpm = session.avgBpm
        isNormal = session.isNormal
        rmssdMs = session.rmssdMs
        sdnnMs = session.sdnnMs
        stressLevel = session.stressLevel
        stressScore = session.stressScore
        sqiScore = session.sqiScore
        totalBeats = session.totalBeats
        val cId = when (aamiClass) {
            "S" -> 1
            "V" -> 2
            "F" -> 3
            "Q" -> 4
            else -> 0
        }
        waveformPoints = if (session.sampleWaveformSnippet.isNotEmpty()) {
            session.sampleWaveformSnippet
        } else {
            WearableDataReceiver.generateSampleBeat(classId = cId)
        }
    } else if (event != null) {
        timeFormatted = event.timeFormatted
        dateFormatted = "Hôm nay"
        aamiClass = when (event.classId) {
            1 -> "S"
            2 -> "V"
            3 -> "F"
            4 -> "Q"
            else -> "N"
        }
        rawLabel = event.label
        confidence = event.confidence
        bpm = event.bpm
        isNormal = event.classId == 0
        rmssdMs = 38
        sdnnMs = 42
        stressLevel = "Bình thường"
        stressScore = 40
        sqiScore = 92
        totalBeats = 1
        waveformPoints = if (event.waveformSnippet.isNotEmpty()) {
            event.waveformSnippet
        } else {
            WearableDataReceiver.generateSampleBeat(classId = event.classId)
        }
    } else {
        // Fallback mặc định
        timeFormatted = "--:--:--"
        dateFormatted = "--/--/----"
        aamiClass = "N"
        rawLabel = "Nhịp xoang bình thường"
        confidence = 98.0f
        bpm = 72
        isNormal = true
        rmssdMs = 42
        sdnnMs = 46
        stressLevel = "Bình thường"
        stressScore = 35
        sqiScore = 95
        totalBeats = 34
        waveformPoints = WearableDataReceiver.generateSampleBeat(classId = 0)
    }

    val normalBaseline = WearableDataReceiver.generateSampleBeat(classId = 0)
    val accentColor = when (aamiClass) {
        "N" -> HealthyGreen
        "V" -> AlertRed
        else -> WarningOrange
    }
    val accentBg = when (aamiClass) {
        "N" -> HealthyGreenLight
        "V" -> AlertRedLight
        else -> WarningOrangeLight
    }

    val (friendlyTitle, friendlyDesc) = getFriendlyDiagnosis(aamiClass, rawLabel)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Thanh tiêu đề & Nút quay lại
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = VitalCyanLight),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(text = "← Quay lại", color = VitalCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "SOI CHI TIẾT DẠNG SÓNG",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 1. Thẻ thông tin phiên đo & Kết luận AI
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
                        text = "PHIÊN ĐO: $timeFormatted • $dateFormatted",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isNormal) HealthyGreenLight else AlertRedLight)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isNormal) "Ổn định" else "Lưu ý",
                            color = if (isNormal) HealthyGreen else AlertRed,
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
                        text = friendlyTitle,
                        color = accentColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Nhịp tim trung bình:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "$bpm BPM",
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
                    Text(text = "Số nhịp phân tích (30s):", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "$totalBeats nhịp",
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
                    Text(text = "Độ tin cậy mô hình 1D-CNN:", color = TextMuted, fontSize = 12.sp)
                    Text(
                        text = "${"%.1f".format(confidence)}%",
                        color = VitalCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. Thẻ Chỉ số Biến thiên Nhịp tim (HRV) & Mức độ Căng thẳng (Hạng mục 3)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                .padding(14.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CHỈ SỐ BIẾN THIÊN NHỊP TIM (HRV)",
                        color = TextPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        text = "SQI: $sqiScore%",
                        color = if (sqiScore >= 70) HealthyGreen else WarningOrange,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Cột RMSSD
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CardSurfaceSubtle)
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(text = "RMSSD", color = TextMuted, fontSize = 10.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(text = "$rmssdMs ms", color = VitalCyan, fontSize = 14.sp, fontWeight = FontWeight.Black)
                            Text(text = "Độ lệch liên tiếp", color = TextMuted, fontSize = 9.sp)
                        }
                    }

                    // Cột SDNN
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CardSurfaceSubtle)
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(text = "SDNN", color = TextMuted, fontSize = 10.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(text = "$sdnnMs ms", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Black)
                            Text(text = "Độ lệch chuẩn RR", color = TextMuted, fontSize = 9.sp)
                        }
                    }

                    // Cột Mức độ Stress
                    val stressColor = if (stressLevel.contains("Thấp") || stressLevel.contains("Bình thường")) HealthyGreen else AlertRed
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CardSurfaceSubtle)
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(text = "CĂNG THẲNG", color = TextMuted, fontSize = 10.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(text = stressLevel, color = stressColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(text = "Điểm: $stressScore/100", color = TextMuted, fontSize = 9.sp)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Đồ thị phóng to 200 điểm dữ liệu đối chiếu Baseline chuẩn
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
                    text = "ĐỐI CHIẾU DẠNG SÓNG (200 ĐIỂM DỮ LIỆU)",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Chú thích màu sắc
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Sóng thực tế phiên đo", color = TextPrimary, fontSize = 11.sp)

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
                            color = HealthyGreen.copy(alpha = 0.55f),
                            style = Stroke(
                                width = 1.6f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        )

                        // Vẽ sóng thực tế
                        val stepXEvent = width / (waveformPoints.size - 1).coerceAtLeast(1)
                        val eventPath = Path()
                        waveformPoints.forEachIndexed { idx, valEvent ->
                            val x = idx * stepXEvent
                            val y = height * (1f - valEvent)
                            if (idx == 0) eventPath.moveTo(x, y) else eventPath.lineTo(x, y)
                        }
                        drawPath(
                            path = eventPath,
                            color = accentColor,
                            style = Stroke(width = 2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 4. Giải thích bệnh học & Hướng dẫn sức khỏe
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
                    text = "HƯỚNG DẪN SỨC KHỎE",
                    color = VitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = friendlyDesc,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
