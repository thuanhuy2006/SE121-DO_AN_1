package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.DiscoveredWatchDevice
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.HealthyGreenLight
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.TextSecondary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicePairingSheet(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    isBluetoothOn: Boolean,
    connectionState: ConnectionState,
    discoveredDevices: List<DiscoveredWatchDevice>,
    connectionLogs: List<String>,
    onToggleBluetooth: () -> Unit,
    onScanDevices: () -> Unit,
    onConnectDevice: (DiscoveredWatchDevice) -> Unit,
    onDisconnectDevice: () -> Unit,
    onSendPingTest: () -> Unit
) {
    if (!isOpen) return

    val colors = OneUiTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.cardBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 42.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.cardBorder)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quản lý Kết nối Thiết bị",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.cardSubtle)
                        .border(1.dp, colors.cardBorder, CircleShape)
                        .clickable { onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(text = "Đóng", fontSize = 12.sp, color = colors.textSecondary, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Banner thông báo thiết bị đang kết nối
            val connectedDevice = discoveredDevices.firstOrNull { it.isConnected }
            if (connectedDevice != null && connectionState == ConnectionState.CONNECTED) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(HealthyGreenLight)
                        .border(1.dp, HealthyGreen.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = "✅", fontSize = 16.sp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Đã kết nối với ${connectedDevice.name}",
                                    color = HealthyGreen,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Kênh truyền ECG trực tiếp đang hoạt động ổn định",
                                    color = Color(0xFF065F46),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // 1. Quản lý công tắc Bluetooth
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.cardSubtle)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "📶", fontSize = 20.sp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Bluetooth trên Điện thoại",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (isBluetoothOn) "Đang hoạt động" else "Đang tắt • Cần bật để quét",
                                fontSize = 12.sp,
                                color = if (isBluetoothOn) HealthyGreen else AlertRed
                            )
                        }
                    }

                    Switch(
                        checked = isBluetoothOn,
                        onCheckedChange = { onToggleBluetooth() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.vitalCyan,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = colors.cardBorder
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Nút Quét thiết bị & Test Ping
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onScanDevices,
                    modifier = Modifier.weight(1f),
                    enabled = connectionState != ConnectionState.SCANNING && isBluetoothOn,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.vitalCyan)
                ) {
                    if (connectionState == ConnectionState.SCANNING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Đang quét...", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Text(text = "🔍 Quét thiết bị", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onSendPingTest,
                    modifier = Modifier.weight(1f),
                    enabled = connectionState == ConnectionState.CONNECTED,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.vitalCyan),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.vitalCyan)
                ) {
                    Text(text = "🔔 Rung thử Watch", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Danh sách thiết bị tìm thấy
            Text(
                text = "THIẾT BỊ TÌM THẤY (${discoveredDevices.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textMuted,
                letterSpacing = 0.8.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (discoveredDevices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.cardSubtle)
                        .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (!isBluetoothOn) "Hãy bật Bluetooth để tìm kiếm đồng hồ" else "Chưa thấy thiết bị • Bấm 'Quét thiết bị' để làm mới",
                        fontSize = 12.sp,
                        color = colors.textMuted
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    discoveredDevices.forEach { device ->
                        DeviceItemCard(
                            device = device,
                            connectionState = connectionState,
                            onConnect = { onConnectDevice(device) },
                            onDisconnect = onDisconnectDevice
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4. Mục Xem thêm (Thông tin hệ thống thiết bị & Nhật ký kết nối)
            var isMoreExpanded by remember { mutableStateOf(false) }
            var isSystemInfoExpanded by remember { mutableStateOf(false) }
            var isLogsExpanded by remember { mutableStateOf(false) }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.cardSubtle)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                    .clickable { isMoreExpanded = !isMoreExpanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "ℹ️", fontSize = 16.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Xem thêm",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                    }
                    Text(
                        text = if (isMoreExpanded) "Thu gọn ▴" else "Mở rộng ▾",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.vitalCyan
                    )
                }
            }

            AnimatedVisibility(visible = isMoreExpanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // DÒNG 1: Thông tin hệ thống (Bấm để sổ nội dung ra)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.cardBg)
                            .border(1.dp, colors.cardBorder, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { isSystemInfoExpanded = !isSystemInfoExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = "📱", fontSize = 15.sp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Thông tin hệ thống",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                }
                                Text(
                                    text = if (isSystemInfoExpanded) "Thu gọn ▴" else "Xem ▾",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.vitalCyan
                                )
                            }

                            AnimatedVisibility(visible = isSystemInfoExpanded) {
                                Column(modifier = Modifier.padding(top = 10.dp)) {
                                    val watchName = connectedDevice?.name ?: "Galaxy Watch 7"
                                    val isConnected = connectionState == ConnectionState.CONNECTED
                                    DeviceSpecRow("Thiết bị:", watchName)
                                    DeviceSpecRow("Hệ điều hành:", "Wear OS (Samsung Galaxy Watch)")
                                    DeviceSpecRow("Cảm biến:", "BioActive Sensor (ECG Lead I)")
                                    DeviceSpecRow("Developer Mode:", "Cần bật trong Health Sensor Service")
                                    DeviceSpecRow("Tần số lấy mẫu:", "360 Hz (Resampled từ 500 Hz)")
                                    DeviceSpecRow("Mô hình AI:", "1D-CNN (TensorFlow Lite)")
                                    DeviceSpecRow("Độ trễ suy luận:", "< 15 ms")
                                    DeviceSpecRow(
                                        "Trạng thái:",
                                        if (isConnected) "Đã kết nối" else "Chưa kết nối",
                                        if (isConnected) colors.success else colors.textMuted
                                    )
                                }
                            }
                        }
                    }

                    // DÒNG 2: Nhật ký kết nối (Bấm để sổ 10 dòng nhật ký ra)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.cardBg)
                            .border(1.dp, colors.cardBorder, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { isLogsExpanded = !isLogsExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = "📋", fontSize = 15.sp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Nhật ký",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "10 dòng • ",
                                        fontSize = 10.sp,
                                        color = colors.textMuted
                                    )
                                    Text(
                                        text = if (isLogsExpanded) "Thu gọn ▴" else "Xem ▾",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.vitalCyan
                                    )
                                }
                            }

                            AnimatedVisibility(visible = isLogsExpanded) {
                                val displayLogs = connectionLogs.take(10)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF0F172A))
                                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                ) {
                                    if (displayLogs.isEmpty()) {
                                        Text(
                                            text = "Chưa có sự kiện nhật ký nào.",
                                            fontSize = 11.sp,
                                            color = colors.textMuted,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            displayLogs.forEach { log ->
                                                Text(
                                                    text = log,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.5.sp,
                                                    color = when {
                                                        log.contains("thành công", ignoreCase = true) -> colors.success
                                                        log.contains("thất bại", ignoreCase = true) || log.contains("Lỗi", ignoreCase = true) -> colors.alert
                                                        log.contains("bắt tay", ignoreCase = true) || log.contains("quét", ignoreCase = true) -> colors.vitalCyan
                                                        else -> colors.textSecondary
                                                    },
                                                    lineHeight = 15.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun DeviceItemCard(
    device: DiscoveredWatchDevice,
    connectionState: ConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val colors = OneUiTheme.colors
    val isCurrentConnected = device.isConnected && connectionState == ConnectionState.CONNECTED

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.cardBg)
            .border(
                1.dp,
                if (isCurrentConnected) colors.success.copy(alpha = 0.5f) else colors.cardBorder,
                RoundedCornerShape(14.dp)
            )
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(text = "⌚", fontSize = 22.sp)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = device.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isCurrentConnected) colors.success else colors.textMuted)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = when {
                                isCurrentConnected -> "Đã kết nối • Sẵn sàng truyền ECG"
                                connectionState == ConnectionState.CONNECTING -> "Đang bắt tay kết nối..."
                                device.isWearOsNode -> "Kênh Wear OS khả dụng"
                                else -> "Đã ghép đôi Bluetooth"
                            },
                            fontSize = 11.sp,
                            color = if (isCurrentConnected) colors.success else colors.textMuted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isCurrentConnected) {
                Button(
                    onClick = onDisconnect,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRedLight),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AlertRed)
                ) {
                    Text(text = "Ngắt", color = AlertRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onConnect,
                    shape = RoundedCornerShape(8.dp),
                    enabled = connectionState != ConnectionState.CONNECTING,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.vitalCyan)
                ) {
                    if (connectionState == ConnectionState.CONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(text = "Kết nối", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceSpecRow(title: String, value: String, valueColor: Color = Color.Unspecified) {
    val colors = OneUiTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = colors.textMuted, fontSize = 11.sp)
        Text(text = value, color = if (valueColor == Color.Unspecified) colors.textPrimary else valueColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
