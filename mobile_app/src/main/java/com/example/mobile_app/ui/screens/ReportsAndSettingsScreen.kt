package com.example.mobile_app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiPillButton
import com.example.mobile_app.ui.theme.OneUiTheme

@Composable
fun ReportsAndSettingsScreen(
    packet: LiveEcgPacket,
    connectionState: ConnectionState,
    isBluetoothOn: Boolean,
    onOpenBluetoothConfig: () -> Unit,
    onOpenModelManagement: () -> Unit
) {
    val scrollState = rememberScrollState()
    val colors = OneUiTheme.colors
    val isConnected = connectionState == ConnectionState.CONNECTED && packet.isWatchConnected

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Tiêu đề One UI Large Header
        OneUiLargeHeader(
            title = "Cài đặt",
            subtitle = "Đồng bộ Wearable Data Layer & Quản lý mô hình AI"
        )

        // 2. Thẻ 1: CẤU HÌNH ĐỒNG BỘ WEARABLE DATA LAYER API
        OneUiCard(
            cornerRadius = 24.dp,
            onClick = onOpenBluetoothConfig
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(colors.cardSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "⌚", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Đồng bộ Wearable Data Layer API",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (isConnected) {
                                "Thiết bị: ${packet.connectedDeviceName ?: "Galaxy Watch 7"}"
                            } else {
                                "Chờ kết nối Google Data Layer"
                            },
                            color = if (isConnected) colors.success else colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isConnected) colors.success else colors.warning)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Nhận báo cáo phiên đo ECG 30s hoàn chỉnh từ Galaxy Watch 7 qua Google Play Services Wearable Data Layer API (sau khi đồng hồ đã hiển thị kết quả chi tiết của mô hình 1D-CNN).",
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            OneUiPillButton(
                text = "QUẢN LÝ KẾT NỐI DATA LAYER",
                onClick = onOpenBluetoothConfig,
                isPrimary = true
            )
        }

        // 3. Thẻ 2: THAY ĐỔI MÔ HÌNH AI (1D-CNN)
        OneUiCard(
            cornerRadius = 24.dp,
            onClick = onOpenModelManagement
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(colors.purpleBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "🧠", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Thay đổi mô hình AI",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Đang dùng: ${packet.activeModelName}",
                            color = colors.purple,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Chuyển đổi mô hình TensorFlow Lite 1D-CNN chạy trực tiếp trên vi xử lý Exynos W1000 của đồng hồ thông qua Wearable Data Layer API.",
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            OneUiPillButton(
                text = "CHỌN & NẠP MÔ HÌNH AI",
                onClick = onOpenModelManagement,
                isPrimary = false
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
