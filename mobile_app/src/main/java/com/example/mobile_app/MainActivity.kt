package com.example.mobile_app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.screens.DevicePairingSheet
import com.example.mobile_app.ui.screens.HistoryAnalyticsScreen
import com.example.mobile_app.ui.screens.LiveMonitorScreen
import com.example.mobile_app.ui.screens.ModelManagementSheet
import com.example.mobile_app.ui.screens.ReportsAndSettingsScreen
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.DoAn1Theme
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight
import kotlinx.coroutines.launch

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
    val sessionHistory by receiver.sessionHistory.collectAsState()

    val connectionState by receiver.connectionState.collectAsState()
    val isBluetoothOn by receiver.isBluetoothOn.collectAsState()
    val discoveredDevices by receiver.discoveredDevices.collectAsState()
    val connectionLogs by receiver.connectionLogs.collectAsState()
    val modelTransferState by receiver.modelTransferState.collectAsState()

    // 3 Tab chính: 0 = Đo trực tiếp, 1 = Lịch sử & Phân tích, 2 = Cài đặt
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
    val coroutineScope = rememberCoroutineScope()
    var isPairingSheetOpen by remember { mutableStateOf(false) }
    var isModelSheetOpen by remember { mutableStateOf(false) }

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

    fun checkPermissionsAndScan() {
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
        receiver.refreshBluetoothStatus()
        receiver.scanDevices()
    }

    LaunchedEffect(Unit) {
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
                val intent = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                bluetoothSettingsLauncher.launch(intent)
            }
        }
    }

    DisposableEffect(Unit) {
        receiver.start()
        onDispose {
            receiver.stop()
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg),
        bottomBar = {
            ModernBottomNavBar(
                selectedTab = pagerState.currentPage,
                onTabSelected = { tabIndex ->
                    coroutineScope.launch {
                        pagerState.animateScrollToPage(tabIndex)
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
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = true,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                when (page) {
                    0 -> {
                        LiveMonitorScreen(
                            packet = livePacket,
                            latestSession = sessionHistory.firstOrNull(),
                            onOpenDevicePairing = {
                                isPairingSheetOpen = true
                                checkPermissionsAndScan()
                            }
                        )
                    }

                    1 -> {
                        HistoryAnalyticsScreen(
                            sessionHistory = sessionHistory,
                            onClearSessionHistory = { receiver.clearSessionHistory() }
                        )
                    }

                    2 -> {
                        // Tab 3: Cài đặt (Bao gồm mục cấu hình kết nối Bluetooth & Đổi mô hình AI)
                        ReportsAndSettingsScreen(
                            packet = livePacket,
                            connectionState = connectionState,
                            isBluetoothOn = isBluetoothOn,
                            onOpenBluetoothConfig = {
                                isPairingSheetOpen = true
                                checkPermissionsAndScan()
                            },
                            onOpenModelManagement = {
                                isModelSheetOpen = true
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
                onScanDevices = { checkPermissionsAndScan() },
                onConnectDevice = { device -> receiver.connectToDevice(device) },
                onDisconnectDevice = { receiver.disconnectDevice() },
                onSendPingTest = { receiver.sendPingTest() }
            )

            // BottomSheet quản lý kho mô hình & chuyển đổi mô hình AI sang Galaxy Watch 7
            ModelManagementSheet(
                isOpen = isModelSheetOpen,
                onDismiss = {
                    isModelSheetOpen = false
                    receiver.clearModelTransferState()
                },
                activeModelId = livePacket.activeModelId,
                activeModelName = livePacket.activeModelName,
                transferState = modelTransferState,
                isConnected = connectionState == com.example.mobile_app.data.ConnectionState.CONNECTED,
                onDeployModel = { modelItem -> receiver.deployModelToWatch(modelItem) },
                onResetDefault = { receiver.resetWatchToDefaultModel() },
                onClearTransferState = { receiver.clearModelTransferState() }
            )
        }
    }
}

/**
 * Thanh điều hướng Bottom Bar hiện đại, bo góc mềm mại, tông trắng chủ đạo
 * Tối ưu hóa với 3 Tab: "Đo trực tiếp", "Lịch sử", "Cài đặt"
 */
@Composable
fun ModernBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val tabs = listOf(
        Pair("Đo trực tiếp", "❤️"),
        Pair("Lịch sử", "📊"),
        Pair("Cài đặt", "⚙️")
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .shadow(
                elevation = 12.dp,
                shape = RoundedCornerShape(26.dp),
                ambientColor = Color(0x1A0F172A),
                spotColor = Color(0x1A0F172A)
            )
            .clip(RoundedCornerShape(26.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(26.dp))
            .padding(vertical = 5.dp, horizontal = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        .padding(vertical = 9.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = pair.second,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = pair.first,
                        color = itemColor,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}