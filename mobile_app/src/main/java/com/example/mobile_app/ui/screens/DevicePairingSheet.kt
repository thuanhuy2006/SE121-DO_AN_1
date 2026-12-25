package com.example.mobile_app.ui.screens

import com.example.mobile_app.R
import com.example.mobile_app.ui.components.AppIcon
import com.example.mobile_app.ui.theme.OnCoral
import com.example.mobile_app.ui.theme.OneUiTheme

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.DiscoveredWatchDevice

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicePairingSheet(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    isBluetoothOn: Boolean,
    connectionState: ConnectionState,
    discoveredDevices: List<DiscoveredWatchDevice>,
    onToggleBluetooth: () -> Unit,
    onScanDevices: () -> Unit,
    onConnectDevice: (DiscoveredWatchDevice) -> Unit,
    onDisconnectDevice: () -> Unit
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
                    text = "Kết nối đồng hồ",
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
                        AppIcon(R.drawable.ic_bluetooth, colors.textPrimary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Bluetooth",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (isBluetoothOn) "Đang bật" else "Đang tắt",
                                fontSize = 12.sp,
                                color = if (isBluetoothOn) colors.success else colors.alert
                            )
                        }
                    }

                    Switch(
                        checked = isBluetoothOn,
                        onCheckedChange = { onToggleBluetooth() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.ecgCoral,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = colors.cardBorder
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Tìm đồng hồ
            Button(
                onClick = onScanDevices,
                modifier = Modifier.fillMaxWidth(),
                enabled = connectionState != ConnectionState.SCANNING && isBluetoothOn,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.ecgCoral, contentColor = OnCoral)
            ) {
                if (connectionState == ConnectionState.SCANNING) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = colors.textMuted, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Đang tìm...", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text(text = "Tìm đồng hồ", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Danh sách thiết bị tìm thấy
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
                        text = if (!isBluetoothOn) "Hãy bật Bluetooth" else "Chưa thấy đồng hồ",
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
                AppIcon(R.drawable.ic_watch, colors.textPrimary, size = 24.dp)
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
                                isCurrentConnected -> "Đã kết nối"
                                connectionState == ConnectionState.CONNECTING -> "Đang kết nối..."
                                else -> "Chưa kết nối"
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
                    colors = ButtonDefaults.buttonColors(containerColor = colors.alertBg),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.alert)
                ) {
                    Text(text = "Ngắt", color = colors.alert, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onConnect,
                    shape = RoundedCornerShape(8.dp),
                    enabled = connectionState != ConnectionState.CONNECTING,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.ecgCoral, contentColor = OnCoral)
                ) {
                    if (connectionState == ConnectionState.CONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(text = "Kết nối", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
