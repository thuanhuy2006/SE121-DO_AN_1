package com.example.mobile_app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.example.mobile_app.data.AiDiagnosticResult
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.DiscoveredWatchDevice
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.EcgStorageManager
import com.example.mobile_app.data.LiveEcgPacket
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
import kotlin.math.sin

class WearableDataReceiver(private val context: Context) :
    MessageClient.OnMessageReceivedListener,
    DataClient.OnDataChangedListener {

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
    @Volatile
    private var bluetoothSocket: BluetoothSocket? = null
    private var bluetoothReceiveJob: Job? = null
    private val socketLock = Any()

    // 3. Cầu nối Data Layer qua Wi-Fi LAN (UDP 48951 + TCP 48952)
    private var wifiUdpListenerJob: Job? = null
    private var wifiTcpReceiveJob: Job? = null
    @Volatile
    private var wifiTcpSocket: Socket? = null

    private val _livePacket = MutableStateFlow(LiveEcgPacket())
    val livePacket: StateFlow<LiveEcgPacket> = _livePacket.asStateFlow()

    private val _arrhythmiaEvents = MutableStateFlow<List<ArrhythmiaEvent>>(emptyList())
    val arrhythmiaEvents: StateFlow<List<ArrhythmiaEvent>> = _arrhythmiaEvents.asStateFlow()

    private val _sessionHistory = MutableStateFlow<List<EcgSessionRecord>>(emptyList())
    val sessionHistory: StateFlow<List<EcgSessionRecord>> = _sessionHistory.asStateFlow()

    private val _dailySummary = MutableStateFlow(DailyHeartSummary())
    val dailySummary: StateFlow<DailyHeartSummary> = _dailySummary.asStateFlow()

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
    private var simulationJob: Job? = null
    private var nodePollingJob: Job? = null
    private var modelDeploymentJob: Job? = null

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
                        _connectionState.value = ConnectionState.DISCONNECTED
                        _activeConnectedNodeId.value = null
                        _livePacket.value = _livePacket.value.copy(
                            isWatchConnected = false,
                            connectedDeviceName = null,
                            statusMessage = "Bluetooth đang tắt • Hãy bật để đồng bộ Wearable Data Layer"
                        )
                        _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
                        addLog("Bluetooth đã TẮT.")
                    }
                }
            }
        }
    }

    init {
        scope.launch(Dispatchers.IO) {
            val savedSessions = storageManager.loadSessions()
            val savedEvents = storageManager.loadArrhythmiaEvents()
            _sessionHistory.value = savedSessions
            _arrhythmiaEvents.value = savedEvents
            recomputeDailySummary(savedSessions)
            if (savedSessions.isNotEmpty() || savedEvents.isNotEmpty()) {
                addLog("Đã nạp ${savedSessions.size} báo cáo phiên đo và ${savedEvents.size} sự kiện từ bộ nhớ máy.")
            }
        }

        addLog("Wearable Data Layer (DataClient + Multi-Transport Bridge) đã sẵn sàng.")
    }

    private fun recomputeDailySummary(sessions: List<EcgSessionRecord>) {
        if (sessions.isEmpty()) {
            _dailySummary.value = DailyHeartSummary(
                avgBpm = 0,
                minBpm = 0,
                maxBpm = 0,
                restingBpm = 0,
                totalBeatsToday = 0,
                normalRatioPercent = 100f,
                pvcCount = 0,
                svebCount = 0,
                afibEpisodeCount = 0
            )
            return
        }

        val validBpms = sessions.map { it.avgBpm }.filter { it > 0 }
        val avgBpm = if (validBpms.isNotEmpty()) validBpms.average().toInt() else 0
        val minBpm = validBpms.minOrNull() ?: 0
        val maxBpm = validBpms.maxOrNull() ?: 0
        val restingBpm = if (minBpm > 0) ((minBpm + avgBpm) / 2) else 0

        val totalBeats = sessions.sumOf { it.totalBeats }
        val totalN = sessions.sumOf { it.classDistribution["N"] ?: 0 }
        val totalS = sessions.sumOf { it.classDistribution["S"] ?: 0 }
        val totalV = sessions.sumOf { it.classDistribution["V"] ?: 0 }
        val totalF = sessions.sumOf { it.classDistribution["F"] ?: 0 }

        val normalRatio = if (totalBeats > 0) {
            (totalN.toFloat() * 100f / totalBeats.toFloat()).coerceIn(0f, 100f)
        } else {
            val normalSessions = sessions.count { it.isNormal }
            (normalSessions.toFloat() * 100f / sessions.size.toFloat()).coerceIn(0f, 100f)
        }

        val hourlyTrend = sessions.take(12).reversed().map {
            it.timeFormatted.take(5) to (if (it.avgBpm > 0) it.avgBpm else 72)
        }

        _dailySummary.value = DailyHeartSummary(
            avgBpm = avgBpm,
            minBpm = minBpm,
            maxBpm = maxBpm,
            restingBpm = restingBpm,
            totalBeatsToday = totalBeats,
            normalRatioPercent = kotlin.math.round(normalRatio * 10f) / 10f,
            pvcCount = totalV,
            svebCount = totalS,
            afibEpisodeCount = sessions.count { it.isAfib },
            hourlyBpmTrend = if (hourlyTrend.size >= 2) hourlyTrend else listOf("08h" to avgBpm.coerceAtLeast(68), "12h" to maxBpm.coerceAtLeast(75))
        )
    }

    fun clearArrhythmiaEvents() {
        _arrhythmiaEvents.value = emptyList()
        scope.launch(Dispatchers.IO) {
            storageManager.clearArrhythmiaEvents()
        }
        addLog("Đã xóa toàn bộ nhật ký sự kiện bất thường.")
    }

    fun clearSessionHistory() {
        _sessionHistory.value = emptyList()
        recomputeDailySummary(emptyList())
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
        startWifiUdpDataLayerListener()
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
        simulationJob?.cancel()
        wifiUdpListenerJob?.cancel()
        wifiTcpReceiveJob?.cancel()
        bluetoothReceiveJob?.cancel()
        try { bluetoothSocket?.close() } catch (_: Exception) {}
        bluetoothSocket = null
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
                                    val added = parseCompletedSession(JSONObject(sessionJsonStr))
                                    if (added) importedCount++
                                }
                            } else if (path == "/watch_status") {
                                val dataMap = DataMapItem.fromDataItem(item).dataMap
                                val statusJson = dataMap.getString("status_json", "")
                                if (statusJson.isNotBlank()) {
                                    handleIncomingJson(statusJson)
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
                }.addOnFailureListener {
                    isWearableApiAvailable = false
                }
            } catch (_: Exception) {
                isWearableApiAvailable = false
            }
        }

        // 2. Đồng thời gửi tín hiệu đồng bộ qua cầu nối Data Layer (Wi-Fi UDP/TCP & Bluetooth RFCOMM)
        val syncCmd = JSONObject().apply {
            put("path", "/sync_data_layer")
            put("timestamp", System.currentTimeMillis())
        }.toString()
        sendBridgePacket(syncCmd)
        discoverAndSyncViaWifiLan()
    }

    private fun startWifiUdpDataLayerListener() {
        wifiUdpListenerJob?.cancel()
        wifiUdpListenerJob = scope.launch(Dispatchers.IO) {
            var udp: DatagramSocket? = null
            try {
                udp = DatagramSocket(48951).apply { broadcast = true }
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
                try { udp?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun discoverAndSyncViaWifiLan() {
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
                                parseCompletedSession(JSONObject(sessionJsonStr))
                            }
                        }
                        path == "/watch_status" -> {
                            val dataMap = DataMapItem.fromDataItem(item).dataMap
                            val statusJson = dataMap.getString("status_json", "")
                            if (statusJson.isNotBlank()) {
                                handleIncomingJson(statusJson)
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
    fun scanDevices() {
        refreshBluetoothStatus()
        _connectionState.value = ConnectionState.SCANNING
        addLog("Đang tìm Galaxy Watch 7 qua Wearable Data Layer...")

        discoverAndSyncViaWifiLan()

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
                                    (bluetoothSocket?.isConnected == true && _livePacket.value.connectedDeviceName == name)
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
                    }.addOnFailureListener {
                        isWearableApiAvailable = false
                        addLog("Điện thoại chưa cài plugin Google Wear OS (Mã 17). Tự động chuyển sang Cầu nối Data Layer trực tiếp!")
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
                syncPendingReportsFromDataLayer()
            } else {
                val targetWatch = deviceList.firstOrNull { it.isWearOsNode } ?: deviceList.first()
                addLog("Đang thiết lập kênh đồng bộ Data Layer tới ${targetWatch.name}...")
                connectToDevice(targetWatch)
            }
        }
    }

    fun connectToDevice(device: DiscoveredWatchDevice) {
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
            var socket: BluetoothSocket? = null
            try {
                try { bluetoothSocket?.close() } catch (_: Exception) {}
                bluetoothSocket = null

                val remoteDevice = bluetoothAdapter?.getRemoteDevice(device.id)
                if (remoteDevice == null) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                    return@launch
                }

                try { bluetoothAdapter?.cancelDiscovery() } catch (_: Exception) {}

                try {
                    socket = remoteDevice.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                    socket.connect()
                } catch (e1: Exception) {
                    try { socket?.close() } catch (_: Exception) {}
                    try {
                        socket = remoteDevice.createRfcommSocketToServiceRecord(SPP_UUID)
                        socket.connect()
                    } catch (e2: Exception) {
                        try { socket?.close() } catch (_: Exception) {}
                        val m = remoteDevice.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        socket = m.invoke(remoteDevice, 1) as BluetoothSocket
                        socket.connect()
                    }
                }

                bluetoothSocket = socket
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
                addLog("Đã kết nối Cầu nối Wearable Data Layer với ${device.name}!")

                startBluetoothBridgeStream(socket, device.name)

                val handshakeJson = JSONObject().apply {
                    put("path", "/handshake_request")
                    put("command", "HANDSHAKE_REQUEST")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                sendBridgePacket(handshakeJson)
            } catch (e: Exception) {
                try { socket?.close() } catch (_: Exception) {}
                bluetoothSocket = null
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
            if (isActive && bluetoothSocket == socket) {
                try { socket.close() } catch (_: Exception) {}
                bluetoothSocket = null
                if (wifiTcpSocket?.isConnected != true) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = false,
                        connectedDeviceName = null,
                        statusMessage = "Đã ngắt kết nối với $deviceName"
                    )
                    _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
                }
            }
        }
    }

    private fun sendBridgePacket(jsonString: String) {
        scope.launch(Dispatchers.IO) {
            val btSock = bluetoothSocket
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

    private fun handleIncomingJson(jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            val path = json.optString("path", "")
            when {
                path == "/update_symptoms" -> {
                    val sessionId = json.optString("sessionId", "")
                    val sympArray = json.optJSONArray("symptoms")
                    val newSymptoms = mutableListOf<String>()
                    if (sympArray != null) {
                        for (i in 0 until sympArray.length()) {
                            val s = sympArray.optString(i)
                            if (s.isNotBlank()) newSymptoms.add(s)
                        }
                    }
                    if (sessionId.isNotBlank()) {
                        val currentList = _sessionHistory.value.map { session ->
                            if (session.id == sessionId) session.copy(symptoms = newSymptoms) else session
                        }
                        _sessionHistory.value = currentList
                        scope.launch(Dispatchers.IO) {
                            storageManager.saveSessions(currentList)
                        }
                        addLog("Đã cập nhật triệu chứng cho phiên: ${newSymptoms.joinToString()}")
                    }
                }
                path == "/ecg_session_completed" || json.has("diagnosisLabel") -> {
                    parseCompletedSession(json)
                }
                path == "/model_transfer_status" -> {
                    val status = json.optString("status", "")
                    val progress = json.optInt("progress", 0)
                    val modelId = json.optString("modelId", "")
                    val modelName = json.optString("modelName", "")
                    val msg = json.optString("message", "")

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
                            _livePacket.value = _livePacket.value.copy(
                                activeModelId = modelId.ifEmpty { _livePacket.value.activeModelId },
                                activeModelName = modelName.ifEmpty { _livePacket.value.activeModelName }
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
                path == "/handshake_ack" || path == "/watch_status" || path == "/measurement_state" || json.has("watchName") -> {
                    val watchName = json.optString("watchName", _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7")
                    val isMeasuring = json.optBoolean("isMeasuring", false)
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val isEcgLeadContact = json.optBoolean("isEcgLeadContact", false)
                    val isBioActive = json.optBoolean("isBioActive", false)
                    val isSimulated = json.optBoolean("isSimulated", false)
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
                        isSimulated = isSimulated,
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
     * Phân tích và lưu báo cáo phiên đo 30s hoàn chỉnh nhận từ Galaxy Watch
     */
    private fun parseCompletedSession(json: JSONObject): Boolean {
        val timestamp = json.optLong("timestamp", System.currentTimeMillis())
        val timeFormatted = json.optString("timeFormatted", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp)))
        val dateFormatted = json.optString("dateFormatted", SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp)))
        val duration = json.optInt("durationSeconds", 30)
        val totalBeats = json.optInt("totalBeats", 0)
        val avgBpm = json.optInt("avgBpm", 0)
        val diagnosisLabel = json.optString("diagnosisLabel", "Nhịp xoang ổn định")
        val aamiClass = json.optString("aamiClass", "N")
        val classId = json.optInt("classId", 0)
        val confidence = json.optDouble("confidence", 0.0).toFloat()
        val latencyMs = json.optLong("latencyMs", 0L)
        val isNormal = json.optBoolean("isNormal", true)
        val isSimulated = json.optBoolean("isSimulated", false)
        val activeModelId = json.optString("activeModelId", _livePacket.value.activeModelId)
        val activeModelName = json.optString("activeModelName", _livePacket.value.activeModelName)

        val isDuplicate = _sessionHistory.value.any { kotlin.math.abs(it.timestamp - timestamp) < 2000L }
        if (isDuplicate) {
            return false
        }

        val probsJson = json.optJSONArray("probabilities")
        val probabilities = mutableListOf<Float>()
        if (probsJson != null && probsJson.length() >= 5) {
            for (i in 0 until probsJson.length()) {
                probabilities.add(probsJson.optDouble(i, 0.0).toFloat())
            }
        } else {
            probabilities.addAll(listOf(1.0f, 0.0f, 0.0f, 0.0f, 0.0f))
        }

        val distObj = json.optJSONObject("classDistribution")
        val distribution = mutableMapOf<String, Int>()
        if (distObj != null) {
            val keys = distObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                distribution[k] = distObj.optInt(k, 0)
            }
        }

        val snippetJson = json.optJSONArray("sampleSnippet")
        val snippet = mutableListOf<Float>()
        if (snippetJson != null) {
            for (i in 0 until snippetJson.length()) {
                snippet.add(snippetJson.optDouble(i, 0.5).toFloat())
            }
        }

        val rmssd = json.optInt("rmssdMs", 0)
        val sdnn = json.optInt("sdnnMs", 0)
        val stressLevel = json.optString("stressLevel", "Chưa đủ dữ liệu")
        val stressScore = json.optInt("stressScore", 0)
        val sqiScore = json.optInt("sqiScore", 95)
        val isAfib = json.optBoolean("isAfib", false)
        val afibProbability = json.optDouble("afibProbability", 0.0).toFloat()
        val sympJson = json.optJSONArray("symptoms")
        val symptomsList = mutableListOf<String>()
        if (sympJson != null) {
            for (i in 0 until sympJson.length()) {
                val s = sympJson.optString(i)
                if (s.isNotBlank()) symptomsList.add(s)
            }
        }
        val sessionId = json.optString("id", if (json.has("timestamp")) "session_${json.optLong("timestamp")}" else UUID.randomUUID().toString())

        val fullWaveJson = json.optJSONArray("fullWaveform")
        val fullWaveform = mutableListOf<Float>()
        if (fullWaveJson != null) {
            for (i in 0 until fullWaveJson.length()) {
                fullWaveform.add(fullWaveJson.optDouble(i, 0.5).toFloat())
            }
        }

        val abnormalArr = json.optJSONArray("abnormalBeats")
        val abnormalBeatsList = mutableListOf<com.example.mobile_app.data.AbnormalBeatMarker>()
        if (abnormalArr != null) {
            for (i in 0 until abnormalArr.length()) {
                val item = abnormalArr.getJSONObject(i)
                val snippetArr = item.optJSONArray("beatSnippet")
                val beatSnip = mutableListOf<Float>()
                if (snippetArr != null) {
                    for (j in 0 until snippetArr.length()) {
                        beatSnip.add(snippetArr.optDouble(j, 0.5).toFloat())
                    }
                }
                abnormalBeatsList.add(
                    com.example.mobile_app.data.AbnormalBeatMarker(
                        peakSampleIndex = item.optInt("peakIndex", 0),
                        timestampMs = timestamp,
                        classId = item.optInt("classId", 2),
                        aamiClass = item.optString("aamiClass", "V"),
                        confidence = item.optDouble("confidence", 0.0).toFloat(),
                        label = item.optString("label", "Gợi ý nhịp tim sớm"),
                        beatSnippet = beatSnip
                    )
                )
            }
        }

        val finalWaveformSnippet = if (snippet.isNotEmpty()) snippet else generateSampleBeat(classId)

        val sessionRecord = EcgSessionRecord(
            id = sessionId,
            timestamp = timestamp,
            timeFormatted = timeFormatted,
            dateFormatted = dateFormatted,
            durationSeconds = duration,
            totalBeats = totalBeats,
            avgBpm = avgBpm,
            diagnosisLabel = if (isSimulated) "[Mô phỏng] $diagnosisLabel" else diagnosisLabel,
            aamiClass = aamiClass,
            confidence = confidence,
            isNormal = isNormal,
            isSimulated = isSimulated,
            probabilities = probabilities,
            classDistribution = distribution,
            sampleWaveformSnippet = finalWaveformSnippet,
            fullWaveform = fullWaveform,
            abnormalBeats = abnormalBeatsList,
            rmssdMs = rmssd,
            sdnnMs = sdnn,
            stressLevel = stressLevel,
            stressScore = stressScore,
            sqiScore = sqiScore,
            isAfib = isAfib,
            afibProbability = afibProbability,
            symptoms = symptomsList,
            activeModelId = activeModelId
        )

        val currentSessions = _sessionHistory.value.toMutableList()
        currentSessions.add(0, sessionRecord)
        val updatedSessions = currentSessions.sortedByDescending { it.timestamp }.take(100)
        _sessionHistory.value = updatedSessions
        recomputeDailySummary(updatedSessions)

        scope.launch(Dispatchers.IO) {
            storageManager.saveSessions(updatedSessions)
        }

        if (!isNormal && aamiClass != "I") {
            val newEvent = ArrhythmiaEvent(
                timeFormatted = "$timeFormatted ($dateFormatted)",
                classId = classId,
                label = diagnosisLabel,
                confidence = confidence,
                bpm = avgBpm,
                waveformSnippet = finalWaveformSnippet
            )
            val updatedEvents = (listOf(newEvent) + _arrhythmiaEvents.value).take(50)
            _arrhythmiaEvents.value = updatedEvents
            scope.launch(Dispatchers.IO) {
                storageManager.saveArrhythmiaEvents(updatedEvents)
            }
        }

        _connectionState.value = ConnectionState.CONNECTED
        _livePacket.value = _livePacket.value.copy(
            timestamp = timestamp,
            bpm = avgBpm,
            isWatchConnected = true,
            isMeasuring = false,
            isSessionCompleted = true,
            isSessionActive = false,
            sessionElapsedSeconds = 30,
            statusMessage = "Đã đồng bộ báo cáo 30s từ Watch: [$aamiClass] $diagnosisLabel",
            waveform = if (fullWaveform.isNotEmpty()) fullWaveform else finalWaveformSnippet,
            aiResult = AiDiagnosticResult(
                classId = classId,
                aamiCategory = aamiClass,
                label = diagnosisLabel,
                confidence = confidence,
                latencyMs = latencyMs,
                isNormal = isNormal,
                probabilities = probabilities,
                totalBeatsAnalyzed = totalBeats
            ),
            rmssdMs = rmssd,
            sdnnMs = sdnn,
            stressLevel = stressLevel,
            stressScore = stressScore,
            sqiScore = sqiScore,
            activeModelId = activeModelId,
            activeModelName = activeModelName
        )

        addLog("Đã nhận báo cáo phiên đo từ Watch: [$aamiClass] $diagnosisLabel (${confidence}%)")

        // Gửi Two-way Handshake ACK về Watch để đồng hồ xóa khỏi offline queue
        val ackObj = JSONObject().apply {
            put("path", "/session_ack")
            put("sessionId", sessionId)
            put("status", "STORED_OK")
            put("timestamp", System.currentTimeMillis())
        }
        sendRemoteCommandViaDataLayer("/session_ack", ackObj.toString())
        addLog("Đã gửi ACK xác nhận lưu phiên $sessionId về Galaxy Watch 7.")

        return true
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
                try {
                    val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
                    val payloadBytes = payloadStr.toByteArray(Charsets.UTF_8)
                    if (targetId != null) {
                        messageClient.sendMessage(targetId, commandPath, payloadBytes)
                    } else {
                        nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                            for (node in nodes) {
                                messageClient.sendMessage(node.id, commandPath, payloadBytes)
                            }
                        }
                    }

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

    fun startMeasurement() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        addLog("Gửi yêu cầu kích hoạt đo sang $currentName qua Data Layer...")
        sendRemoteCommandViaDataLayer("/start_measurement", "START")
    }

    fun stopMeasurement() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        addLog("Gửi yêu cầu dừng đo sang $currentName qua Data Layer...")
        sendRemoteCommandViaDataLayer("/stop_measurement", "STOP")
    }

    fun restartSession() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        addLog("Gửi yêu cầu đo phiên mới (30s) sang $currentName...")
        sendRemoteCommandViaDataLayer("/restart_session", "RESTART")
    }

    fun setWatchSimulationMode(enable: Boolean) {
        val jsonStr = JSONObject().apply {
            put("path", "/set_simulation_mode")
            put("enable", enable)
        }.toString()
        sendRemoteCommandViaDataLayer("/set_simulation_mode", jsonStr)
    }

    fun disconnectDevice() {
        val currentId = _activeConnectedNodeId.value
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"

        try { bluetoothSocket?.close() } catch (_: Exception) {}
        bluetoothSocket = null
        bluetoothReceiveJob?.cancel()
        try { wifiTcpSocket?.close() } catch (_: Exception) {}
        wifiTcpSocket = null
        wifiTcpReceiveJob?.cancel()

        if (currentId != null && isWearableApiAvailable) {
            try {
                messageClient.sendMessage(currentId, "/disconnect", "DISCONNECT".toByteArray(Charsets.UTF_8))
            } catch (_: Exception) {}
        }

        _activeConnectedNodeId.value = null
        _connectionState.value = ConnectionState.DISCONNECTED
        _livePacket.value = _livePacket.value.copy(
            isWatchConnected = false,
            connectedDeviceName = null,
            statusMessage = "Đã ngắt kết nối với $currentName."
        )
        _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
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
                "Chưa kết nối với Galaxy Watch 7 qua Wearable Data Layer."
            )
            return
        }

        addLog("Đang kích hoạt mô hình: ${modelItem.name} trên $currentName...")
        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Installing(modelItem.name)

        modelDeploymentJob?.cancel()
        modelDeploymentJob = scope.launch(Dispatchers.IO) {
            try {
                // 1. Thử gửi lệnh kích hoạt nhanh /model_switch trước (nếu model đã có sẵn trong assets của Watch)
                val switchJson = JSONObject().apply {
                    put("path", "/model_switch")
                    put("modelId", modelItem.id)
                    put("modelName", modelItem.name)
                    put("fileName", modelItem.fileName)
                    put("timestamp", System.currentTimeMillis())
                }.toString()

                sendDirectOrWearableMessage("/model_switch", switchJson)

                // Chờ phản hồi nhanh từ Watch (tối đa 2 giây)
                val startTime = System.currentTimeMillis()
                while (System.currentTimeMillis() - startTime < 2000L) {
                    if (_modelTransferState.value is com.example.mobile_app.data.ModelTransferState.Success ||
                        _modelTransferState.value is com.example.mobile_app.data.ModelTransferState.Error) {
                        return@launch
                    }
                    delay(100)
                }

                // 2. Nếu sau 2s mà Watch chưa phản hồi thành công (model tùy biến chưa có trên Watch), tiến hành truyền file OTA
                if (_modelTransferState.value !is com.example.mobile_app.data.ModelTransferState.Success) {
                    addLog("Model chưa có sẵn trên Watch, bắt đầu truyền tải file qua Bluetooth OTA...")
                    performOtaFileTransfer(modelItem)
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
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        if (_connectionState.value != ConnectionState.CONNECTED) {
            _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error(
                "Mô hình mặc định",
                "Chưa kết nối với Galaxy Watch 7."
            )
            return
        }

        addLog("Gửi yêu cầu khôi phục mô hình mặc định sang $currentName...")
        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Preparing("Mô hình mặc định (ECG 1D-CNN)")

        scope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject().apply {
                    put("path", "/model_reset_default")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                sendDirectOrWearableMessage("/model_reset_default", json)
            } catch (e: Exception) {
                val err = "Lỗi khôi phục: ${e.localizedMessage}"
                addLog(err)
                _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Error("Mô hình mặc định", err)
            }
        }
    }

    fun clearModelTransferState() {
        modelDeploymentJob?.cancel()
        modelDeploymentJob = null
        _modelTransferState.value = com.example.mobile_app.data.ModelTransferState.Idle
    }

    private fun sendDirectOrWearableMessage(path: String, jsonString: String) {
        sendBridgePacket(jsonString)

        if (isWearableApiAvailable) {
            val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
            val payload = jsonString.toByteArray(Charsets.UTF_8)
            if (targetId != null) {
                try {
                    messageClient.sendMessage(targetId, path, payload)
                } catch (_: Exception) {}
            } else {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            messageClient.sendMessage(node.id, path, payload)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun startNodeWatcher() {
        nodePollingJob?.cancel()
        nodePollingJob = scope.launch {
            while (isActive) {
                try {
                    if (_connectionState.value != ConnectionState.CONNECTED) {
                        discoverAndSyncViaWifiLan()
                        val watchDevice = _discoveredDevices.value.firstOrNull()
                        if (watchDevice != null && _connectionState.value == ConnectionState.DISCONNECTED) {
                            connectToDevice(watchDevice)
                        } else if (_discoveredDevices.value.isEmpty()) {
                            scanDevices()
                        }
                    }
                } catch (_: Exception) {}
                delay(10000)
            }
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
                handleIncomingJson(jsonString)
            }
        }
    }

    fun toggleSimulation(enable: Boolean = false) {
        simulationJob?.cancel()
        simulationJob = null
    }

    companion object {
        fun generateSampleBeat(classId: Int): List<Float> {
            val list = mutableListOf<Float>()
            for (i in 0 until 200) {
                val t = i / 200.0
                var y = 0.5 + 0.04 * sin(2 * Math.PI * t)
                if (classId == 2) {
                    if (t in 0.35..0.55) {
                        y += -0.42 * sin((t - 0.35) / 0.20 * Math.PI)
                    }
                } else {
                    if (t in 0.40..0.48) {
                        y += 0.40 * sin((t - 0.40) / 0.08 * Math.PI)
                    }
                }
                list.add(y.coerceIn(0.05, 0.95).toFloat())
            }
            return list
        }
    }
}
