package com.example.mobile_app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.example.mobile_app.data.AiDiagnosticResult
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.data.DiscoveredWatchDevice
import com.example.mobile_app.data.LiveEcgPacket
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.sin

class WearableDataReceiver(private val context: Context) : MessageClient.OnMessageReceivedListener {

    private val messageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    // Bluetooth SPP Socket trực tiếp (dành cho các máy không hỗ trợ Wearable.API)
    private var bluetoothSocket: BluetoothSocket? = null
    private var bluetoothReceiveJob: Job? = null
    private var isWearableApiAvailable = true
    private val SPP_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")

    private val _livePacket = MutableStateFlow(LiveEcgPacket())
    val livePacket: StateFlow<LiveEcgPacket> = _livePacket.asStateFlow()

    private val _arrhythmiaEvents = MutableStateFlow<List<ArrhythmiaEvent>>(emptyList())
    val arrhythmiaEvents: StateFlow<List<ArrhythmiaEvent>> = _arrhythmiaEvents.asStateFlow()

    private val _dailySummary = MutableStateFlow(DailyHeartSummary())
    val dailySummary: StateFlow<DailyHeartSummary> = _dailySummary.asStateFlow()

    // Trạng thái ghép nối và quản lý thiết bị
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

    private val scope = CoroutineScope(Dispatchers.Default)
    private var simulationJob: Job? = null
    private var nodePollingJob: Job? = null

