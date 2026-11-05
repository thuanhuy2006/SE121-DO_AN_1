package com.example.mobile_app

import com.example.mobile_app.ui.components.EcgPulseIcon
import com.example.mobile_app.ui.components.HistoryChartIcon
import com.example.mobile_app.ui.components.SettingsGearIcon
import com.example.mobile_app.ui.theme.OneUiTheme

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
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
    val dailySummary by receiver.dailySummary.collectAsState()

    val connectionState by receiver.connectionState.collectAsState()
    val isBluetoothOn by receiver.isBluetoothOn.collectAsState()
    val discoveredDevices by receiver.discoveredDevices.collectAsState()
    val connectionLogs by receiver.connectionLogs.collectAsState()
    val modelTransferState by receiver.modelTransferState.collectAsState()

    // 3 Tab chính: 0 = Tổng hợp Báo cáo, 1 = Lịch sử & Phân tích, 2 = Cài đặt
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
            receiver.addLog("Đã được cấp quyền kết nối.")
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

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> receiver.start()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> receiver.stop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            receiver.stop()
        }
    }

    val colors = OneUiTheme.colors
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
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
                            sessionHistory = sessionHistory,
                            dailySummary = dailySummary,
                            onSyncNow = { receiver.syncPendingReportsFromDataLayer() },
                            onOpenDevicePairing = {
                                isPairingSheetOpen = true
                                checkPermissionsAndScan()
                            }
                        )
                    }

                    1 -> {
                        HistoryAnalyticsScreen(
                            sessionHistory = sessionHistory,
                            dailySummary = dailySummary,
                            onSyncNow = { receiver.syncPendingReportsFromDataLayer() },
                            onClearSessionHistory = { receiver.clearSessionHistory() }
                        )
                    }

                    2 -> {
                        // Tab 3: Cài đặt (Bao gồm mục cấu hình Wearable Data Layer & Đổi mô hình AI)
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

            // BottomSheet trung tâm quản lý & đồng bộ Wearable Data Layer với Galaxy Watch 7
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
 * Thanh điều hướng Bottom Bar chuẩn Samsung One UI:
 * Vector Icons chuyên nghiệp (thay thế emoji), bố cục Icon trên Text dưới,
 * hiệu ứng chạm phản hồi mềm mại và màu sắc thích ứng Sáng / Tối.
 */
@Composable
fun ModernBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    OneUiBottomNavBar(selectedTab = selectedTab, onTabSelected = onTabSelected)
}

@Composable
fun OneUiBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val colors = OneUiTheme.colors
    val tabLabels = listOf("Điện tâm đồ", "Lịch sử", "Cài đặt")

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .shadow(
                elevation = if (colors.isDark) 0.dp else 8.dp,
                shape = RoundedCornerShape(28.dp),
                ambientColor = Color(0x120F172A),
                spotColor = Color(0x120F172A)
            )
            .clip(RoundedCornerShape(28.dp))
            .background(colors.cardBg)
            .border(1.dp, colors.cardBorder, RoundedCornerShape(28.dp))
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabLabels.forEachIndexed { index, label ->
                val isSelected = selectedTab == index
                val itemBg = if (isSelected) colors.ecgCoralBg else Color.Transparent
                val itemColor = if (isSelected) colors.ecgCoral else colors.textMuted

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(itemBg)
                        .clickable { onTabSelected(index) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    when (index) {
                        0 -> EcgPulseIcon(color = itemColor)
                        1 -> HistoryChartIcon(color = itemColor)
                        else -> SettingsGearIcon(color = itemColor)
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = label,
                        color = itemColor,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
