package com.example.mobile_app.ui.screens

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalDarkBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.WarningOrange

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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MedicalDarkBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(CardBorder)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Quản lý Kết nối Thiết bị",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Ghép nối Galaxy Watch 7 • Kênh đồng bộ ECG",
                        fontSize = 12.sp,
                        color = TextMuted
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(CardSurface)
                        .border(1.dp, CardBorder, CircleShape)
                        .clickable { onDismiss() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(text = "Đóng", fontSize = 12.sp, color = TextMuted)
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Banner thông báo thiết bị đang kết nối
            val connectedDevice = discoveredDevices.firstOrNull { it.isConnected }
            if (connectedDevice != null && connectionState == ConnectionState.CONNECTED) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HealthyGreen.copy(alpha = 0.15f))
                        .border(1.dp, HealthyGreen.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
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
                                    text = "Kênh đồng bộ ECG trực tiếp đang hoạt động",
                                    color = Color.White.copy(alpha = 0.85f),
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
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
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
                                color = Color.White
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
                            checkedThumbColor = VitalCyan,
                            checkedTrackColor = CardBorder,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = MedicalDarkBg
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
                    colors = ButtonDefaults.buttonColors(containerColor = VitalCyan)
                ) {
                    if (connectionState == ConnectionState.SCANNING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MedicalDarkBg,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Đang quét...", color = MedicalDarkBg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Text(text = "🔍 Quét thiết bị", color = MedicalDarkBg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onSendPingTest,
                    modifier = Modifier.weight(1f),
                    enabled = connectionState == ConnectionState.CONNECTED,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VitalCyan),
                    border = ButtonDefaults.outlinedButtonBorder.copy(brush = androidx.compose.ui.graphics.SolidColor(VitalCyan))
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
                color = TextMuted,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (discoveredDevices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (!isBluetoothOn) "Hãy bật Bluetooth để tìm kiếm đồng hồ" else "Chưa thấy thiết bị • Bấm 'Quét thiết bị' để làm mới",
                        fontSize = 12.sp,
                        color = TextMuted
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

            // 4. Khung Nhật ký kết nối (Connection Log)
            Text(
                text = "NHẬT KÝ ĐỒNG BỘ THỜI GIAN THỰC",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = TextMuted,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp, max = 150.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0D1117))
                    .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                LazyColumn {
                    items(connectionLogs) { log ->
                        Text(
                            text = log,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = when {
                                log.contains("thành công", ignoreCase = true) -> HealthyGreen
                                log.contains("thất bại", ignoreCase = true) || log.contains("Lỗi", ignoreCase = true) -> AlertRed
                                log.contains("bắt tay", ignoreCase = true) || log.contains("quét", ignoreCase = true) -> VitalCyan
                                else -> TextMuted
                            },
                            lineHeight = 16.sp
                        )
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
    val isCurrentConnected = device.isConnected && connectionState == ConnectionState.CONNECTED

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(
                1.dp,
                if (isCurrentConnected) HealthyGreen.copy(alpha = 0.6f) else CardBorder,
                RoundedCornerShape(12.dp)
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
                        color = Color.White
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isCurrentConnected) HealthyGreen else TextMuted)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = when {
                                isCurrentConnected -> "Đã kết nối với ${device.name} • Sẵn sàng truyền ECG"
                                connectionState == ConnectionState.CONNECTING -> "Đang bắt tay kết nối..."
                                device.isWearOsNode -> "Kênh Wear OS khả dụng"
                                else -> "Đã ghép đôi Bluetooth"
                            },
                            fontSize = 11.sp,
                            color = if (isCurrentConnected) HealthyGreen else TextMuted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isCurrentConnected) {
                Button(
                    onClick = onDisconnect,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed.copy(alpha = 0.2f)),
                    border = ButtonDefaults.outlinedButtonBorder.copy(
                        brush = androidx.compose.ui.graphics.SolidColor(AlertRed)
                    )
                ) {
                    Text(text = "Ngắt", color = AlertRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onConnect,
                    shape = RoundedCornerShape(8.dp),
                    enabled = connectionState != ConnectionState.CONNECTING,
                    colors = ButtonDefaults.buttonColors(containerColor = VitalCyan)
                ) {
                    if (connectionState == ConnectionState.CONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = MedicalDarkBg,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(text = "Kết nối", color = MedicalDarkBg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