    private val bluetoothStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: android.content.Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        _isBluetoothOn.value = true
                        addLog("Bluetooth đã BẬT.")
                        scanDevices()
                    }
                    BluetoothAdapter.STATE_OFF -> {
                        _isBluetoothOn.value = false
                        _connectionState.value = ConnectionState.DISCONNECTED
                        _activeConnectedNodeId.value = null
                        _livePacket.value = _livePacket.value.copy(
                            isWatchConnected = false,
                            connectedDeviceName = null,
                            statusMessage = "Bluetooth điện thoại đang tắt • Hãy bật Bluetooth"
                        )
                        _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
                        addLog("Bluetooth đã TẮT.")
                    }
                    BluetoothAdapter.STATE_TURNING_OFF -> {
                        addLog("Bluetooth đang tắt...")
                    }
                    BluetoothAdapter.STATE_TURNING_ON -> {
                        addLog("Bluetooth đang bật...")
                    }
                }
            }
        }
    }

    init {
        // Sinh sẵn một vài sự kiện mẫu để người dùng xem trước giao diện lịch sử
        val sampleEvents = listOf(
            ArrhythmiaEvent(
                timeFormatted = "14:32:10",
                classId = 2,
                label = "Ngoại tâm thu thất (PVC)",
                confidence = 94.8f,
                bpm = 88,
                waveformSnippet = generateSampleBeat(classId = 2)
            ),
            ArrhythmiaEvent(
                timeFormatted = "11:15:04",
                classId = 1,
                label = "Ngoại tâm thu trên thất (SVEB)",
                confidence = 89.2f,
                bpm = 104,
                waveformSnippet = generateSampleBeat(classId = 1)
            ),
            ArrhythmiaEvent(
                timeFormatted = "08:45:22",
                classId = 2,
                label = "Ngoại tâm thu thất (PVC)",
                confidence = 96.1f,
                bpm = 79,
                waveformSnippet = generateSampleBeat(classId = 2)
            )
        )
        _arrhythmiaEvents.value = sampleEvents
        addLog("Hệ thống đồng bộ ECG Wearable đã sẵn sàng.")
    }

    fun isBluetoothEnabled(): Boolean {
        return bluetoothAdapter?.isEnabled == true
    }

    fun refreshBluetoothStatus() {
        val enabled = isBluetoothEnabled()
        _isBluetoothOn.value = enabled
        if (!enabled) {
            addLog("Bluetooth điện thoại đang tắt.")
            _connectionState.value = ConnectionState.DISCONNECTED
            _livePacket.value = _livePacket.value.copy(
                isWatchConnected = false,
                connectedDeviceName = null,
                statusMessage = "Bluetooth điện thoại đang tắt • Hãy bật Bluetooth"
            )
        } else {
            addLog("Bluetooth điện thoại đang bật.")
        }
    }

    /**
     * Hỗ trợ tắt Bluetooth: thử tắt trực tiếp bằng BluetoothAdapter.disable() (với SDK cũ/được phép),
     * nếu hệ điều hành chặn (Android 13+) thì kích hoạt callback onOpenSettings.
     */
    @SuppressLint("MissingPermission")
    fun requestDisableBluetooth(onOpenSettings: () -> Unit) {
        try {
            @Suppress("DEPRECATION")
            val success = bluetoothAdapter?.disable() ?: false
            if (success) {
                addLog("Đang tắt Bluetooth...")
            } else {
                addLog("Chuyển sang trang Cài đặt để tắt Bluetooth...")
                onOpenSettings()
            }
        } catch (e: Exception) {
            addLog("Hệ điều hành yêu cầu tắt Bluetooth từ Cài đặt...")
            onOpenSettings()
        }
    }

    fun addLog(message: String) {
        android.util.Log.d("WearableDataReceiver", message)
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val time = sdf.format(Date())
        val newLog = "[$time] $message"
        val list = _connectionLogs.value.toMutableList()
        list.add(0, newLog)
        _connectionLogs.value = list.take(40)
    }

    fun start() {
        messageClient.addListener(this)
        try {
            val filter = android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            context.registerReceiver(bluetoothStateReceiver, filter)
        } catch (_: Exception) {}
        refreshBluetoothStatus()
        scanDevices()
        startNodeWatcher()
    }

    fun stop() {
        messageClient.removeListener(this)
        try {
            context.unregisterReceiver(bluetoothStateReceiver)
        } catch (_: Exception) {}
        nodePollingJob?.cancel()
        simulationJob?.cancel()
    }

    /**
     * Quét các node Galaxy Watch (Wear OS) và thiết bị Bluetooth đã kết nối
     */
    @SuppressLint("MissingPermission")
    fun scanDevices() {
        refreshBluetoothStatus()
        if (!isBluetoothEnabled()) {
            addLog("Không thể quét: Hãy bật Bluetooth trước.")
            return
        }

        _connectionState.value = ConnectionState.SCANNING
        addLog("Đang quét tìm Galaxy Watch 7 và các thiết bị Bluetooth...")

        scope.launch {
            val deviceList = mutableListOf<DiscoveredWatchDevice>()

            // 1. Quét danh sách Bluetooth Bonded Devices (thiết bị đã ghép đôi của máy)
            // QUAN TRỌNG: Luôn chạy độc lập trước, không phụ thuộc vào Wearable.API
            try {
                val bonded = bluetoothAdapter?.bondedDevices
                if (bonded != null) {
                    for (device in bonded) {
                        val name = device.name?.takeIf { it.isNotBlank() } ?: "Galaxy Watch"
                        val isCurrentConnected = (_activeConnectedNodeId.value == device.address) ||
                                                 (_livePacket.value.isWatchConnected && _livePacket.value.connectedDeviceName == name)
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
            } catch (e: Exception) {
                addLog("Lỗi đọc danh sách Bluetooth Bonded: ${e.localizedMessage}")
            }

            // 2. Thử truy vấn Google Wearable API nếu khả dụng
            if (isWearableApiAvailable) {
                try {
                    nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                        for (node in nodes) {
                            val watchName = node.displayName.ifEmpty { "Galaxy Watch 7" }
                            val isCurrentConnected = _activeConnectedNodeId.value == node.id || _livePacket.value.isWatchConnected
                            if (isCurrentConnected) {
                                _activeConnectedNodeId.value = node.id
                                _livePacket.value = _livePacket.value.copy(
                                    isWatchConnected = true,
                                    connectedDeviceName = watchName,
                                    statusMessage = "Đã kết nối với $watchName"
                                )
                            }
                            // Hợp nhất vào danh sách nếu đã có thiết bị Bluetooth tương ứng
                            val existingIndex = deviceList.indexOfFirst { 
                                it.name.equals(watchName, ignoreCase = true) || it.name.contains("Watch", ignoreCase = true)
                            }
                            val wearDevice = DiscoveredWatchDevice(
                                id = node.id,
                                name = watchName,
                                isBonded = true,
                                isWearOsNode = true,
                                isConnected = isCurrentConnected
                            )
                            if (existingIndex >= 0) {
                                deviceList[existingIndex] = wearDevice
                            } else {
                                deviceList.add(0, wearDevice)
                            }
                        }
                        finalizeDeviceScan(deviceList)
                    }.addOnFailureListener { e ->
                        // Nếu Wearable.API không khả dụng trên thiết bị này
                        isWearableApiAvailable = false
                        addLog("Kênh Wear OS API không khả dụng trên máy này. Đã chuyển sang chế độ Bluetooth trực tiếp.")
                        finalizeDeviceScan(deviceList)
                    }
                } catch (e: Exception) {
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
            addLog("Chưa thấy thiết bị đã ghép đôi. Hãy vào Cài đặt Bluetooth của điện thoại để ghép đôi với Galaxy Watch 7 trước.")
            _connectionState.value = ConnectionState.DISCONNECTED
        } else {
            val connectedCount = deviceList.count { it.isConnected }
            addLog("Tìm thấy ${deviceList.size} thiết bị: ${deviceList.joinToString { it.name }}")
            if (connectedCount > 0) {
                _connectionState.value = ConnectionState.CONNECTED
            } else {
                _connectionState.value = ConnectionState.DISCONNECTED
                // Tự động kết nối tới Galaxy Watch nếu đã ghép đôi và đang ở trạng thái ngắt kết nối
                val watchDevice = deviceList.firstOrNull { 
                    it.isBonded && (it.name.contains("Watch", ignoreCase = true) || 
                                    it.name.contains("Galaxy", ignoreCase = true) || 
                                    it.name.contains("SM-", ignoreCase = true))
                }
                if (watchDevice != null && _connectionState.value == ConnectionState.DISCONNECTED) {
                    addLog("Tự động kết nối tới ${watchDevice.name} (${watchDevice.id})...")
                    connectToDevice(watchDevice)
                }
            }
        }
    }

    /**
     * Chủ động thực hiện Bắt tay (Handshake) kết nối tới thiết bị
     */
    fun connectToDevice(device: DiscoveredWatchDevice) {
        refreshBluetoothStatus()
        if (!isBluetoothEnabled()) {
            addLog("Hãy bật Bluetooth trước khi kết nối.")
            return
        }

        if (device.isWearOsNode) {
            connectViaWearableNode(device)
        } else {
            connectViaBluetoothSocket(device)
        }
    }

    private fun connectViaWearableNode(device: DiscoveredWatchDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        addLog("Đang gửi lệnh bắt tay Wear OS tới: ${device.name}...")

        scope.launch {
            try {
                val payload = JSONObject().apply {
                    put("command", "HANDSHAKE_REQUEST")
                    put("client", "Samsung Galaxy / Android Phone")
                    put("timestamp", System.currentTimeMillis())
                }.toString().toByteArray(Charsets.UTF_8)

                messageClient.sendMessage(device.id, "/handshake_request", payload)
                    .addOnSuccessListener {
                        _activeConnectedNodeId.value = device.id
                        addLog("Đã gửi gói Handshake sang ${device.name}. Chờ đồng hồ xác nhận...")
                    }
                    .addOnFailureListener { e ->
                        addLog("Gửi bắt tay thất bại: ${e.localizedMessage}")
                        _connectionState.value = ConnectionState.DISCONNECTED
                    }
            } catch (e: Exception) {
                addLog("Lỗi kết nối: ${e.localizedMessage}")
                _connectionState.value = ConnectionState.DISCONNECTED
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectViaBluetoothSocket(device: DiscoveredWatchDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        addLog("Đang kết nối Bluetooth SPP tới: ${device.name} (${device.id})...")

        scope.launch(Dispatchers.IO) {
            var socket: BluetoothSocket? = null
            try {
                try {
                    bluetoothSocket?.close()
                } catch (_: Exception) {}
                bluetoothSocket = null

                val remoteDevice = bluetoothAdapter?.getRemoteDevice(device.id)
                if (remoteDevice == null) {
                    addLog("Không tìm thấy thiết bị Bluetooth: ${device.name}")
                    _connectionState.value = ConnectionState.DISCONNECTED
                    return@launch
                }

                try {
                    bluetoothAdapter?.cancelDiscovery()
                } catch (_: Exception) {}

                // Thử tạo kết nối Bluetooth RFCOMM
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
                    statusMessage = "Đã kết nối với ${device.name} (Bluetooth SPP)"
                )
                _discoveredDevices.value = _discoveredDevices.value.map {
                    if (it.id == device.id) it.copy(isConnected = true) else it.copy(isConnected = false)
                }
                addLog("Kết nối Bluetooth thành công với ${device.name}!")

                // Lắng nghe dữ liệu ECG trả về từ socket
                startBluetoothStream(socket, device.name)

                // Gửi Handshake request
                val handshakeJson = JSONObject().apply {
                    put("path", "/handshake_request")
                    put("command", "HANDSHAKE_REQUEST")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                sendBluetoothPacket(handshakeJson)

            } catch (e: Exception) {
                try {
                    socket?.close()
                } catch (_: Exception) {}
                bluetoothSocket = null
                _activeConnectedNodeId.value = null
                _connectionState.value = ConnectionState.DISCONNECTED
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = false,
                    connectedDeviceName = null,
                    statusMessage = "Chưa thể kết nối tới ${device.name} • Đang thử lại..."
                )
                _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
                addLog("Kết nối Bluetooth với ${device.name} thất bại: ${e.localizedMessage}. Sẽ thử lại sau 3s...")
                delay(3000)
                if (isActive && isBluetoothEnabled() && _connectionState.value == ConnectionState.DISCONNECTED) {
                    scanDevices()
                }
            }
        }
    }

    private fun startBluetoothStream(socket: BluetoothSocket, deviceName: String) {
        bluetoothReceiveJob?.cancel()
        bluetoothReceiveJob = scope.launch(Dispatchers.IO) {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            while (isActive && socket.isConnected) {
                try {
                    val line = reader.readLine() ?: break
                    if (line.isNotBlank()) {
                        scope.launch(Dispatchers.Main) {
                            handleIncomingJson(line)
                        }
                    }
                } catch (_: Exception) {
                    break
                }
            }
            if (isActive) {
                try {
                    socket.close()
                } catch (_: Exception) {}
                bluetoothSocket = null
                _activeConnectedNodeId.value = null
                _connectionState.value = ConnectionState.DISCONNECTED
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = false,
                    connectedDeviceName = null,
                    statusMessage = "Mất kết nối với $deviceName • Đang tự động kết nối lại..."
                )
                _discoveredDevices.value = _discoveredDevices.value.map { it.copy(isConnected = false) }
                addLog("Mất kết nối Bluetooth với $deviceName. Sẽ thử kết nối lại sau 3s...")
                delay(3000)
                if (isActive && isBluetoothEnabled() && _connectionState.value == ConnectionState.DISCONNECTED) {
                    scanDevices()
                }
            }
        }
    }

    private fun handleIncomingJson(jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            val path = json.optString("path", "")
            if (path == "/handshake_ack" || json.has("watchName")) {
                val watchName = json.optString("watchName", "Galaxy Watch 7")
                _connectionState.value = ConnectionState.CONNECTED
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = true,
                    connectedDeviceName = watchName,
                    statusMessage = "Đã kết nối với $watchName"
                )
                addLog("Đã kết nối với $watchName (Bắt tay thành công!)")
            } else if (path == "/watch_status" || (json.has("status") && !json.has("waveform"))) {
                val status = json.optString("status", "")
                val isOffBody = json.optBoolean("isOffBody", false)
                val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
                val msg = if (status.isNotBlank()) status else if (isOffBody) "Đồng hồ đã tháo khỏi tay" else "Đồng hồ đang trên cổ tay"
                _livePacket.value = _livePacket.value.copy(
                    isWatchConnected = true,
                    connectedDeviceName = currentName,
                    statusMessage = "Đã kết nối với $currentName • $msg"
                )
                addLog("Trạng thái $currentName: $msg")
            } else if (path == "/ecg_stream" || json.has("bpm")) {
                parseIncomingPacket(jsonStr)
            }
        } catch (e: Exception) {
            parseIncomingPacket(jsonStr)
        }
    }

    private val socketLock = Any()

    private fun sendBluetoothPacket(jsonString: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val socket = bluetoothSocket
                if (socket != null && socket.isConnected) {
                    synchronized(socketLock) {
                        val bytes = (jsonString + "\n").toByteArray(Charsets.UTF_8)
                        socket.outputStream.write(bytes)
                        socket.outputStream.flush()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Chủ động ngắt kết nối
     */
    fun disconnectDevice() {
        val currentId = _activeConnectedNodeId.value
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch"

        // 1. Đóng kết nối Bluetooth socket nếu có
        try {
            bluetoothSocket?.close()
        } catch (_: Exception) {}
        bluetoothSocket = null
        bluetoothReceiveJob?.cancel()

        // 2. Gửi lệnh ngắt qua Wearable API nếu có
        if (currentId != null && isWearableApiAvailable) {
            try {
                val payload = "DISCONNECT".toByteArray(Charsets.UTF_8)
                messageClient.sendMessage(currentId, "/disconnect", payload)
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

    /**
     * Gửi lệnh rung thử (Ping Test) sang Galaxy Watch 7
     */
    fun sendPingTest() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch"
        addLog("Đang gửi tín hiệu Ping sang $currentName...")

        val socket = bluetoothSocket
        if (socket != null && socket.isConnected) {
            val pingJson = JSONObject().apply {
                put("path", "/ping_test")
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBluetoothPacket(pingJson)
            addLog("Đã gửi Ping Test thành công qua Bluetooth! $currentName sẽ rung phản hồi.")
            return
        }

        val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
        if (targetId == null) {
            addLog("Chưa kết nối thiết bị để gửi Ping Test.")
            return
        }

        scope.launch {
            try {
                val payload = "PING_TEST".toByteArray(Charsets.UTF_8)
                messageClient.sendMessage(targetId, "/ping_test", payload)
                    .addOnSuccessListener {
                        addLog("Đã gửi Ping Test thành công! $currentName sẽ rung phản hồi.")
                    }
                    .addOnFailureListener { e ->
                        addLog("Gửi Ping Test thất bại: ${e.localizedMessage}")
                    }
            } catch (e: Exception) {
                addLog("Lỗi Ping Test: ${e.localizedMessage}")
            }
        }
    }

    private fun startNodeWatcher() {
        nodePollingJob?.cancel()
        nodePollingJob = scope.launch {
            while (isActive) {
                try {
                    if (isBluetoothEnabled() && isWearableApiAvailable && _connectionState.value != ConnectionState.CONNECTED) {
                        nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                            val hasConnectedWatch = nodes.isNotEmpty()
                            if (hasConnectedWatch && _connectionState.value != ConnectionState.CONNECTING) {
                                val firstNode = nodes.first()
                                val watchName = firstNode.displayName.ifEmpty { "Galaxy Watch 7" }
                                if (_activeConnectedNodeId.value == null) {
                                    _activeConnectedNodeId.value = firstNode.id
                                }
                                _connectionState.value = ConnectionState.CONNECTED
                                _livePacket.value = _livePacket.value.copy(
                                    isWatchConnected = true,
                                    connectedDeviceName = watchName,
                                    statusMessage = "Đã kết nối với $watchName"
                                )
                                _discoveredDevices.value = nodes.map {
                                    DiscoveredWatchDevice(
                                        id = it.id,
                                        name = it.displayName.ifEmpty { "Galaxy Watch 7" },
                                        isBonded = true,
                                        isWearOsNode = true,
                                        isConnected = true
                                    )
                                }
                            }
                        }.addOnFailureListener {
                            isWearableApiAvailable = false
                        }
                    }
                } catch (_: Exception) {}
                delay(5000)
            }
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            "/handshake_ack" -> {
                try {
                    val jsonString = String(event.data, Charsets.UTF_8)
                    val json = JSONObject(jsonString)
                    val watchName = json.optString("watchName", "Galaxy Watch 7")
                    _activeConnectedNodeId.value = event.sourceNodeId
                    _connectionState.value = ConnectionState.CONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = watchName,
                        statusMessage = "Đã kết nối với $watchName"
                    )
                    _discoveredDevices.value = _discoveredDevices.value.map {
                        if (it.id == event.sourceNodeId || it.name.contains("Watch", ignoreCase = true)) {
                            it.copy(isConnected = true, name = watchName)
                        } else it
                    }
                    addLog("Đã kết nối với $watchName (Bắt tay thành công!)")
                } catch (_: Exception) {
                    _connectionState.value = ConnectionState.CONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = "Galaxy Watch 7",
                        statusMessage = "Đã kết nối với Galaxy Watch 7"
                    )
                    addLog("Đã kết nối với Galaxy Watch 7.")
                }
            }

            "/watch_status" -> {
                try {
                    val jsonString = String(event.data, Charsets.UTF_8)
                    val json = JSONObject(jsonString)
                    val status = json.optString("status", "")
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
                    val msg = if (status.isNotBlank()) status else if (isOffBody) "Đồng hồ đã tháo khỏi tay" else "Đồng hồ đang trên cổ tay"
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = currentName,
                        statusMessage = "Đã kết nối với $currentName • $msg"
                    )
                    addLog("Trạng thái $currentName: $msg")
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            "/ecg_stream" -> {
                try {
                    val jsonString = String(event.data, Charsets.UTF_8)
                    parseIncomingPacket(jsonString)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun parseIncomingPacket(jsonString: String) {
        val json = JSONObject(jsonString)
        val bpm = json.optInt("bpm", 0)
        val accuracy = json.optInt("accuracy", 3)
        val isMeasuring = json.optBoolean("isMeasuring", true)
        val isSimulated = json.optBoolean("isSimulated", false)
        val isBioActive = json.optBoolean("isBioActive", false)
        val isEcgLeadContact = json.optBoolean("isEcgLeadContact", false)

        val aiObj = json.optJSONObject("aiResult")
        val classId = aiObj?.optInt("classId", 0) ?: 0
        val label = aiObj?.optString("label", "Bình thường (Normal)") ?: "Bình thường (Normal)"
        val confidence = aiObj?.optDouble("confidence", 0.0)?.toFloat() ?: 0f
        val latencyMs = aiObj?.optLong("latencyMs", 0L) ?: 0L
        val isNormal = aiObj?.optBoolean("isNormal", true) ?: true

        val waveformJson = json.optJSONArray("waveform")
        val points = mutableListOf<Float>()
        if (waveformJson != null) {
            for (i in 0 until waveformJson.length()) {
                points.add(waveformJson.optDouble(i, 0.5).toFloat())
            }
        }

        val aiResult = AiDiagnosticResult(
            classId = classId,
            label = label,
            confidence = confidence,
            latencyMs = latencyMs,
            isNormal = isNormal
        )

        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        val statusMsg = when {
            isBioActive && isEcgLeadContact -> "Đang đo BioActive ECG • Giữ yên ngón tay"
            isBioActive -> "Đã kết nối • Chạm ngón tay vào phím trên để đo ECG"
            isSimulated -> "Chế độ mô phỏng ECG"
            else -> "Đã kết nối với $currentName • Nhận ECG trực tiếp"
        }

        _livePacket.value = _livePacket.value.copy(
            timestamp = System.currentTimeMillis(),
            bpm = bpm,
            accuracy = accuracy,
            isMeasuring = isMeasuring,
            isSimulated = isSimulated,
            isWatchConnected = true,
            connectedDeviceName = currentName,
            statusMessage = statusMsg,
            aiResult = aiResult,
            waveform = if (points.isNotEmpty()) points else _livePacket.value.waveform
        )

        // Nếu phát hiện nhịp bất thường (PVC/SVEB/Fusion/Unknown) có đồng thuận cao -> tự động thêm vào lịch sử
        if (!isNormal && bpm > 0 && points.size >= 100 && confidence >= 75f) {
            val currentList = _arrhythmiaEvents.value.toMutableList()
            val lastEventTime = currentList.firstOrNull()?.timestamp ?: 0L
            if (System.currentTimeMillis() - lastEventTime > 3000L) {
                val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                val newEvent = ArrhythmiaEvent(
                    timeFormatted = sdf.format(Date()),
                    classId = classId,
                    label = label,
                    confidence = confidence,
                    bpm = bpm,
                    waveformSnippet = points.take(187)
                )
                currentList.add(0, newEvent)
                _arrhythmiaEvents.value = currentList.take(50)
            }
        }
    }

    /**
     * Chế độ mô phỏng trực quan phục vụ demo/kiểm thử giao diện khi không có Watch kế bên
     */
    fun toggleSimulation(enable: Boolean) {
        if (!enable) {
            simulationJob?.cancel()
            simulationJob = null
            _livePacket.value = LiveEcgPacket()
            return
        }

        simulationJob?.cancel()
        simulationJob = scope.launch {
            var phase = 0f
            var bpm = 74
            val maxPoints = 200
            val buffer = ArrayDeque<Float>(maxPoints)
            repeat(maxPoints) { buffer.add(0.5f) }
            var tickCount = 0
            var isPvcActive = false

            while (isActive) {
                tickCount++
                // Mỗi ~9 giây (khoảng 550 ticks x 16ms), mô phỏng 1 nhịp ngoại tâm thu thất (PVC)
                if (tickCount % 550 in 1..75) {
                    isPvcActive = true
                } else {
                    isPvcActive = false
                }

                // Biến thiên BPM nhẹ
                if ((0..12).random() == 0) {
                    bpm = (bpm + (-1..1).random()).coerceIn(68, 86)
                }

                // Sinh điểm sóng ECG
                val freq = bpm / 60f
                phase += 0.055f
                val p = (phase * freq * 2 * Math.PI) % (2 * Math.PI)
                var y = 0.5f + 0.04f * sin(p).toFloat()

                if (isPvcActive) {
                    // Hình thái sóng PVC: QRS rộng, vọt cao qua ngưỡng 0.82 và có sóng T âm sâu
                    if (p in 1.1..1.6) {
                        y += 0.44f * sin((p - 1.1) / 0.5 * Math.PI).toFloat() // Đạt ~0.89f (vượt ngưỡng 0.82)
                    } else if (p in 1.6..2.0) {
                        y -= 0.18f * sin((p - 1.6) / 0.4 * Math.PI).toFloat()
                    }
                } else {
                    // Phức hợp QRS bình thường
                    if (p in 1.2..1.5) {
                        y += 0.35f * sin((p - 1.2) / 0.3 * Math.PI).toFloat() // Đạt ~0.78f
                    } else if (p in 1.1..1.2) {
                        y -= 0.09f
                    } else if (p in 1.5..1.6) {
                        y -= 0.11f
                    }
                }

                val normalizedY = y.coerceIn(0.05f, 0.98f)
                buffer.removeFirst()
                buffer.addLast(normalizedY)

                val simName = "Galaxy Watch 7 (Mô phỏng)"
                val currentAi = if (isPvcActive) {
                    AiDiagnosticResult(
                        classId = 2,
                        label = "Ngoại tâm thu thất (PVC)",
                        confidence = 94.2f,
                        latencyMs = 7L,
                        isNormal = false
                    )
                } else {
                    AiDiagnosticResult(
                        classId = 0,
                        label = "Bình thường (Normal)",
                        confidence = 98.7f,
                        latencyMs = 8L,
                        isNormal = true
                    )
                }

                _livePacket.value = _livePacket.value.copy(
                    bpm = if (isPvcActive) bpm + 8 else bpm,
                    accuracy = 3,
                    isMeasuring = true,
                    isSimulated = true,
                    isWatchConnected = true,
                    connectedDeviceName = simName,
                    statusMessage = if (isPvcActive) "CẢNH BÁO: Phát hiện sóng ngoại tâm thu PVC!" else "Đang đo mô phỏng ECG trực tiếp (60 FPS)",
                    aiResult = currentAi,
                    waveform = buffer.toList()
                )
                delay(16)
            }
        }
    }

    companion object {
        fun generateSampleBeat(classId: Int): List<Float> {
            val list = mutableListOf<Float>()
            for (i in 0 until 187) {
                val t = i / 187.0
                var y = 0.5 + 0.04 * sin(2 * Math.PI * t)
                if (classId == 2) {
                    // Sóng PVC: QRS giãn rộng và đảo pha
                    if (t in 0.35..0.55) {
                        y += -0.42 * sin((t - 0.35) / 0.20 * Math.PI)
                    }
                } else {
                    // Sóng bình thường / SVEB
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
