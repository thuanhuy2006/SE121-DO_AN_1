package com.example.mobile_app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.screens.BeatInspectorScreen
import com.example.mobile_app.ui.screens.DevicePairingSheet
import com.example.mobile_app.ui.screens.HistoryAnalyticsScreen
import com.example.mobile_app.ui.screens.LiveMonitorScreen
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.DoAn1Theme
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DoAn1Theme {
                MainAppContainer()
            }
        }
    }
}

@Composable
fun MainAppContainer() {
    val context = LocalContext.current
    val receiver = remember { WearableDataReceiver(context) }

    val livePacket by receiver.livePacket.collectAsState()
    val arrhythmiaEvents by receiver.arrhythmiaEvents.collectAsState()
    val sessionHistory by receiver.sessionHistory.collectAsState()
    val dailySummary by receiver.dailySummary.collectAsState()

    val connectionState by receiver.connectionState.collectAsState()
    val isBluetoothOn by receiver.isBluetoothOn.collectAsState()
    val discoveredDevices by receiver.discoveredDevices.collectAsState()
    val connectionLogs by receiver.connectionLogs.collectAsState()

    // 2 Tab chính: 0 = Đo trực tiếp, 1 = Lịch sử & Phân tích
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedEventForInspection by remember { mutableStateOf<ArrhythmiaEvent?>(null) }
    var isSimulating by remember { mutableStateOf(false) }
    var isPairingSheetOpen by remember { mutableStateOf(false) }

    // Launcher mở hộp thoại hệ thống yêu cầu bật Bluetooth
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        receiver.refreshBluetoothStatus()
        receiver.scanDevices()
    }

    // Launcher mở trang Cài đặt Bluetooth để tắt Bluetooth trên Android 13+
    val bluetoothSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        receiver.refreshBluetoothStatus()
    }

    // Launcher xin quyền Bluetooth trên Android 12+ (API 31+)
    val requestPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            receiver.addLog("Đã được cấp quyền Bluetooth.")
            if (!receiver.isBluetoothEnabled()) {
                val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                enableBluetoothLauncher.launch(enableBtIntent)
            } else {
                receiver.refreshBluetoothStatus()
                receiver.scanDevices()
            }
        } else {
            receiver.addLog("Chưa được cấp quyền Bluetooth. Vui lòng cấp quyền trong Cài đặt.")
        }
    }

    fun handleToggleBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val connectGranted = context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val scanGranted = context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            if (!connectGranted || !scanGranted) {
                requestPermissionsLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.BLUETOOTH_CONNECT,
                        android.Manifest.permission.BLUETOOTH_SCAN
                    )
                )
                return
            }
        }

        if (!receiver.isBluetoothEnabled()) {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableBtIntent)
        } else {
            receiver.requestDisableBluetooth {
                val settingsIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                bluetoothSettingsLauncher.launch(settingsIntent)
            }
        }
    }

    DisposableEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val connectGranted = context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val scanGranted = context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            if (!connectGranted || !scanGranted) {
                requestPermissionsLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.BLUETOOTH_CONNECT,
                        android.Manifest.permission.BLUETOOTH_SCAN
                    )
                )
            }
        }
        receiver.start()
        onDispose {
            receiver.stop()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MedicalWhiteBg,
        bottomBar = {
            // Thanh điều hướng hiện đại rút gọn chỉ còn 2 Tab: Đo trực tiếp & Lịch sử
            ModernBottomNavBar(
                selectedTab = selectedTab,
                onTabSelected = { tabIndex ->
                    selectedTab = tabIndex
                    if (tabIndex == 0) {
                        selectedEventForInspection = null
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> {
                    LiveMonitorScreen(
                        packet = livePacket,
                        isSimulating = isSimulating,
                        onToggleSimulation = { enable ->
                            isSimulating = enable
                            receiver.toggleSimulation(enable)
                        },
                        onToggleMeasurement = { shouldMeasure ->
                            if (shouldMeasure) {
                                receiver.startMeasurement()
                            } else {
                                receiver.stopMeasurement()
                            }
                        },
                        onOpenDevicePairing = {
                            isPairingSheetOpen = true
                            receiver.refreshBluetoothStatus()
                            receiver.scanDevices()
                        },
                        onRestartSession = {
                            receiver.restartSession()
                        }
                    )
                }

                1 -> {
                    // Nếu đang chọn soi chi tiết 1 sự kiện sóng -> hiển thị BeatInspectorScreen
                    val currentEvent = selectedEventForInspection
                    if (currentEvent != null) {
                        BeatInspectorScreen(
                            event = currentEvent,
                            onBack = {
                                selectedEventForInspection = null
                            }
                        )
                    } else {
                        HistoryAnalyticsScreen(
                            summary = dailySummary,
                            events = arrhythmiaEvents,
                            sessionHistory = sessionHistory,
                            onClearSessionHistory = { receiver.clearSessionHistory() },
                            onClearArrhythmiaEvents = { receiver.clearArrhythmiaEvents() },
                            onSelectEvent = { event ->
                                selectedEventForInspection = event
                            }
                        )
                    }
                }
            }

            // BottomSheet trung tâm quản lý & ghép nối thiết bị Galaxy Watch 7
            DevicePairingSheet(
                isOpen = isPairingSheetOpen,
                onDismiss = { isPairingSheetOpen = false },
                isBluetoothOn = isBluetoothOn,
                connectionState = connectionState,
                discoveredDevices = discoveredDevices,
                connectionLogs = connectionLogs,
                onToggleBluetooth = { handleToggleBluetooth() },
                onScanDevices = { receiver.scanDevices() },
                onConnectDevice = { device -> receiver.connectToDevice(device) },
                onDisconnectDevice = { receiver.disconnectDevice() },
                onSendPingTest = { receiver.sendPingTest() }
            )
        }
    }
}

/**
 * Thanh điều hướng Bottom Bar hiện đại, bo góc mềm mại, tông trắng chủ đạo
 * Tối ưu hóa chỉ với 2 Tab: "Đo trực tiếp" và "Lịch sử"
 */
@Composable
fun ModernBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val tabs = listOf(
        Pair("Đo trực tiếp", "❤️"),
        Pair("Lịch sử", "📊")
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp)
            .shadow(
                elevation = 12.dp,
                shape = RoundedCornerShape(26.dp),
                ambientColor = Color(0x1A0F172A),
                spotColor = Color(0x1A0F172A)
            )
            .clip(RoundedCornerShape(26.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(26.dp))
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, pair ->
                val isSelected = selectedTab == index
                val itemBg = if (isSelected) VitalCyanLight else Color.Transparent
                val itemColor = if (isSelected) VitalCyan else TextMuted

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(itemBg)
                        .clickable { onTabSelected(index) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = pair.second,
                        fontSize = 18.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = pair.first,
                        color = itemColor,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}