package com.example.mobile_app.ui.screens

import androidx.compose.foundation.background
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
            title = "Cài đặt"
        )

        // 2. Kết nối đồng hồ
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
                            text = "Galaxy Watch",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (isConnected) {
                                "Đã kết nối"
                            } else {
                                "Chưa kết nối"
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

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OneUiPillButton(
                    text = if (isConnected) "Quản lý" else "Kết nối",
                    onClick = onOpenBluetoothConfig,
                    isPrimary = true,
                    modifier = Modifier.weight(1f)
                )
                OneUiPillButton(
                    text = "Đồng bộ",
                    onClick = onSyncNow,
                    isPrimary = false,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Mô hình AI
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
                            text = "Mô hình AI",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = packet.activeModelName,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Text(text = "›", color = colors.textMuted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 4. Xóa lịch sử (hỏi lại trước khi xóa)
        OneUiCard(
            cornerRadius = 24.dp,
            onClick = { showClearConfirmDialog = true }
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
                            text = "Xóa lịch sử đo",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 5. Hướng dẫn bật cảm biến, mặc định thu gọn
        BioActiveSetupGuideCard()

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = {
                Text(
                    text = "Xóa toàn bộ lịch sử đo?",
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Mọi phiên đo trên điện thoại sẽ bị xóa và không khôi phục được.",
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
                        text = "Bật cảm biến ECG",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Chỉ cần làm một lần trên đồng hồ",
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
                GuideStepItem(number = "1", text = "Mở Cài đặt ➔ Ứng dụng")
                GuideStepItem(number = "2", text = "Chọn Samsung Health Sensor Service")
                GuideStepItem(number = "3", text = "Chạm 10 lần vào Phiên bản")
                GuideStepItem(number = "4", text = "Bật Developer Mode")
            }
        }
    }
}

@Composable
private fun GuideStepItem(number: String, text: String) {
    val colors = OneUiTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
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
        Text(text = text, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
