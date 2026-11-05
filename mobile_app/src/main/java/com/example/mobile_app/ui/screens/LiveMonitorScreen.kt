package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiPillBadge
import com.example.mobile_app.ui.components.OneUiPillButton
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.theme.*

private data class AamiSummaryMeta(
    val key: String,
    val label: String,
    val color: Color
)

@Composable
fun LiveMonitorScreen(
    packet: LiveEcgPacket,
    latestSession: EcgSessionRecord? = null,
    sessionHistory: List<EcgSessionRecord> = emptyList(),
    dailySummary: DailyHeartSummary = DailyHeartSummary(),
    onSyncNow: () -> Unit = {},
    onOpenDevicePairing: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
    var inspectingSession by remember { mutableStateOf<EcgSessionRecord?>(null) }

    val colors = OneUiTheme.colors
    val aamiMetaList = remember(colors) {
        listOf(
            AamiSummaryMeta("N", "Nhịp xoang bình thường (Normal)", colors.success),
            AamiSummaryMeta("S", "Ngoại tâm thu trên thất (SVEB)", colors.warning),
            AamiSummaryMeta("V", "Ngoại tâm thu thất (PVC/VEB)", colors.alert),
            AamiSummaryMeta("F", "Nhịp hợp nhất (Fusion)", colors.purple),
            AamiSummaryMeta("Q", "Nhịp chưa xác định (Unknown)", colors.textSecondary)
        )
    }

    // Tính tổng phân bố 5 lớp AAMI tích lũy trên toàn bộ lịch sử đo
    val aggregateClassCounts = remember(sessionHistory) {
        val counts = mutableMapOf("N" to 0, "S" to 0, "V" to 0, "F" to 0, "Q" to 0)
        for (s in sessionHistory) {
            for (k in counts.keys) {
                counts[k] = (counts[k] ?: 0) + (s.classDistribution[k] ?: 0)
            }
        }
        counts
    }
    val totalAggregateBeats = remember(aggregateClassCounts, dailySummary) {
        val sumFromDist = aggregateClassCounts.values.sum()
        if (sumFromDist > 0) sumFromDist else dailySummary.totalBeatsToday
    }

    val avgRmssd = remember(sessionHistory) {
        val valid = sessionHistory.map { it.rmssdMs }.filter { it > 0 }
        if (valid.isNotEmpty()) valid.average().toInt() else 0
    }
    val avgSqi = remember(sessionHistory) {
        val valid = sessionHistory.map { it.sqiScore }.filter { it > 0 }
        if (valid.isNotEmpty()) valid.average().toInt() else 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OneUiLargeHeader(
            title = "Điện tâm đồ",
            subtitle = if (packet.isWatchConnected) "${packet.connectedDeviceName ?: "Galaxy Watch 7"} • Đã kết nối Data Layer" else "Chờ kết nối Galaxy Watch 7"
        )
        // 1. Thanh trạng thái đồng bộ Wearable Data Layer API
        DataLayerStatusBar(
            packet = packet,
            onSyncNow = onSyncNow,
            onOpenDevicePairing = onOpenDevicePairing
        )

        // 2. Thẻ hướng dẫn quy trình đo trên Đồng hồ -> Đồng bộ báo cáo sang Mobile
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "⌚", fontSize = 22.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Quy trình: Đo & Xem chi tiết trên Watch → Đồng bộ Data Layer",
                    color = colors.ecgCoral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Sau khi đo 30s trên Galaxy Watch 7, kết quả 5 lớp mô hình 1D-CNN sẽ hiển thị trực tiếp trên đồng hồ trước, sau đó tự động đồng bộ sang Mobile qua Wearable Data Layer API.",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }

        if (packet.isMeasuring) {
            WatchMeasuringProgressCard(packet = packet)
        }

        // 3. BÁO CÁO PHIÊN ĐO MỚI NHẤT TỪ GALAXY WATCH 7
        Text(
            text = "BÁO CÁO PHIÊN ĐO MỚI NHẤT (TỪ WATCH)",
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp
        )

        if (latestSession != null) {
            LatestSessionReportCard(
                session = latestSession,
                activeModelName = packet.activeModelName,
                aamiMetaList = aamiMetaList,
                onInspect = { inspectingSession = latestSession }
            )
        } else {
            EmptyLatestReportCard(onSyncNow = onSyncNow)
        }

        // 4. TỔNG HỢP DỮ LIỆU LỊCH SỬ ĐO (AGGREGATED ANALYTICS)
        Text(
            text = "TỔNG HỢP THỐNG KÊ LỊCH SỬ ĐO (${sessionHistory.size} PHIÊN)",
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp
        )

        AggregatedHistoryOverviewCard(
            sessionCount = sessionHistory.size,
            dailySummary = dailySummary,
            avgRmssd = avgRmssd,
            avgSqi = avgSqi,
            aggregateClassCounts = aggregateClassCounts,
            totalAggregateBeats = totalAggregateBeats,
            aamiMetaList = aamiMetaList
        )

        // 5. Khuyến cáo an toàn y khoa theo chuẩn GEMINI.md
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "ℹ️", fontSize = 15.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Kết quả phân loại 1D-CNN trên đạo trình duy nhất (Lead I) chỉ mang tính sàng lọc tham khảo kỹ thuật, chưa qua kiểm duyệt lâm sàng và không thay thế chẩn đoán y khoa.",
                color = colors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    inspectingSession?.let { session ->
        BeatInspectorScreen(
            session = session,
            onDismiss = { inspectingSession = null }
        )
    }
}

@Composable
private fun DataLayerStatusBar(
    packet: LiveEcgPacket,
    onSyncNow: () -> Unit,
    onOpenDevicePairing: () -> Unit
) {
    val colors = OneUiTheme.colors
    Row(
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clickable { onOpenDevicePairing() }
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (packet.isWatchConnected) colors.success else colors.warning)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = if (packet.isWatchConnected) {
                        "${packet.connectedDeviceName ?: "Galaxy Watch 7"} • Wearable Data Layer"
                    } else {
                        "Wearable Data Layer • Chờ kết nối Watch"
                    },
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = packet.statusMessage,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.vitalCyanBg)
                    .border(1.dp, colors.vitalCyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .clickable { onSyncNow() }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Đồng bộ",
                    color = colors.vitalCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.cardSubtle)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(10.dp))
                    .clickable { onOpenDevicePairing() }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Kết nối",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun LatestSessionReportCard(
    session: EcgSessionRecord,
    activeModelName: String,
    aamiMetaList: List<AamiSummaryMeta>,
    onInspect: () -> Unit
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

    OneUiCard(
        cornerRadius = 24.dp,
        borderColor = accentColor.copy(alpha = 0.35f)
    ) {
        // Hero Metric: Nhịp tim trung bình lớn chuẩn Samsung Health Monitor
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "KẾT QUẢ ĐO GẦN NHẤT",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${session.avgBpm}",
                        color = colors.textPrimary,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1).sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "BPM",
                        color = colors.ecgCoral,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                }
            }

            OneUiPillBadge(
                text = if (isNormal) "✓ Nhịp xoang" else "[${session.aamiClass}] Ngoại tâm thu",
                backgroundColor = badgeBg,
                textColor = accentColor
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = session.diagnosisLabel,
            color = accentColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 21.sp
        )

        Text(
            text = "${session.timeFormatted} • ${session.dateFormatted} • Mô hình: $activeModelName",
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(10.dp))
        // Header: Thời gian & Nhãn AAMI
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "AAMI [${session.aamiClass}]",
                        color = accentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${session.timeFormatted} • ${session.dateFormatted}",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Text(
                text = "Độ tin cậy ${"%.1f".format(session.confidence)}%",
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Kết luận sàng lọc từ model 1D-CNN
        Text(
            text = session.diagnosisLabel,
            color = accentColor,
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            lineHeight = 22.sp
        )

        Text(
            text = "Mô hình suy luận trên Watch: $activeModelName",
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )

        // 4 Chỉ số sinh tồn chính của phiên đo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SummaryMetricColumn("NHỊP TIM TB", "${session.avgBpm} BPM", colors.textPrimary)
            Box(modifier = Modifier.width(1.dp).height(26.dp).background(colors.cardBorder))
            SummaryMetricColumn("SỐ NHỊP (30S)", "${session.totalBeats} nhịp", colors.ecgCoral)
            Box(modifier = Modifier.width(1.dp).height(26.dp).background(colors.cardBorder))
            SummaryMetricColumn("HRV RMSSD", if (session.rmssdMs > 0) "${session.rmssdMs} ms" else "--", colors.purple)
            Box(modifier = Modifier.width(1.dp).height(26.dp).background(colors.cardBorder))
            SummaryMetricColumn("CHẤT LƯỢNG", "SQI ${session.sqiScore}%", colors.success)
        }

        // Chi tiết 5 lớp mô hình 1D-CNN đã huấn luyện (N, S, V, F, Q) của phiên mới nhất
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = "KẾT QUẢ CHI TIẾT 5 LỚP 1D-CNN (PHIÊN ĐO MỚI NHẤT)",
                color = colors.vitalCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )

            aamiMetaList.forEachIndexed { index, meta ->
                val count = session.classDistribution[meta.key] ?: 0
                val prob = session.probabilities.getOrElse(index) { 0f }.coerceIn(0f, 1f)
                val probPct = prob * 100f

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${meta.key}] ${meta.label}",
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = if (count > 0) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = "$count nhịp • Softmax ${"%.1f".format(probPct)}%",
                            color = meta.color,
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
                                .background(meta.color)
                        )
                    }
                }
            }
        }

        // Toàn dải sóng 30s với vùng highlight loạn nhịp (hoặc nhịp mẫu 200 điểm)
        if (session.fullWaveform.isNotEmpty()) {
            FullSessionEcgViewer(
                waveform = session.fullWaveform,
                abnormalBeats = session.abnormalBeats
            )
        } else if (session.sampleWaveformSnippet.size >= 10) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.ecgPaperBg)
                    .border(1.dp, colors.ecgGridMajor, RoundedCornerShape(14.dp))
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Phức hợp QRS đại diện (200 mẫu @ 360 Hz)",
                        color = colors.textSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Lead I • Đỉnh R tại mẫu 90",
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    val pts = session.sampleWaveformSnippet
                    val w = size.width
                    val h = size.height
                    val rPeakX = w * (90f / pts.size.coerceAtLeast(1))
                    drawLine(
                        color = Color(0xFFFFB4A9),
                        start = Offset(rPeakX, 0f),
                        end = Offset(rPeakX, h),
                        strokeWidth = 1.5f
                    )
                    val stepX = w / (pts.size - 1).coerceAtLeast(1)
                    val path = Path()
                    pts.forEachIndexed { idx, v ->
                        val x = idx * stepX
                        val y = h * (1f - v.coerceIn(0f, 1f))
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = accentColor,
                        style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Nút mở Báo cáo dạng viên thuốc chuẩn Samsung One UI
        OneUiPillButton(
            text = "XEM BÁO CÁO PHÂN TÍCH CHI TIẾT",
            onClick = onInspect,
            isPrimary = true
        )
    }
}

