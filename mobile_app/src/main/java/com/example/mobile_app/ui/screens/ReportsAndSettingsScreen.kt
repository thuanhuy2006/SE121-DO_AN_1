package com.example.mobile_app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.R
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.components.AppIcon
import com.example.mobile_app.ui.components.ExpandIcon
import com.example.mobile_app.ui.components.OneUiCard
import com.example.mobile_app.ui.components.OneUiLargeHeader
import com.example.mobile_app.ui.components.OneUiPillButton
import com.example.mobile_app.ui.components.SettingRow
import com.example.mobile_app.ui.theme.OnCoral
import com.example.mobile_app.ui.theme.OneUiTheme

@Composable
fun ReportsAndSettingsScreen(
    packet: LiveEcgPacket,
    connectionState: ConnectionState,
    onOpenBluetoothConfig: () -> Unit,
    onOpenModelManagement: () -> Unit,
    onSyncNow: () -> Unit = {},
    onClearSessionHistory: () -> Unit = {},
    connectionLogs: List<String> = emptyList(),
    onSendPingTest: () -> Unit = {}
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
            SettingRow(
                icon = R.drawable.ic_watch,
                title = "Galaxy Watch",
                subtitle = if (isConnected) "Đã kết nối" else "Chưa kết nối",
                subtitleColor = if (isConnected) colors.success else colors.textSecondary
            )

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

        // 3. Hướng dẫn bật cảm biến, mặc định thu gọn
        BioActiveSetupGuideCard()

        // 4. Xóa lịch sử (hỏi lại trước khi xóa)
        OneUiCard(
            cornerRadius = 24.dp,
            onClick = { showClearConfirmDialog = true }
        ) {
            SettingRow(icon = R.drawable.ic_delete, title = "Xóa lịch sử đo", iconColor = colors.alert, iconBackground = colors.alertBg)
        }

        // 5. Những mục hiếm khi cần, mặc định thu gọn
        AdvancedCard(
            isConnected = isConnected,
            activeModelName = packet.activeModelName,
            connectionLogs = connectionLogs,
            onOpenModelManagement = onOpenModelManagement,
            onSendPingTest = onSendPingTest
        )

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
internal fun AdvancedCard(
    isConnected: Boolean,
    activeModelName: String,
    connectionLogs: List<String>,
    onOpenModelManagement: () -> Unit,
    onSendPingTest: () -> Unit,
    startsExpanded: Boolean = false
) {
    var isExpanded by remember { mutableStateOf(startsExpanded) }
    var showsLogs by remember { mutableStateOf(false) }
    val colors = OneUiTheme.colors

    OneUiCard(cornerRadius = 24.dp) {
        SettingRow(
            icon = R.drawable.ic_tune,
            title = "Nâng cao",
            modifier = Modifier.clickable { isExpanded = !isExpanded },
            trailing = { ExpandIcon(isExpanded) }
        )
        if (isExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            SettingRow(
                icon = R.drawable.ic_model,
                title = "Mô hình AI",
                subtitle = activeModelName,
                modifier = Modifier.clickable { onOpenModelManagement() }.padding(vertical = 8.dp),
                trailing = { AppIcon(R.drawable.ic_chevron_right, colors.textMuted, size = 18.dp) }
            )
            SettingRow(
                icon = R.drawable.ic_vibrate,
                title = "Rung thử đồng hồ",
                subtitle = if (isConnected) "" else "Cần kết nối đồng hồ",
                iconColor = if (isConnected) colors.textPrimary else colors.textMuted,
                modifier = Modifier.clickable(enabled = isConnected) { onSendPingTest() }.padding(vertical = 8.dp)
            )
            SettingRow(
                icon = R.drawable.ic_log,
                title = "Nhật ký kết nối",
                modifier = Modifier.clickable { showsLogs = !showsLogs }.padding(vertical = 8.dp),
                trailing = { ExpandIcon(showsLogs) }
            )
            if (showsLogs) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.cardSubtle)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    connectionLogs.take(10).ifEmpty { listOf("Chưa có nhật ký") }.forEach { log ->
                        Text(text = log, fontSize = 11.sp, color = colors.textSecondary, lineHeight = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BioActiveSetupGuideCard() {
    var isExpanded by remember { mutableStateOf(false) }
    val colors = OneUiTheme.colors

    OneUiCard(
        cornerRadius = 24.dp,
        onClick = { isExpanded = !isExpanded }
    ) {
        SettingRow(
            icon = R.drawable.ic_pulse,
            title = "Bật cảm biến ECG",
            subtitle = "Chỉ cần làm một lần trên đồng hồ",
            trailing = { ExpandIcon(isExpanded) }
        )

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
                .background(colors.ecgCoral),
            contentAlignment = Alignment.Center
        ) {
            Text(text = number, color = OnCoral, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = text, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
