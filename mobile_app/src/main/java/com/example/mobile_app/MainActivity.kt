package com.example.mobile_app

import com.example.mobile_app.ui.components.AppIcon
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
import com.example.mobile_app.ui.theme.DoAn1Theme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingSessionId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingSessionId.value = intent?.getStringExtra("extra_session_id")
        enableEdgeToEdge()
        setContent {
            DoAn1Theme {
                MainAppContainer(
                    pendingSessionId = pendingSessionId.value,
                    onSessionDeepLinkConsumed = { pendingSessionId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("extra_session_id")?.let {
            pendingSessionId.value = it
        }
    }
}

@Composable
fun MainAppContainer(
    pendingSessionId: String? = null,
    onSessionDeepLinkConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val receiver = remember { WearableDataReceiver.getInstance(context) }

    val livePacket by receiver.livePacket.collectAsState()
    val sessionHistory by receiver.sessionHistory.collectAsState()
    val isHistoryLoaded by receiver.isHistoryLoaded.collectAsState()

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

    fun getMissingPermissions(): List<String> {
        val missing = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(android.Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(android.Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                missing.add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        return missing
    }

    fun checkPermissionsAndScan(isUserRequest: Boolean = false) {
        val missing = getMissingPermissions()
        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
            return
        }
        receiver.refreshBluetoothStatus()
        receiver.scanDevices(isUserRequest)
    }

    LaunchedEffect(Unit) {
        val missing = getMissingPermissions()
        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    fun handleToggleBluetooth() {
        val missing = getMissingPermissions()
        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
            return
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

    LaunchedEffect(pendingSessionId) {
        if (pendingSessionId != null) {
            pagerState.scrollToPage(1)
        }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val isRotating = (context as? android.app.Activity)?.isChangingConfigurations == true
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> receiver.start()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> if (!isRotating) receiver.stop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            val isRotating = (context as? android.app.Activity)?.isChangingConfigurations == true
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (!isRotating) {
                receiver.stop()
            }
        }
    }

    val colors = OneUiTheme.colors
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        bottomBar = {
            OneUiBottomNavBar(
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
                            sessions = sessionHistory.take(WearableDataReceiver.RECENT_SESSIONS),
                            isLoading = !isHistoryLoaded,
                            onOpenHistory = { coroutineScope.launch { pagerState.animateScrollToPage(1) } }
                        )
                    }

                    1 -> {
                        HistoryAnalyticsScreen(
                            // Lúc mới mở chỉ có vài phiên đầu: chờ đủ lịch sử để không đếm và vẽ thiếu
                            sessionHistory = if (isHistoryLoaded) sessionHistory else emptyList(),
                            isLoading = !isHistoryLoaded,
                            initialInspectSessionId = pendingSessionId,
                            onInspectConsumed = onSessionDeepLinkConsumed
                        )
                    }

                    2 -> {
                        // Tab 3: Cài đặt (Bao gồm cấu hình Data Layer, Đổi mô hình AI, Đồng bộ & Xóa lịch sử)
                        ReportsAndSettingsScreen(
                            packet = livePacket,
                            connectionState = connectionState,
                            onOpenBluetoothConfig = {
                                isPairingSheetOpen = true
                                checkPermissionsAndScan()
                            },
                            onOpenModelManagement = {
                                isModelSheetOpen = true
                            },
                            onSyncNow = {
                                receiver.syncPendingReportsFromDataLayer()
                            },
                            onClearSessionHistory = {
                                receiver.clearSessionHistory()
                            },
                            connectionLogs = connectionLogs,
                            onSendPingTest = { receiver.sendPingTest() }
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
                onToggleBluetooth = { handleToggleBluetooth() },
                onScanDevices = { checkPermissionsAndScan(isUserRequest = true) },
                onConnectDevice = { device -> receiver.connectToDevice(device, isUserRequest = true) },
                onDisconnectDevice = { receiver.disconnectDevice() }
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

@Composable
fun OneUiBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val colors = OneUiTheme.colors
    val tabLabels = listOf("Điện tâm đồ", "Lịch sử", "Cài đặt")
    val tabIcons = listOf(R.drawable.ic_pulse, R.drawable.ic_history, R.drawable.ic_settings)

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
                    AppIcon(tabIcons[index], itemColor)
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