@Composable
private fun EmptyLatestReportCard(onSyncNow: () -> Unit) {
    val colors = OneUiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(20.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text = "⌚", fontSize = 34.sp)
        Text(
            text = "Chưa có báo cáo phiên đo nào được đồng bộ",
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = "Hãy thực hiện đo ECG 30 giây trên Galaxy Watch 7. Sau khi đồng hồ hiển thị kết quả chi tiết của mô hình 1D-CNN, báo cáo sẽ tự động được đẩy sang điện thoại qua Wearable Data Layer API.",
            color = colors.textSecondary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 17.sp
        )
        Button(
            onClick = onSyncNow,
            colors = ButtonDefaults.buttonColors(containerColor = colors.ecgCoral, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(text = "Kiểm tra & Đồng bộ từ Data Layer", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AggregatedHistoryOverviewCard(
    sessionCount: Int,
    dailySummary: DailyHeartSummary,
    avgRmssd: Int,
    avgSqi: Int,
    aggregateClassCounts: Map<String, Int>,
    totalAggregateBeats: Int,
    aamiMetaList: List<AamiSummaryMeta>
) {
    val colors = OneUiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(if (colors.isDark) 0.dp else 4.dp, RoundedCornerShape(22.dp), ambientColor = Color(0x0F0F172A))
            .clip(RoundedCornerShape(22.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(22.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hàng 1: Tổng số phiên, Tổng số nhịp, Tỷ lệ nhịp xoang N
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StatSummaryBox(
                title = "TỔNG SỐ PHIÊN",
                value = "$sessionCount phiên",
                sub = "Lưu trữ trên máy",
                color = colors.ecgCoral,
                modifier = Modifier.weight(1f)
            )
            StatSummaryBox(
                title = "TỔNG NHỊP ĐÃ ĐO",
                value = "$totalAggregateBeats nhịp",
                sub = "Phân đoạn R-Peak",
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            StatSummaryBox(
                title = "TỶ LỆ NHỊP N",
                value = "${"%.1f".format(dailySummary.normalRatioPercent)}%",
                sub = "Nhịp xoang ổn định",
                color = colors.success,
                modifier = Modifier.weight(1f)
            )
        }

        // Hàng 2: Nhịp tim TB / Thấp nhất / Cao nhất / HRV TB
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SummaryMetricColumn("BPM TRUNG BÌNH", if (dailySummary.avgBpm > 0) "${dailySummary.avgBpm}" else "--", colors.textPrimary)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("BPM THẤP NHẤT", if (dailySummary.minBpm > 0) "${dailySummary.minBpm}" else "--", colors.success)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("BPM CAO NHẤT", if (dailySummary.maxBpm > 0) "${dailySummary.maxBpm}" else "--", colors.warning)
            Box(modifier = Modifier.width(1.dp).height(24.dp).background(colors.cardBorder))
            SummaryMetricColumn("HRV RMSSD TB", if (avgRmssd > 0) "$avgRmssd ms" else "--", colors.purple)
        }

        // Hàng 3: Bảng tổng hợp phân bố 5 lớp AAMI (N, S, V, F, Q) tích lũy qua toàn bộ lịch sử
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.cardSubtle)
                .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TỔNG HỢP PHÂN BỐ 5 LỚP AAMI TOÀN LỊCH SỬ",
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black
                )
                if (avgSqi > 0) {
                    Text(
                        text = "SQI TB: $avgSqi%",
                        color = HealthyGreen,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            val safeTotal = totalAggregateBeats.coerceAtLeast(1)
            aamiMetaList.forEach { meta ->
                val count = aggregateClassCounts[meta.key] ?: 0
                val ratio = if (totalAggregateBeats > 0) count.toFloat() / safeTotal else 0f
                val pct = ratio * 100f

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Nhóm ${meta.key} • ${meta.label}",
                            color = colors.textSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$count nhịp (${"%.1f".format(pct)}%)",
                            color = meta.color,
                            fontSize = 11.5.sp,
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
                                .fillMaxWidth(ratio.coerceIn(if (count > 0) 0.03f else 0f, 1f))
                                .clip(RoundedCornerShape(3.dp))
                                .background(meta.color)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatSummaryBox(
    title: String,
    value: String,
    sub: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val colors = OneUiTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.cardSubtle)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = colors.textMuted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            color = color,
            fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = sub,
            color = colors.textSecondary,
            fontSize = 9.5.sp,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun SummaryMetricColumn(
    label: String,
    value: String,
    valueColor: Color
) {
    val colors = OneUiTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
    }
}
