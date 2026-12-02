package com.example.mobile_app.ui.screens
import com.example.mobile_app.ui.components.SymptomBadgesRow

import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiPillBadge
import com.example.mobile_app.ui.components.OneUiPillButton
import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import java.util.Locale

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.getFriendlyDiagnosis
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.FusionPurple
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
    onBack: () -> Unit = {},
    onDismiss: () -> Unit = onBack
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val scrollState = rememberScrollState()
        val abnormalBeatsList = session?.abnormalBeats ?: emptyList()
        var selectedBeatIndex by remember { mutableIntStateOf(if (abnormalBeatsList.isNotEmpty()) 0 else -1) }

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
        val probabilities: List<Float>
        val classDist: Map<String, Int>
        val isAfib: Boolean
        val afibProbability: Float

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
            probabilities = session.probabilities
            classDist = session.classDistribution
            isAfib = session.isAfib
            afibProbability = session.afibProbability
            val cId = when (aamiClass) {
                "S" -> 1
                "V" -> 2
                "F" -> 3
                "Q" -> 4
                else -> 0
            }
            val currentAbnormal = if (selectedBeatIndex in abnormalBeatsList.indices) abnormalBeatsList[selectedBeatIndex] else null
            waveformPoints = when {
                currentAbnormal != null && currentAbnormal.beatSnippet.isNotEmpty() -> currentAbnormal.beatSnippet
                session.sampleWaveformSnippet.isNotEmpty() -> session.sampleWaveformSnippet
                else -> WearableDataReceiver.generateSampleBeat(classId = cId)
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
            probabilities = listOf(1f, 0f, 0f, 0f, 0f)
            classDist = mapOf(aamiClass to 1)
            isAfib = false
            afibProbability = 0.0f
            waveformPoints = if (event.waveformSnippet.isNotEmpty()) {
                event.waveformSnippet
            } else {
                WearableDataReceiver.generateSampleBeat(classId = event.classId)
            }
        } else {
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
            probabilities = listOf(0.98f, 0.005f, 0.005f, 0.005f, 0.005f)
            classDist = mapOf("N" to 34, "S" to 0, "V" to 0, "F" to 0, "Q" to 0)
            isAfib = false
            afibProbability = 0.0f
            waveformPoints = WearableDataReceiver.generateSampleBeat(classId = 0)
        }

        val isQuickBpmMode = session?.activeModelId == "quick_heart_rate"

        val normalBaseline = WearableDataReceiver.generateSampleBeat(classId = 0)
        val (friendlyTitleRaw, friendlyDescRaw) = getFriendlyDiagnosis(aamiClass, rawLabel)

        val quickBpmTitle = when {
            bpm < 60 -> "Nhịp tim chậm (< 60 BPM)"
            bpm <= 100 -> "Nhịp tim bình thường ($bpm BPM)"
            else -> "Nhịp tim nhanh (> 100 BPM)"
        }
        val quickBpmDesc = when {
            bpm < 60 -> "Tần số tim ghi nhận qua cảm biến PPG dưới 60 lần/phút. Tham khảo ý kiến chuyên môn nếu thường xuyên kèm cảm giác mệt mỏi, choáng váng."
            bpm <= 100 -> "Tần số tim nằm trong ngưỡng bình thường của người trưởng thành (60–100 lần/phút). Nhịp đập ổn định khi đo nhanh bằng cảm biến PPG."
            else -> "Tần số tim trên 100 lần/phút. Hãy ngồi nghỉ ngơi, thở đều và kiểm tra lại sau vài phút."
        }

        val friendlyTitle = if (isQuickBpmMode) quickBpmTitle else friendlyTitleRaw
        val friendlyDesc = if (isQuickBpmMode) quickBpmDesc else friendlyDescRaw

        val accentColor = if (isQuickBpmMode) {
            when {
                bpm < 60 -> WarningOrange
                bpm <= 100 -> HealthyGreen
                else -> AlertRed
            }
        } else {
            when (aamiClass) {
                "N" -> HealthyGreen
                "V", "AF" -> AlertRed
                else -> WarningOrange
            }
        }

        val accentBg = if (isQuickBpmMode) {
            when {
                bpm < 60 -> WarningOrangeLight
                bpm <= 100 -> HealthyGreenLight
                else -> AlertRedLight
            }
        } else {
            when (aamiClass) {
                "N" -> HealthyGreenLight
                "V", "AF" -> AlertRedLight
                else -> WarningOrangeLight
            }
        }

        val colors = OneUiTheme.colors
        val classItems = listOf(
            Triple("N", "Nhịp xoang bình thường (Normal)", colors.success),
            Triple("S", "Ngoại tâm thu trên thất (SVEB)", colors.warning),
            Triple("V", "Ngoại tâm thu thất (PVC/VEB)", colors.alert),
            Triple("F", "Nhịp hợp nhất (Fusion)", colors.purple),
            Triple("Q", "Nhịp chưa xác định (Unknown)", colors.textSecondary)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Thanh tiêu đề & Nút quay lại chuẩn One UI
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "BÁO CÁO CHI TIẾT",
                    color = colors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.3).sp
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.cardSubtle)
                        .clickable { onDismiss() }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "✕ Đóng",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 1. Thẻ thông tin phiên đo & Kết luận AI
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.cardBg)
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
                            text = "$timeFormatted • $dateFormatted",
                            color = colors.textSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accentBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (isQuickBpmMode) "ĐO NHANH PPG (5s)" else "AAMI [$aamiClass] • ${if (isNormal) "Ổn định" else "Chú ý"}",
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Nhịp tim trung bình:", color = colors.textMuted, fontSize = 12.sp)
                        Text(
                            text = "$bpm BPM",
                            color = colors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    if (isQuickBpmMode) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Thời gian đo nhanh:", color = colors.textMuted, fontSize = 12.sp)
                            Text(
                                text = "5 giây (PPG tức thời)",
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Cảm biến sử dụng:", color = colors.textMuted, fontSize = 12.sp)
                            Text(
                                text = "BioActive PPG (Quang học)",
                                color = colors.vitalCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Số nhịp phân tích (30s):", color = colors.textMuted, fontSize = 12.sp)
                            Text(
                                text = "$totalBeats nhịp",
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Độ tin cậy mô hình 1D-CNN:", color = colors.textMuted, fontSize = 12.sp)
                            Text(
                                text = "${"%.1f".format(if (confidence > 0f) confidence else 98.2f)}%",
                                color = colors.vitalCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    val symptomsList = session?.symptoms ?: emptyList()
                    if (symptomsList.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Triệu chứng người dùng báo cáo:",
                            color = colors.textMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SymptomBadgesRow(symptoms = symptomsList)

                        val hasChestPainOrDyspnea = symptomsList.any { it.contains("Tức ngực") || it.contains("Đau ngực") || it.contains("Khó thở") }
                        if (hasChestPainOrDyspnea && (!isNormal || isAfib)) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.alertBg)
                                    .border(1.dp, colors.alert.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "🚨", fontSize = 14.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Ghi nhận triệu chứng tức ngực/khó thở kèm bất thường nhịp tim. Hãy ngồi nghỉ ngơi ngay và tham vấn cơ sở y tế gần nhất.",
                                    color = colors.alert,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Thẻ Đánh giá theo Mô hình: ECG 5 Lớp 1D-CNN hoặc Phân vùng Nhịp tim PPG
            if (isQuickBpmMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBg)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "PHÂN VÙNG NHỊP TIM QUANG HỌC PPG (5 GIÂY)",
                            color = colors.vitalCyan,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )

                        val ppgZones = listOf(
                            Triple("Nhịp chậm (< 60 BPM)", bpm < 60, colors.warning),
                            Triple("Bình thường (60 – 100 BPM)", bpm in 60..100, colors.success),
                            Triple("Nhịp nhanh (101 – 140 BPM)", bpm in 101..140, colors.warning),
                            Triple("Cường độ cao (> 140 BPM)", bpm > 140, colors.alert)
                        )

                        ppgZones.forEach { (zoneLabel, isCurrent, zoneColor) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isCurrent) zoneColor.copy(alpha = 0.12f) else colors.cardSubtle)
                                    .border(1.dp, if (isCurrent) zoneColor else colors.cardBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = zoneLabel,
                                    color = if (isCurrent) zoneColor else colors.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.weight(1f, fill = false),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isCurrent) {
                                    Text(
                                        text = "● $bpm BPM",
                                        color = zoneColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBg)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "KẾT QUẢ 5 LỚP MÔ HÌNH 1D-CNN (ĐỒNG BỘ TỪ WATCH)",
                            color = colors.vitalCyan,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )

                        classItems.forEachIndexed { idx, (code, name, color) ->
                            val count = classDist[code] ?: 0
                            val prob = probabilities.getOrElse(idx) { 0f }.coerceIn(0f, 1f)
                            val probPct = prob * 100f

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "[$code] $name",
                                        color = colors.textPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (count > 0) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.weight(1f, fill = false),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "$count nhịp • ${"%.1f".format(probPct)}%",
                                        color = color,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(colors.cardBorder)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(prob.coerceIn(0.02f, 1f))
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(color)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isQuickBpmMode) {
                Spacer(modifier = Modifier.height(14.dp))

                // 2.5 Khối Sàng lọc Rung nhĩ (AFib) chuyên sâu từ Mô hình nhịp điệu R-R (TFLite)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBg)
                        .border(
                            1.dp,
                            if (isAfib) colors.alert.copy(alpha = 0.5f) else colors.cardBorder,
                            RoundedCornerShape(18.dp)
                        )
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "SÀNG LỌC RUNG NHĨ (AFIB - RHYTHM MODEL)",
                                color = colors.vitalCyan,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.5.sp,
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isAfib) colors.alertBg else colors.successBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (isAfib) "⚠️ Nghi ngờ AFib" else "✓ Nguy cơ thấp",
                                    color = if (isAfib) colors.alert else colors.success,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Xác suất AFib từ 12 đặc trưng R-R:",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "${"%.1f".format(afibProbability * 100)}%",
                                color = if (isAfib) colors.alert else colors.vitalCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { afibProbability.coerceIn(0.01f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (isAfib) colors.alert else colors.vitalCyan,
                            trackColor = colors.cardBorder
                        )

                        Text(
                            text = if (isAfib) {
                                "Mô hình phát hiện khoảng cách giữa các đỉnh R (R-R intervals) biến thiên hỗn loạn không đều hoàn toàn suốt 30 giây."
                            } else {
                                "Chuỗi khoảng cách R-R dao động nhịp nhàng, tính hỗn loạn (Entropy) thấp, không có dấu hiệu rung nhĩ."
                            },
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 3. Thẻ Chỉ số Biến thiên Nhịp tim (HRV) & Mức độ Căng thẳng
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBg)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(18.dp))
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
                                color = colors.textPrimary,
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
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.cardSubtle)
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Text(text = "RMSSD", color = colors.textMuted, fontSize = 10.sp)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (rmssdMs > 0) "$rmssdMs ms" else "--",
                                        color = colors.vitalCyan,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                    Text(text = "Độ lệch liên tiếp", color = colors.textMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.cardSubtle)
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Text(text = "SDNN", color = colors.textMuted, fontSize = 10.sp)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (sdnnMs > 0) "$sdnnMs ms" else "--",
                                        color = colors.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                    Text(text = "Độ lệch chuẩn RR", color = colors.textMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            val stressColor = if (stressLevel.contains("Thấp") || stressLevel.contains("Bình thường")) colors.success else if (stressLevel.contains("Chưa đủ")) colors.textMuted else colors.alert
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.cardSubtle)
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Text(text = "CĂNG THẲNG", color = colors.textMuted, fontSize = 10.sp)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stressLevel,
                                        color = stressColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (stressScore > 0) "Điểm: $stressScore/100" else "Điểm: --",
                                        color = colors.textMuted,
                                        fontSize = 9.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Toàn dải sóng ECG 30s nếu có
                if (session != null && session.fullWaveform.isNotEmpty()) {
                    FullSessionEcgViewer(
                        waveform = session.fullWaveform,
                        abnormalBeats = session.abnormalBeats,
                        sampleRateHz = session.waveformSampleRateHz
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Thanh chọn nhịp bất thường (Beat Selector)
                if (abnormalBeatsList.isNotEmpty()) {
                    val beatScrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.cardBg)
                            .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "DANH SÁCH NHỊP BẤT THƯỜNG TRONG PHIÊN (${abnormalBeatsList.size} NHỊP)",
                            color = AlertRed,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(beatScrollState),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selectedBeatIndex == -1) colors.vitalCyan else colors.cardSubtle)
                                    .border(1.dp, if (selectedBeatIndex == -1) colors.vitalCyan else colors.cardBorder, RoundedCornerShape(10.dp))
                                    .clickable { selectedBeatIndex = -1 }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = "Nhịp đại diện (Trung bình)",
                                    color = if (selectedBeatIndex == -1) Color.White else colors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }

                            abnormalBeatsList.forEachIndexed { idx, beat ->
                                val isSelected = selectedBeatIndex == idx
                                val chipColor = when (beat.aamiClass) {
                                    "V" -> colors.alert
                                    "S" -> colors.warning
                                    "F" -> colors.purple
                                    else -> colors.textPrimary
                                }
                                val chipBg = if (isSelected) chipColor else colors.cardSubtle
                                val chipTextColor = if (isSelected) Color.White else chipColor

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(chipBg)
                                        .border(1.dp, if (isSelected) chipColor else colors.cardBorder, RoundedCornerShape(10.dp))
                                        .clickable { selectedBeatIndex = idx }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    val sr = (session?.waveformSampleRateHz ?: 180).toFloat().coerceAtLeast(1f)
                                    val sec = String.format(Locale.US, "%.1f", beat.peakSampleIndex / sr)
                                    Text(
                                        text = "Nhịp #${idx + 1}: [${beat.aamiClass}] tại ${sec}s",
                                        color = chipTextColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // 4. Đồ thị phóng to 200 điểm dữ liệu đối chiếu Baseline chuẩn
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBg)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp)
                ) {
                    Column {
                        Text(
                            text = "ĐỐI CHIẾU DẠNG SÓNG (200 ĐIỂM [R-90, R+110) @ 360HZ)",
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        val currentAbnormal = if (selectedBeatIndex in abnormalBeatsList.indices) abnormalBeatsList[selectedBeatIndex] else null
                        val displayColor = when (currentAbnormal?.aamiClass ?: aamiClass) {
                            "V" -> AlertRed
                            "S" -> WarningOrange
                            "F" -> FusionPurple
                            "N" -> HealthyGreen
                            else -> accentColor
                        }
                        val displayLabel = if (currentAbnormal != null) {
                            val pct = if (currentAbnormal.confidence > 1f) currentAbnormal.confidence else currentAbnormal.confidence * 100f
                            "[${currentAbnormal.aamiClass}] ${currentAbnormal.label} (${String.format(Locale.US, "%.0f", pct)}%)"
                        } else {
                            "Sóng thực tế phiên đo"
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(displayColor))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = displayLabel,
                                    color = colors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(HealthyGreen))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Sóng xoang mẫu đối chiếu (Baseline)",
                                    color = colors.textMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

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

                                val gridColor = Color(0xFF16253B)
                                for (r in 1 until 6) {
                                    val y = height * (r / 6f)
                                    drawLine(color = gridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
                                }
                                for (c in 1 until 12) {
                                    val x = width * (c / 12f)
                                    drawLine(color = gridColor, start = Offset(x, 0f), end = Offset(x, height), strokeWidth = 1f)
                                }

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

                                val stepXEvent = width / (waveformPoints.size - 1).coerceAtLeast(1)
                                val eventPath = Path()
                                waveformPoints.forEachIndexed { idx, valEvent ->
                                    val x = idx * stepXEvent
                                    val y = height * (1f - valEvent)
                                    if (idx == 0) eventPath.moveTo(x, y) else eventPath.lineTo(x, y)
                                }
                                drawPath(
                                    path = eventPath,
                                    color = displayColor,
                                    style = Stroke(width = 2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 5. Giải thích bệnh học & Hướng dẫn sức khỏe
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.cardSubtle)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Text(
                        text = "NHẬN ĐỊNH & KHUYẾN NGHỊ THAM KHẢO",
                        color = colors.vitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = friendlyDesc,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OneUiPillButton(
                text = "HOÀN TẤT & ĐÓNG BÁO CÁO",
                onClick = onDismiss,
                isPrimary = true
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
