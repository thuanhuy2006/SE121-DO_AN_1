package com.example.mobile_app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
    onOpenModelManagement: () -> Unit,
    onSyncNow: () -> Unit = {},
    onClearSessionHistory: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
    val colors = OneUiTheme.colors
    var showClearConfirmDialog by remember { mutableStateOf(false) }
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

        // 2. Thẻ HƯỚNG DẪN KÍCH HOẠT SENSOR BIOACTIVE
        BioActiveSetupGuideCard()

        // 3. Thẻ 1: CẤU HÌNH ĐỒNG BỘ WEARABLE DATA LAYER API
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OneUiPillButton(
                    text = "QUẢN LÝ KẾT NỐI",
                    onClick = onOpenBluetoothConfig,
                    isPrimary = true,
                    modifier = Modifier.weight(1f)
                )
                OneUiPillButton(
                    text = "ĐỒNG BỘ NGAY",
                    onClick = onSyncNow,
                    isPrimary = false,
                    modifier = Modifier.weight(1f)
                )
            }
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

        // 4. Thẻ 3: QUẢN LÝ DỮ LIỆU LỊCH SỬ ĐO
        OneUiCard(
            cornerRadius = 24.dp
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
                            .background(colors.alertBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "🗑️", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Dữ liệu & Lịch sử đo",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Lưu trữ nội bộ trên máy",
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Xóa toàn bộ các phiên đo ECG đã lưu trên điện thoại khi bạn muốn làm sạch bộ nhớ hoặc bắt đầu theo dõi mới.",
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            OneUiPillButton(
                text = "XÓA TOÀN BỘ LỊCH SỬ ĐO",
                onClick = { showClearConfirmDialog = true },
                isPrimary = false
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = {
                Text(
                    text = "Xác nhận xóa lịch sử?",
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Toàn bộ dữ liệu các phiên đo ECG đã ghi nhận trên điện thoại sẽ bị xóa hoàn toàn. Hành động này không thể hoàn tác.",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearSessionHistory()
                    }
                ) {
                    Text(text = "Xóa tất cả", color = colors.alert, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(text = "Hủy", color = colors.textSecondary)
                }
            },
            containerColor = colors.cardBg
        )
    }

}

@Composable
fun BioActiveSetupGuideCard() {
    var isExpanded by remember { mutableStateOf(false) }
    val colors = OneUiTheme.colors

    OneUiCard(
        cornerRadius = 24.dp,
        onClick = { isExpanded = !isExpanded }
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
                    Text(text = "⚡", fontSize = 22.sp)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Kích hoạt cảm biến BioActive",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Hướng dẫn Developer Mode trên Galaxy Watch 7",
                        color = colors.vitalCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Text(
                text = if (isExpanded) "▲" else "▼",
                color = colors.textSecondary,
                fontSize = 12.sp
            )
        }

        if (isExpanded) {
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.cardSubtle)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuideStepItem(number = "1", title = "Mở Cài đặt trên đồng hồ", desc = "Vào Cài đặt ➔ Ứng dụng.")
                GuideStepItem(number = "2", title = "Tìm dịch vụ cảm biến", desc = "Chọn 'Samsung Health Sensor Service'.")
                GuideStepItem(number = "3", title = "Mở khóa Developer Mode", desc = "Cuộn xuống mục 'Phiên bản' (Version) và chạm liên tục 10 lần.")
                GuideStepItem(number = "4", title = "Cấp quyền cho ứng dụng", desc = "Bật Developer mode và chọn cấp quyền cho gói 'com.example.doan1'.")
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "💡 Lưu ý: Khi đo, ngồi thư giãn, đặt cổ tay lên bàn và chạm nhẹ đầu ngón tay vào phím Home (phím trên) trong 30 giây.",
                color = colors.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun GuideStepItem(number: String, title: String, desc: String) {
    val colors = OneUiTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.vitalCyan),
            contentAlignment = Alignment.Center
        ) {
            Text(text = number, color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(text = title, color = colors.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Text(text = desc, color = colors.textSecondary, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
    }
}
