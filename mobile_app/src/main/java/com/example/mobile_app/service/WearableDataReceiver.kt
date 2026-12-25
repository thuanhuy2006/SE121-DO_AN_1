package com.example.mobile_app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.example.mobile_app.data.AiDiagnosticResult
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.DiscoveredWatchDevice
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.EcgStorageManager
import com.example.mobile_app.data.LiveEcgPacket
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class WearableDataReceiver private constructor(rawContext: Context) :
    MessageClient.OnMessageReceivedListener,
    DataClient.OnDataChangedListener {

    private val context: Context = rawContext.applicationContext

    private val TAG = "WearableReceiver"

    // 1. Kênh chính: Google Play Services Wearable Data Layer API (DataClient + MessageClient + NodeClient)
    private val dataClient: DataClient = Wearable.getDataClient(context)
    private val messageClient: MessageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)
    @Volatile
    private var isWearableApiAvailable = true

    // 2. Cầu nối Data Layer dự phòng (tự động kích hoạt khi điện thoại báo lỗi 17: Wearable.API is not available)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private val SPP_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    private val bluetoothLink = LinkSlot<BluetoothSocket> { it.isConnected }
    private var bluetoothReceiveJob: Job? = null
    private val socketLock = Any()

    // 3. Cầu nối Data Layer qua Wi-Fi LAN (UDP 48951 + TCP 48952)
    private var wifiUdpListenerJob: Job? = null
    private var wifiTcpReceiveJob: Job? = null
    @Volatile
    private var wifiUdpSocket: DatagramSocket? = null
    @Volatile
    private var wifiTcpSocket: Socket? = null

    private val _livePacket = MutableStateFlow(LiveEcgPacket())
    val livePacket: StateFlow<LiveEcgPacket> = _livePacket.asStateFlow()

    private val _sessionHistory = MutableStateFlow<List<EcgSessionRecord>>(emptyList())
    val sessionHistory: StateFlow<List<EcgSessionRecord>> = _sessionHistory.asStateFlow()

    /** false khi chưa đọc xong bộ nhớ: lúc đó lịch sử rỗng không có nghĩa là chưa có phiên nào */
    private val _isHistoryLoaded = MutableStateFlow(false)
    val isHistoryLoaded: StateFlow<Boolean> = _isHistoryLoaded.asStateFlow()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _isBluetoothOn = MutableStateFlow(isBluetoothEnabled())
    val isBluetoothOn: StateFlow<Boolean> = _isBluetoothOn.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredWatchDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredWatchDevice>> = _discoveredDevices.asStateFlow()

    private val _connectionLogs = MutableStateFlow<List<String>>(emptyList())
    val connectionLogs: StateFlow<List<String>> = _connectionLogs.asStateFlow()

    private val _activeConnectedNodeId = MutableStateFlow<String?>(null)
    val activeConnectedNodeId: StateFlow<String?> = _activeConnectedNodeId.asStateFlow()

    private val _modelTransferState = MutableStateFlow<com.example.mobile_app.data.ModelTransferState>(com.example.mobile_app.data.ModelTransferState.Idle)
    val modelTransferState: StateFlow<com.example.mobile_app.data.ModelTransferState> = _modelTransferState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val storageManager = EcgStorageManager(context)
    private var nodePollingJob: Job? = null

    /** Lần cuối nhận gói trực tiếp từ đồng hồ (không tính DataItem đã lưu) */
    @Volatile
    private var lastLiveAtMs = 0L
    private var modelDeploymentJob: Job? = null

    /** Model vừa yêu cầu đồng hồ đổi sang; null khi không còn yêu cầu nào đang mở */
    @Volatile
    private var requestedModelId: String? = null
    @Volatile
    private var modelReplyStatus: String? = null

    /** Đã bấm "Ngắt": không tự kết nối lại (WatchLinkRules.mayConnect) cho tới khi bấm tìm hoặc kết nối */
    @Volatile
    private var isDisconnectedByUser = false

    private val bluetoothStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: android.content.Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        _isBluetoothOn.value = true
                        addLog("Bluetooth đã BẬT • Sẵn sàng đồng bộ Wearable Data Layer.")
                        scanDevices()
                    }
                    BluetoothAdapter.STATE_OFF -> {
                        _isBluetoothOn.value = false
                        markDisconnected("Bluetooth đang tắt • Hãy bật để đồng bộ Wearable Data Layer")
                        addLog("Bluetooth đã TẮT.")
                    }
                }
            }
        }
    }

    init {
        scope.launch(Dispatchers.IO) {
            // Trang chủ chỉ cần vài phiên mới nhất, hiện trước rồi mới đọc cả lịch sử
            _sessionHistory.value = storageManager.loadRecentSessions(RECENT_SESSIONS)
            val savedSessions = storageManager.loadSessions()
            _sessionHistory.value = savedSessions
            _isHistoryLoaded.value = true
            if (savedSessions.isNotEmpty()) {
                addLog("Đã nạp ${savedSessions.size} báo cáo phiên đo từ bộ nhớ máy.")
            }
            EcgStorageManager.sessionsChangedEvent.collect {
                val latest = storageManager.loadSessions()
                val cur = _sessionHistory.value
                if (latest.size != cur.size ||
                    latest.firstOrNull()?.id != cur.firstOrNull()?.id
                ) {
                    _sessionHistory.value = latest
                }
            }
        }

        addLog("Wearable Data Layer (DataClient + Multi-Transport Bridge) đã sẵn sàng.")
    }

    fun clearSessionHistory() {
        _sessionHistory.value = emptyList()
        scope.launch(Dispatchers.IO) {
            storageManager.clearSessions()
        }
        addLog("Đã xóa toàn bộ lịch sử báo cáo các phiên đo 30s.")
    }

    fun isBluetoothEnabled(): Boolean {
        return bluetoothAdapter?.isEnabled == true
    }

    fun refreshBluetoothStatus() {
        val enabled = isBluetoothEnabled()
        _isBluetoothOn.value = enabled
        if (!enabled) {
            addLog("Bluetooth đang tắt • Đang dùng cầu nối Wi-Fi LAN Data Layer.")
        }
    }

    @SuppressLint("MissingPermission")
    fun requestDisableBluetooth(onOpenSettings: () -> Unit) {
        try {
            @Suppress("DEPRECATION")
            val success = bluetoothAdapter?.disable() ?: false
            if (success) {
                addLog("Đang tắt Bluetooth...")
            } else {
                onOpenSettings()
            }
        } catch (e: Exception) {
            onOpenSettings()
        }
    }

    fun addLog(message: String) {
        Log.d(TAG, message)
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val time = sdf.format(Date())
        val newLog = "[$time] $message"
        val list = _connectionLogs.value.toMutableList()
        list.add(0, newLog)
        _connectionLogs.value = list.take(12)
    }

    private var isStarted = false

    fun start() {
        if (isStarted) return
        isStarted = true
        try {
            messageClient.addListener(this)
            dataClient.addListener(this)
        } catch (_: Exception) {}
        try {
            val filter = android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            context.registerReceiver(bluetoothStateReceiver, filter)
        } catch (_: Exception) {}
        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            startWifiUdpDataLayerListener()
        }
        refreshBluetoothStatus()
        scanDevices()
        syncPendingReportsFromDataLayer()
        startNodeWatcher()
    }

    fun stop() {
        isStarted = false
        try {
            messageClient.removeListener(this)
            dataClient.removeListener(this)
        } catch (_: Exception) {}
        try {
            context.unregisterReceiver(bluetoothStateReceiver)
        } catch (_: Exception) {}
        nodePollingJob?.cancel()
        modelDeploymentJob?.cancel()
        wifiUdpListenerJob?.cancel()
        try { wifiUdpSocket?.close() } catch (_: Exception) {}
        wifiUdpSocket = null
        wifiTcpReceiveJob?.cancel()
        bluetoothReceiveJob?.cancel()
        bluetoothLink.close()
        try { wifiTcpSocket?.close() } catch (_: Exception) {}
        wifiTcpSocket = null
    }

    /**
     * Đồng bộ toàn bộ báo cáo phiên đo (/ecg_session_report) từ Wearable Data Layer (DataClient + Wi-Fi LAN + Bluetooth Bridge)
     */
    fun syncPendingReportsFromDataLayer() {
        // 1. Truy vấn Google Play Services DataClient nếu khả dụng
        if (isWearableApiAvailable) {
            try {
                dataClient.dataItems.addOnSuccessListener { dataItemBuffer ->
                    try {
                        var importedCount = 0
                        for (item in dataItemBuffer) {
                            val path = item.uri.path ?: continue
                            if (path == "/ecg_session_report" || path.startsWith("/ecg_session_report/")) {
                                val dataMap = DataMapItem.fromDataItem(item).dataMap
                                val sessionJsonStr = dataMap.getString("session_json", "")
                                if (sessionJsonStr.isNotBlank()) {
                                    val added = parseCompletedSession(JSONObject(sessionJsonStr), isLive = false)
                                    if (added) importedCount++
                                }
                            } else if (path == "/watch_status") {
                                val dataMap = DataMapItem.fromDataItem(item).dataMap
                                val statusJson = dataMap.getString("status_json", "")
                                if (statusJson.isNotBlank()) {
                                    handleStoredStatus(statusJson)
                                }
                            }
                        }
                        if (importedCount > 0) {
                            addLog("Đã đồng bộ $importedCount báo cáo phiên đo mới từ Wearable DataClient!")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Lỗi đọc DataItemBuffer: ${e.message}")
                    } finally {
                        dataItemBuffer.release()
                    }
                }.addOnFailureListener { e -> noteWearableFailure(e) }
            } catch (_: Exception) {
                isWearableApiAvailable = false
            }
        }

        // 2. Yêu cầu đồng hồ đẩy các phiên còn chờ, qua mọi kênh (Message/DataItem và cầu nối Bluetooth, Wi-Fi)
        sendRemoteCommandViaDataLayer("/sync_data_layer", "SYNC")
        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            discoverAndSyncViaWifiLan()
        }
    }

    private fun startWifiUdpDataLayerListener() {
        wifiUdpListenerJob?.cancel()
        try { wifiUdpSocket?.close() } catch (_: Exception) {}
        wifiUdpListenerJob = scope.launch(Dispatchers.IO) {
            var udp: DatagramSocket? = null
            try {
                udp = DatagramSocket(48951).apply { broadcast = true }
                wifiUdpSocket = udp
                val buf = ByteArray(64000)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    udp.receive(pkt)
                    val jsonStr = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                    if (jsonStr.startsWith("{") && jsonStr.endsWith("}")) {
                        val watchIp = pkt.address.hostAddress
                        scope.launch(Dispatchers.Main) {
                            handleIncomingJson(jsonStr)
                        }
                        if (watchIp != null && (wifiTcpSocket == null || wifiTcpSocket?.isConnected != true)) {
                            connectWifiDataLayerTcp(watchIp)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (wifiUdpSocket === udp) wifiUdpSocket = null
                try { udp?.close() } catch (_: Exception) {}
            }
        }
    }

    /** Cầu nối Wi-Fi LAN không xác thực: chỉ được bật ở bản debug. */
    private fun isDebugBuild(): Boolean =
        (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun discoverAndSyncViaWifiLan() {
        if (!isDebugBuild()) return
        scope.launch(Dispatchers.IO) {
            try {
                DatagramSocket().use { udp ->
                    udp.broadcast = true
                    udp.soTimeout = 1500
                    val msg = "DISCOVER_WATCH_DATA_LAYER".toByteArray(Charsets.UTF_8)
                    val bcast = DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), 48951)
                    udp.send(bcast)

                    val buf = ByteArray(16384)
                    val reply = DatagramPacket(buf, buf.size)
                    try {
                        udp.receive(reply)
                        val jsonStr = String(reply.data, 0, reply.length, Charsets.UTF_8).trim()
                        val watchIp = reply.address.hostAddress
                        if (jsonStr.startsWith("{")) {
                            scope.launch(Dispatchers.Main) {
                                handleIncomingJson(jsonStr)
                            }
                        }
                        if (watchIp != null) {
                            connectWifiDataLayerTcp(watchIp)
                        }
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
    }

    private fun connectWifiDataLayerTcp(watchIp: String) {
        if (!isDebugBuild() || isDisconnectedByUser) return
        if (wifiTcpSocket?.isConnected == true && !wifiTcpSocket!!.isClosed) return
        scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(watchIp, 48952), 2500)
                wifiTcpSocket = sock
                _connectionState.value = ConnectionState.CONNECTED
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = true,
                    connectedDeviceName = "Galaxy Watch 7",
                    statusMessage = "Đã kết nối Data Layer (Wi-Fi LAN: $watchIp)"
                )
                addLog("Đã kết nối cầu nối Wearable Data Layer qua Wi-Fi ($watchIp)!")

                wifiTcpReceiveJob?.cancel()
                wifiTcpReceiveJob = scope.launch(Dispatchers.IO) {
                    val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
                    while (isActive && sock.isConnected && !sock.isClosed) {
                        val line = try { reader.readLine() } catch (_: Exception) { null } ?: break
                        val trimmed = line.trim()
                        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                            scope.launch(Dispatchers.Main) {
                                handleIncomingJson(trimmed)
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            for (event in dataEvents) {
                if (event.type == DataEvent.TYPE_CHANGED) {
                    val item = event.dataItem
                    val path = item.uri.path ?: continue
                    when {
                        path == "/ecg_session_report" || path.startsWith("/ecg_session_report/") -> {
                            val dataMap = DataMapItem.fromDataItem(item).dataMap
                            val sessionJsonStr = dataMap.getString("session_json", "")
                            if (sessionJsonStr.isNotBlank()) {
                                addLog("Nhận báo cáo mới từ DataClient ($path)")
                                parseCompletedSession(JSONObject(sessionJsonStr), isLive = false)
                            }
                        }
                        path == "/watch_status" -> {
                            val dataMap = DataMapItem.fromDataItem(item).dataMap
                            val statusJson = dataMap.getString("status_json", "")
                            if (statusJson.isNotBlank()) {
                                handleStoredStatus(statusJson)
                            }
                        }
                        path == "/model_transfer_status" -> {
                            val dataMap = DataMapItem.fromDataItem(item).dataMap
                            val statusJson = dataMap.getString("status_json", "")
                            if (statusJson.isNotBlank()) {
                                handleIncomingJson(statusJson)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lỗi xử lý onDataChanged: ${e.message}")
        }
    }

    /**
     * Quét tìm Galaxy Watch 7 qua Wearable NodeClient + Bluetooth Bonded + Wi-Fi LAN Data Layer Bridge
     */
    @SuppressLint("MissingPermission")
    fun scanDevices(isUserRequest: Boolean = false) {
        if (isUserRequest) isDisconnectedByUser = false
        refreshBluetoothStatus()
        _connectionState.value = ConnectionState.SCANNING
        addLog("Đang tìm Galaxy Watch 7 qua Wearable Data Layer...")

        if (isDebugBuild()) {
            discoverAndSyncViaWifiLan()
        }

        scope.launch {
            val deviceList = mutableListOf<DiscoveredWatchDevice>()

            // 1. Lấy danh sách Galaxy Watch đã ghép đôi trong hệ thống (phòng trường hợp máy Xiaomi không có plugin Wearable.API)
            try {
                val bonded = bluetoothAdapter?.bondedDevices
                if (bonded != null) {
                    for (device in bonded) {
                        val name = device.name?.takeIf { it.isNotBlank() } ?: continue
                        if (name.contains("Watch", ignoreCase = true) || name.contains("Galaxy", ignoreCase = true)) {
                            val isCurrentConnected = (_activeConnectedNodeId.value == device.address) ||
                                    (bluetoothLink.current?.isConnected == true && _livePacket.value.connectedDeviceName == name)
                            deviceList.add(
                                DiscoveredWatchDevice(
                                    id = device.address,
                                    name = name,
                                    isBonded = true,
                                    isWearOsNode = false,
                                    isConnected = isCurrentConnected
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {}

            // 2. Truy vấn Wearable NodeClient nếu khả dụng
            if (isWearableApiAvailable) {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            val watchName = node.displayName.ifEmpty { "Galaxy Watch 7" }
                            val wearDevice = DiscoveredWatchDevice(
                                id = node.id,
                                name = watchName,
                                isBonded = true,
                                isWearOsNode = true,
                                isConnected = true
                            )
                            val existingIdx = deviceList.indexOfFirst { it.name.contains("Watch", ignoreCase = true) }
                            if (existingIdx >= 0) {
                                deviceList[existingIdx] = wearDevice
                            } else {
                                deviceList.add(0, wearDevice)
                            }
                        }
                        finalizeDeviceScan(deviceList)
                    }.addOnFailureListener { e ->
                        noteWearableFailure(e)
                        if (!isWearableApiAvailable) {
                            addLog("Điện thoại chưa cài plugin Google Wear OS (Mã 17). Tự động chuyển sang Cầu nối Data Layer trực tiếp!")
                        }
                        finalizeDeviceScan(deviceList)
                    }
                } catch (_: Exception) {
                    isWearableApiAvailable = false
                    finalizeDeviceScan(deviceList)
                }
            } else {
                finalizeDeviceScan(deviceList)
            }
        }
    }

    private fun finalizeDeviceScan(deviceList: List<DiscoveredWatchDevice>) {
        if (!WatchLinkRules.mayConnect(isDisconnectedByUser, isUserRequest = false)) {
            // Vẫn liệt kê đồng hồ để người dùng bấm kết nối lại khi muốn
            _discoveredDevices.value = deviceList.map { it.copy(isConnected = false) }
            _connectionState.value = ConnectionState.DISCONNECTED
            return
        }
        _discoveredDevices.value = deviceList
        if (deviceList.isEmpty()) {
            if (wifiTcpSocket?.isConnected == true) {
                _connectionState.value = ConnectionState.CONNECTED
                return
            }
            addLog("Chưa tìm thấy Galaxy Watch 7. Hãy kiểm tra kết nối Bluetooth hoặc Wi-Fi của đồng hồ.")
            _connectionState.value = ConnectionState.DISCONNECTED
        } else {
            val connectedDevice = deviceList.firstOrNull { it.isConnected }
            if (connectedDevice != null) {
                _connectionState.value = ConnectionState.CONNECTED
                _livePacket.value = _livePacket.value.copy(isWatchConnected = true, connectedDeviceName = connectedDevice.name)
                syncPendingReportsFromDataLayer()
            } else {
                val targetWatch = deviceList.firstOrNull { it.isWearOsNode } ?: deviceList.first()
                addLog("Đang thiết lập kênh đồng bộ Data Layer tới ${targetWatch.name}...")
                connectToDevice(targetWatch)
            }
        }
    }

    /** @param isUserRequest true khi người dùng bấm "Kết nối"; false khi app tự nối */
    fun connectToDevice(device: DiscoveredWatchDevice, isUserRequest: Boolean = false) {
        if (!WatchLinkRules.mayConnect(isDisconnectedByUser, isUserRequest)) return
        isDisconnectedByUser = false
        if (device.isWearOsNode && isWearableApiAvailable) {
            connectViaWearableNode(device)
        } else {
            connectViaBluetoothDataLayerBridge(device)
        }
    }

    private fun connectViaWearableNode(device: DiscoveredWatchDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        addLog("Đang đồng bộ Wearable Data Layer với: ${device.name}...")

        syncPendingReportsFromDataLayer()

        scope.launch {
            try {
                val payload = JSONObject().apply {
                    put("command", "HANDSHAKE_REQUEST")
                    put("client", "Mobile Summary Report Dashboard")
                    put("timestamp", System.currentTimeMillis())
                }.toString().toByteArray(Charsets.UTF_8)

                messageClient.sendMessage(device.id, "/handshake_request", payload)
                    .addOnSuccessListener {
                        if (isDisconnectedByUser) return@addOnSuccessListener
                        _activeConnectedNodeId.value = device.id
                        _connectionState.value = ConnectionState.CONNECTED
                        _livePacket.value = _livePacket.value.copy(
                            isWatchConnected = true,
                            connectedDeviceName = device.name,
                            statusMessage = "Đã kết nối Wearable Data Layer với ${device.name}"
                        )
                        _discoveredDevices.value = _discoveredDevices.value.map {
                            if (it.id == device.id) it.copy(isConnected = true) else it
                        }
                        addLog("Đã kết nối thành công với ${device.name} qua Wearable Data Layer API!")
                    }
                    .addOnFailureListener { e ->
                        addLog("Gửi bắt tay thất bại: ${e.localizedMessage}")
                        _connectionState.value = ConnectionState.DISCONNECTED
                    }
            } catch (e: Exception) {
                addLog("Lỗi kết nối Data Layer: ${e.localizedMessage}")
                _connectionState.value = ConnectionState.DISCONNECTED
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectViaBluetoothDataLayerBridge(device: DiscoveredWatchDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        addLog("Đang kết nối Cầu nối Data Layer tới ${device.name} (${device.id})...")

        scope.launch(Dispatchers.IO) {
            try {
                val remoteDevice = bluetoothAdapter?.getRemoteDevice(device.id)
                if (remoteDevice == null) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                    return@launch
                }

                val isNewLink = bluetoothLink.connect(device.id) {
                    try { bluetoothAdapter?.cancelDiscovery() } catch (_: Exception) {}
                    // Chỉ dùng kết nối RFCOMM có mã hóa (thiết bị đã ghép đôi); bỏ fallback insecure/reflection
                    val opened = remoteDevice.createRfcommSocketToServiceRecord(SPP_UUID)
                    try {
                        opened.connect()
                    } catch (e: Exception) {
                        try { opened.close() } catch (_: Exception) {}
                        throw e
                    }
                    opened
                }
                if (isDisconnectedByUser) {
                    // Bấm "Ngắt" trong lúc đang nối dở
                    markDisconnected("Đã ngắt kết nối với ${device.name}.")
                    return@launch
                }
                _activeConnectedNodeId.value = device.id
                _connectionState.value = ConnectionState.CONNECTED
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = true,
                    connectedDeviceName = device.name,
                    statusMessage = "Đã kết nối Data Layer với ${device.name}"
                )
                _discoveredDevices.value = _discoveredDevices.value.map {
                    if (it.id == device.id) it.copy(isConnected = true) else it.copy(isConnected = false)
                }
                if (!isNewLink) return@launch
                addLog("Đã kết nối Cầu nối Wearable Data Layer với ${device.name}!")

                bluetoothLink.current?.let { startBluetoothBridgeStream(it, device.name) }

                val handshakeJson = JSONObject().apply {
                    put("path", "/handshake_request")
                    put("command", "HANDSHAKE_REQUEST")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                sendBridgePacket(handshakeJson)
            } catch (e: Exception) {
                if (wifiTcpSocket?.isConnected != true) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = false,
                        statusMessage = "Mở ứng dụng ECG trên đồng hồ để đồng bộ báo cáo"
                    )
                }
                addLog("Chưa kết nối được tới ${device.name}. Hãy mở ứng dụng ECG trên Galaxy Watch 7.")
            }
        }
    }

    private fun startBluetoothBridgeStream(socket: BluetoothSocket, deviceName: String) {
        bluetoothReceiveJob?.cancel()
        bluetoothReceiveJob = scope.launch(Dispatchers.IO) {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            while (isActive && socket.isConnected) {
                try {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        scope.launch(Dispatchers.Main) {
                            handleIncomingJson(trimmed)
                        }
                    }
                } catch (_: Exception) {
                    break
                }
            }
            if (isActive && bluetoothLink.closeIfCurrent(socket)) {
                if (wifiTcpSocket?.isConnected != true) {
                    markDisconnected("Đã ngắt kết nối với $deviceName")
                }
            }
        }
    }

    private fun sendBridgePacket(jsonString: String) {
        scope.launch(Dispatchers.IO) {
            val btSock = bluetoothLink.current
            if (btSock != null && btSock.isConnected) {
                try {
                    synchronized(socketLock) {
                        btSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                        btSock.outputStream.flush()
                    }
                } catch (_: Exception) {}
            }
            val tcpSock = wifiTcpSocket
            if (tcpSock != null && tcpSock.isConnected && !tcpSock.isClosed) {
                try {
                    synchronized(socketLock) {
                        tcpSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                        tcpSock.outputStream.flush()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    /** Nội dung đọc từ DataItem đã lưu: dùng để biết model đang chạy, không dùng để kết luận đồng hồ đang bật. */
    private fun handleStoredStatus(statusJson: String) {
        try {
            val json = JSONObject(statusJson)
            _livePacket.value = _livePacket.value.copy(
                activeModelId = json.optString("activeModelId", _livePacket.value.activeModelId),
                activeModelName = json.optString("activeModelName", _livePacket.value.activeModelName)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Lỗi đọc /watch_status đã lưu: ${e.message}")
        }
    }

    /** Xử lý gói vừa nhận trực tiếp từ đồng hồ (Message, Bluetooth, LAN). */
    private fun handleIncomingJson(jsonStr: String) {
        lastLiveAtMs = System.currentTimeMillis()
        try {
            val json = JSONObject(jsonStr)
            val path = json.optString("path", "")
            when {
                path == "/ecg_session_completed" || json.has("diagnosisLabel") -> {
                    parseCompletedSession(json, isLive = true)
                }
                path == "/model_transfer_status" -> {
                    val status = json.optString("status", "")
                    val progress = json.optInt("progress", 0)
                    val modelId = json.optString("modelId", "")
                    val modelName = json.optString("modelName", "")
                    val msg = json.optString("message", "")

                    // Model đang chạy luôn đúng theo đồng hồ, kể cả khi thông báo đã đóng
                    if (status == "SUCCESS") {
                        _livePacket.value = _livePacket.value.copy(
                            activeModelId = modelId.ifEmpty { _livePacket.value.activeModelId },
                            activeModelName = modelName.ifEmpty { _livePacket.value.activeModelName }
                        )
                    }
                    if (!ModelSwitchRules.isReplyFor(requestedModelId, modelId)) return
                    modelReplyStatus = status
                    when (status) {
                        "DOWNLOADING" -> {
                            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Transferring(
                                modelName = modelName,
                                progressPercent = progress,
                                currentChunk = (progress * 10) / 100,
                                totalChunks = 10,
                                bytesSent = 0L,
                                totalBytes = 0L
                            )
                        }
                        "SUCCESS" -> {
                            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Success(
                                modelName = modelName,
                                message = msg.ifEmpty { "Đã cài đặt thành công mô hình $modelName vào Galaxy Watch 7!" }
                            )
                            addLog("Galaxy Watch 7 đã kích hoạt thành công: $modelName")
                        }
                        "ERROR" -> {
                            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(
                                modelName = modelName,
                                error = msg.ifEmpty { "Lỗi cài đặt mô hình trên Galaxy Watch" }
                            )
                            addLog("Lỗi nạp mô hình: $msg")
                        }
                    }
                }
                // Đồng hồ vẫn gửi trạng thái đều đặn; đã bấm "Ngắt" thì không vì thế mà hiện lại "Đã kết nối"
                isDisconnectedByUser -> {}
                path == "/handshake_ack" || path == "/watch_status" || path == "/measurement_state" || json.has("watchName") -> {
                    val watchName = json.optString("watchName", _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7")
                    val isMeasuring = json.optBoolean("isMeasuring", false)
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val isEcgLeadContact = json.optBoolean("isEcgLeadContact", false)
                    val isBioActive = json.optBoolean("isBioActive", false)
                    val bpm = json.optInt("bpm", _livePacket.value.bpm)
                    val status = json.optString("status", "Đã kết nối Wearable Data Layer với $watchName")
                    val sessionElapsed = json.optInt("sessionElapsedSeconds", 0)
                    val sessionTarget = json.optInt("sessionTargetSeconds", 30)
                    val isSessionActive = json.optBoolean("isSessionActive", false)
                    val isSessionCompleted = json.optBoolean("isSessionCompleted", false)
                    val activeModelId = json.optString("activeModelId", _livePacket.value.activeModelId)
                    val activeModelName = json.optString("activeModelName", _livePacket.value.activeModelName)

                    _connectionState.value = ConnectionState.CONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = watchName,
                        isMeasuring = isMeasuring,
                        isOffBody = isOffBody,
                        isEcgLeadContact = isEcgLeadContact,
                        isBioActive = isBioActive,
                        bpm = if (isMeasuring && bpm > 0) bpm else _livePacket.value.bpm,
                        statusMessage = status,
                        sessionElapsedSeconds = sessionElapsed,
                        sessionTargetSeconds = sessionTarget,
                        isSessionActive = isSessionActive,
                        isSessionCompleted = isSessionCompleted,
                        activeModelId = activeModelId,
                        activeModelName = activeModelName
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lỗi phân tích cú pháp JSON từ Watch: ${e.message}")
        }
    }

    /**
     * Phân tích và lưu báo cáo phiên đo hoàn chỉnh nhận từ Galaxy Watch
     */
    private fun parseCompletedSession(json: JSONObject, isLive: Boolean): Boolean {
        val classId = json.optInt("classId", 0)
        val latencyMs = json.optLong("latencyMs", 0L)
        val activeModelName = json.optString("activeModelName", _livePacket.value.activeModelName)

        val rawRecord = EcgStorageManager.parseWatchSessionPacket(
            json = json,
            fallbackModelId = _livePacket.value.activeModelId
        )
        if (EcgStorageManager.isLegacySimulatedSession(json)) {
            // Vẫn ACK để Watch xóa phiên mô phỏng cũ khỏi hàng đợi offline
            sendSessionAck(rawRecord.id, "IGNORED_SIMULATED")
            addLog("Bỏ qua phiên mô phỏng cũ ${rawRecord.id} từ Watch.")
            return false
        }
        // Kiểm tra trùng trong bộ nhớ TRƯỚC khi coroutine lưu cập nhật _sessionHistory (chỉ dùng cho UI)
        val isDuplicate = _sessionHistory.value.any {
            it.id == rawRecord.id || kotlin.math.abs(it.timestamp - rawRecord.timestamp) < 2000L
        }

        // Lưu theo kiểu đọc-sửa-ghi nguyên tử (dùng chung khóa với EcgWearableListenerService).
        // Chỉ gửi ACK khi phiên đã nằm an toàn trên đĩa (INSERTED hoặc DUPLICATE).
        scope.launch(Dispatchers.IO) {
            val result = storageManager.upsertSession(rawRecord)
            if (result.status == EcgStorageManager.UpsertStatus.FAILED) {
                addLog("Lưu phiên ${rawRecord.id} thất bại • Chưa gửi ACK, Watch sẽ gửi lại.")
                return@launch
            }
            _sessionHistory.value = result.sessions

            // Gửi Two-way Handshake ACK về Watch để đồng hồ xóa khỏi offline queue
            sendSessionAck(rawRecord.id, "STORED_OK")
            if (result.status == EcgStorageManager.UpsertStatus.INSERTED) {
                addLog("Đã gửi ACK xác nhận lưu phiên ${rawRecord.id} về Galaxy Watch 7.")
            }
        }

        if (isDuplicate) {
            return false
        }

        val provesConnection = isLive && !isDisconnectedByUser
        if (provesConnection) _connectionState.value = ConnectionState.CONNECTED
        _livePacket.value = _livePacket.value.copy(
            timestamp = rawRecord.timestamp,
            bpm = rawRecord.avgBpm,
            isWatchConnected = provesConnection || _livePacket.value.isWatchConnected,
            isMeasuring = false,
            isSessionCompleted = true,
            isSessionActive = false,
            sessionElapsedSeconds = rawRecord.durationSeconds,
            sessionTargetSeconds = rawRecord.durationSeconds,
            statusMessage = "Đã đồng bộ báo cáo ${rawRecord.durationSeconds}s từ Watch: [${rawRecord.aamiClass}] ${rawRecord.diagnosisLabel}",
            waveform = if (rawRecord.fullWaveform.isNotEmpty()) rawRecord.fullWaveform else rawRecord.sampleWaveformSnippet,
            aiResult = AiDiagnosticResult(
                classId = classId,
                aamiCategory = rawRecord.aamiClass,
                label = rawRecord.diagnosisLabel,
                confidence = rawRecord.confidence,
                latencyMs = latencyMs,
                isNormal = rawRecord.isNormal,
                probabilities = rawRecord.probabilities,
                totalBeatsAnalyzed = rawRecord.totalBeats
            ),
            rmssdMs = rawRecord.rmssdMs,
            sdnnMs = rawRecord.sdnnMs,
            stressLevel = rawRecord.stressLevel,
            stressScore = rawRecord.stressScore,
            sqiScore = rawRecord.sqiScore,
            activeModelId = rawRecord.activeModelId,
            activeModelName = activeModelName
        )

        addLog("Đã nhận báo cáo phiên đo từ Watch: [${rawRecord.aamiClass}] ${rawRecord.diagnosisLabel} (${rawRecord.confidence}%)")

        return true
    }

    private fun sendSessionAck(sessionId: String, status: String) {
        val ackObj = JSONObject().apply {
            put("path", "/session_ack")
            put("sessionId", sessionId)
            put("status", status)
            put("timestamp", System.currentTimeMillis())
        }
        sendRemoteCommandViaDataLayer("/session_ack", ackObj.toString())
    }

    private fun resolveWearOsNodeId(): String? {
        return _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
            ?: _activeConnectedNodeId.value?.takeIf { !it.contains(":") }
    }

    private fun sendWearableMessageInternal(path: String, payloadBytes: ByteArray) {
        if (!isWearableApiAvailable) return
        try {
            val targetId = resolveWearOsNodeId()
            if (targetId != null) {
                messageClient.sendMessage(targetId, path, payloadBytes)
            } else {
                nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, path, payloadBytes)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun sendRemoteCommandViaDataLayer(commandPath: String, payloadStr: String = "") {
        scope.launch(Dispatchers.IO) {
            val cmdJson = JSONObject().apply {
                put("path", commandPath)
                put("payload", payloadStr)
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBridgePacket(cmdJson)

            if (isWearableApiAvailable) {
                sendWearableMessageInternal(commandPath, payloadStr.toByteArray(Charsets.UTF_8))
                try {
                    val putReq = PutDataMapRequest.create("/mobile_command").apply {
                        dataMap.putString("command", commandPath)
                        dataMap.putString("payload", payloadStr)
                        dataMap.putLong("timestamp", System.currentTimeMillis())
                    }.asPutDataRequest().setUrgent()
                    dataClient.putDataItem(putReq)
                } catch (_: Exception) {}
            }
        }
    }

    fun disconnectDevice() {
        isDisconnectedByUser = true
        val currentId = _activeConnectedNodeId.value
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"

        bluetoothReceiveJob?.cancel()
        wifiTcpReceiveJob?.cancel()

        if (currentId != null && isWearableApiAvailable) {
            try {
                messageClient.sendMessage(currentId, "/disconnect", "DISCONNECT".toByteArray(Charsets.UTF_8))
            } catch (_: Exception) {}
        }

        markDisconnected("Đã ngắt kết nối với $currentName.")
        addLog("Đã ngắt kết nối với $currentName.")
    }

    fun sendPingTest() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        addLog("Đang gửi Ping kiểm tra kết nối Data Layer tới $currentName...")
        syncPendingReportsFromDataLayer()
        sendRemoteCommandViaDataLayer("/ping_test", "PING_TEST")
    }

    fun deployModelToWatch(modelItem: com.example.mobile_app.data.AiModelItem) {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        if (_connectionState.value != ConnectionState.CONNECTED) {
            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(
                modelItem.name,
                "Chưa kết nối với đồng hồ. Mở app Điện tâm đồ trên đồng hồ rồi thử lại."
            )
            return
        }

        addLog("Đang kích hoạt mô hình: ${modelItem.name} trên $currentName...")
        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Installing(modelItem.name)

        modelDeploymentJob?.cancel()
        modelReplyStatus = null
        requestedModelId = modelItem.id
        modelDeploymentJob = scope.launch(Dispatchers.IO) {
            try {
                // Model có sẵn trong đồng hồ nên thường chỉ cần lệnh đổi, không phải gửi file
                val switchJson = JSONObject().apply {
                    put("path", "/model_switch")
                    put("modelId", modelItem.id)
                    put("modelName", modelItem.name)
                    put("fileName", modelItem.fileName)
                    put("timestamp", System.currentTimeMillis())
                }.toString()

                sendDirectOrWearableMessage("/model_switch", switchJson)

                val sentAtMs = System.currentTimeMillis()
                while (true) {
                    val step = ModelSwitchRules.nextStep(
                        replyStatus = modelReplyStatus,
                        hasModelFile = modelItem.fileName.isNotBlank(),
                        waitedMs = System.currentTimeMillis() - sentAtMs
                    )
                    when (step) {
                        ModelSwitchStep.WAIT -> delay(100)
                        ModelSwitchStep.FINISHED -> return@launch
                        ModelSwitchStep.SEND_FILE -> {
                            addLog("Đồng hồ chưa có ${modelItem.name}, bắt đầu gửi file...")
                            performOtaFileTransfer(modelItem)
                            return@launch
                        }
                        ModelSwitchStep.NO_REPLY -> {
                            addLog("Đồng hồ không trả lời lệnh đổi sang ${modelItem.name}.")
                            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(
                                modelItem.name,
                                "Đồng hồ chưa trả lời. Mở app Điện tâm đồ trên đồng hồ rồi thử lại."
                            )
                            return@launch
                        }
                    }
                }
            } catch (e: Exception) {
                val err = "Lỗi nạp mô hình: ${e.localizedMessage ?: e.message}"
                Log.e(TAG, err, e)
                addLog(err)
                _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(modelItem.name, err)
            }
        }
    }

    private suspend fun performOtaFileTransfer(modelItem: com.example.mobile_app.data.AiModelItem) {
        val assetPath = "models/${modelItem.fileName}"
        val modelBytes = try {
            context.assets.open(assetPath).use { it.readBytes() }
        } catch (_: Exception) {
            try {
                context.assets.open(modelItem.fileName).use { it.readBytes() }
            } catch (e2: Exception) {
                throw IllegalStateException("Không tìm thấy file mô hình $assetPath trong assets điện thoại")
            }
        }

        if (modelBytes.isEmpty()) {
            throw IllegalStateException("File mô hình rỗng!")
        }

        addLog("Đã đọc ${modelItem.fileName} (${modelBytes.size / 1024} KB). Đang truyền qua Wearable Data Layer...")

        val chunkSize = 32768
        val totalBytes = modelBytes.size.toLong()
        val totalChunks = ((modelBytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
        val sha256Hex = java.security.MessageDigest.getInstance("SHA-256")
            .digest(modelBytes)
            .joinToString("") { "%02x".format(it) }

        val startJson = JSONObject().apply {
            put("path", "/model_transfer_start")
            put("action", "START")
            put("modelId", modelItem.id)
            put("modelName", modelItem.name)
            put("fileName", modelItem.fileName)
            put("totalBytes", totalBytes)
            put("totalChunks", totalChunks)
            put("sha256", sha256Hex)
            put("timestamp", System.currentTimeMillis())
        }.toString()

        sendDirectOrWearableMessage("/model_transfer_start", startJson)
        delay(120)

        for (chunkIndex in 0 until totalChunks) {
            val fromIdx = chunkIndex * chunkSize
            val toIdx = kotlin.math.min(fromIdx + chunkSize, modelBytes.size)
            val chunkData = modelBytes.copyOfRange(fromIdx, toIdx)
            val base64Str = android.util.Base64.encodeToString(chunkData, android.util.Base64.NO_WRAP)

            val chunkJson = JSONObject().apply {
                put("path", "/model_transfer_chunk")
                put("modelId", modelItem.id)
                put("chunkIndex", chunkIndex)
                put("totalChunks", totalChunks)
                put("data", base64Str)
            }.toString()

            sendDirectOrWearableMessage("/model_transfer_chunk", chunkJson)

            val progress = ((chunkIndex + 1) * 100 / totalChunks).coerceIn(1, 98)
            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Transferring(
                modelName = modelItem.name,
                progressPercent = progress,
                currentChunk = chunkIndex + 1,
                totalChunks = totalChunks,
                bytesSent = toIdx.toLong(),
                totalBytes = totalBytes
            )

            delay(60)
        }

        val completeJson = JSONObject().apply {
            put("path", "/model_transfer_complete")
            put("action", "COMPLETE")
            put("modelId", modelItem.id)
            put("modelName", modelItem.name)
            put("fileName", modelItem.fileName)
            put("totalBytes", totalBytes)
            put("sha256", sha256Hex)
            put("timestamp", System.currentTimeMillis())
        }.toString()

        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Installing(modelItem.name)
        addLog("Đang kích hoạt ${modelItem.name} trên Galaxy Watch 7...")
        sendDirectOrWearableMessage("/model_transfer_complete", completeJson)

        // Timeout theo dõi hoàn tất cài đặt (tối đa 15 giây)
        val completeWaitStart = System.currentTimeMillis()
        while (System.currentTimeMillis() - completeWaitStart < 15000L) {
            if (_modelTransferState.value is com.example.mobile_app.data.ModelTransferState.Success ||
                _modelTransferState.value is com.example.mobile_app.data.ModelTransferState.Error) {
                return
            }
            delay(200)
        }

        if (_modelTransferState.value !is com.example.mobile_app.data.ModelTransferState.Success) {
            val timeoutErr = "Quá thời gian chờ Galaxy Watch xác nhận cài đặt. Vui lòng thử lại."
            addLog(timeoutErr)
            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(modelItem.name, timeoutErr)
        }
    }

    fun resetWatchToDefaultModel() {
        deployModelToWatch(com.example.mobile_app.data.DEFAULT_AI_MODELS.first())
    }

    fun clearModelTransferState() {
        modelDeploymentJob?.cancel()
        modelDeploymentJob = null
        requestedModelId = null
        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Idle
    }

    private fun sendDirectOrWearableMessage(path: String, jsonString: String) {
        sendBridgePacket(jsonString)
        sendWearableMessageInternal(path, jsonString.toByteArray(Charsets.UTF_8))
    }

    private fun startNodeWatcher() {
        nodePollingJob?.cancel()
        nodePollingJob = scope.launch {
            while (isActive) {
                try {
                    if (isDisconnectedByUser) {
                        // Người dùng đã bấm "Ngắt": để yên
                    } else if (_connectionState.value != ConnectionState.CONNECTED) {
                        if (isDebugBuild()) {
                            discoverAndSyncViaWifiLan()
                        }
                        val watchDevice = _discoveredDevices.value.firstOrNull()
                        if (watchDevice != null && _connectionState.value == ConnectionState.DISCONNECTED) {
                            connectToDevice(watchDevice)
                        } else if (_discoveredDevices.value.isEmpty()) {
                            scanDevices()
                        }
                    } else {
                        verifyStillConnected()
                    }
                } catch (_: Exception) {}
                delay(10000)
            }
        }
    }

    private fun verifyStillConnected() {
        val check = { hasReachableNode: Boolean ->
            if (_connectionState.value == ConnectionState.CONNECTED &&
                !WatchLinkRules.isConnected(lastLiveAtMs, System.currentTimeMillis(), hasReachableNode)
            ) {
                markDisconnected("Mất kết nối với đồng hồ • Kiểm tra Bluetooth và mở app ECG trên đồng hồ")
                addLog("Không còn tín hiệu từ đồng hồ, đã chuyển sang trạng thái ngắt kết nối.")
            }
        }
        if (!isWearableApiAvailable) {
            check(false)
            return
        }
        nodeClient.connectedNodes
            .addOnSuccessListener { nodes -> check(nodes.isNotEmpty()) }
            .addOnFailureListener { e ->
                noteWearableFailure(e)
                check(false)
            }
    }

    private fun markDisconnected(message: String) {
        bluetoothLink.close()
        try { wifiTcpSocket?.close() } catch (_: Exception) {}
        wifiTcpSocket = null
        _activeConnectedNodeId.value = null
        _connectionState.value = ConnectionState.DISCONNECTED
        _livePacket.value = WatchLinkRules.disconnected(_livePacket.value, message)
        _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
    }

    /** Chỉ bỏ hẳn Data Layer khi máy không có Wearable API; lỗi tạm thời thì lần sau thử lại. */
    private fun noteWearableFailure(e: Exception) {
        if ((e as? ApiException)?.statusCode == CommonStatusCodes.API_NOT_CONNECTED) {
            isWearableApiAvailable = false
        } else {
            Log.w(TAG, "Data Layer lỗi tạm thời: ${e.message}")
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        val jsonString = String(event.data, Charsets.UTF_8)
        _activeConnectedNodeId.value = event.sourceNodeId
        when (event.path) {
            "/handshake_ack",
            "/measurement_state",
            "/watch_status",
            "/ecg_session_completed",
            "/model_transfer_status" -> {
                scope.launch(Dispatchers.Default) {
                    handleIncomingJson(jsonString)
                }
            }
        }
    }

    companion object {
        /** Phiên mới nhất và các phiên trong mục "Gần đây" của trang chủ */
        const val RECENT_SESSIONS = 4

        @Volatile
        private var instance: WearableDataReceiver? = null

        fun getInstance(context: Context): WearableDataReceiver {
            return instance ?: synchronized(this) {
                instance ?: WearableDataReceiver(context.applicationContext).also { instance = it }
            }
        }
    }
}
