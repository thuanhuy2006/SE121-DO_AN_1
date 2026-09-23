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
import com.example.mobile_app.data.EcgSessionRecord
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

    private val _sessionHistory = MutableStateFlow<List<EcgSessionRecord>>(emptyList())
    val sessionHistory: StateFlow<List<EcgSessionRecord>> = _sessionHistory.asStateFlow()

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

        val sampleSessions = listOf(
            EcgSessionRecord(
                timeFormatted = "09:15:30",
                dateFormatted = "22/09/2026",
                durationSeconds = 30,
                totalBeats = 37,
                avgBpm = 74,
                diagnosisLabel = "Nhịp xoang bình thường (Normal)",
                aamiClass = "N",
                confidence = 97.2f,
                isNormal = true,
                probabilities = listOf(0.972f, 0.01f, 0.012f, 0.003f, 0.003f),
                classDistribution = mapOf("N" to 37),
                sampleWaveformSnippet = generateSampleBeat(classId = 0)
            ),
            EcgSessionRecord(
                timeFormatted = "08:30:12",
                dateFormatted = "22/09/2026",
                durationSeconds = 30,
                totalBeats = 42,
                avgBpm = 84,
                diagnosisLabel = "Ngoại tâm thu thất (PVC)",
                aamiClass = "V",
                confidence = 93.8f,
                isNormal = false,
                probabilities = listOf(0.05f, 0.02f, 0.91f, 0.01f, 0.01f),
                classDistribution = mapOf("N" to 38, "V" to 4),
                sampleWaveformSnippet = generateSampleBeat(classId = 2)
            )
        )
        _sessionHistory.value = sampleSessions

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
                // Ưu tiên kết nối node Wear OS trước để tránh nghẽn socket RFCOMM trên Galaxy Watch
                val watchDevice = deviceList.firstOrNull { it.isWearOsNode }
                    ?: deviceList.firstOrNull { 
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
                        _connectionState.value = ConnectionState.CONNECTED
                        _livePacket.value = _livePacket.value.copy(
                            isWatchConnected = true,
                            connectedDeviceName = device.name,
                            statusMessage = "Đã kết nối với ${device.name}"
                        )
                        _discoveredDevices.value = _discoveredDevices.value.map {
                            if (it.id == device.id) it.copy(isConnected = true) else it
                        }
                        addLog("Đã kết nối thành công với ${device.name} qua Wearable API!")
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
            when {
                path == "/ecg_session_completed" -> {
                    parseCompletedSession(json)
                }
                path == "/handshake_ack" || json.has("watchName") -> {
                    val watchName = json.optString("watchName", "Galaxy Watch 7")
                    val isMeasuring = json.optBoolean("isMeasuring", false)
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val isEcgLeadContact = json.optBoolean("isEcgLeadContact", false)
                    val isBioActive = json.optBoolean("isBioActive", false)
                    val isSimulated = json.optBoolean("isSimulated", false)
                    val bpm = json.optInt("bpm", 0)
                    val status = json.optString("status", "Đã kết nối với $watchName")
                    val sessionElapsed = json.optInt("sessionElapsedSeconds", _livePacket.value.sessionElapsedSeconds)
                    val sessionTarget = json.optInt("sessionTargetSeconds", 30)
                    val isSessionActive = json.optBoolean("isSessionActive", _livePacket.value.isSessionActive)
                    val isSessionCompleted = json.optBoolean("isSessionCompleted", _livePacket.value.isSessionCompleted)

                    _connectionState.value = ConnectionState.CONNECTED
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = watchName,
                        isMeasuring = isMeasuring,
                        isOffBody = isOffBody,
                        isEcgLeadContact = isEcgLeadContact,
                        isBioActive = isBioActive,
                        isSimulated = isSimulated,
                        bpm = if (isMeasuring) bpm else 0,
                        statusMessage = status,
                        sessionElapsedSeconds = sessionElapsed,
                        sessionTargetSeconds = sessionTarget,
                        isSessionActive = isSessionActive,
                        isSessionCompleted = isSessionCompleted,
                        waveform = if (isOffBody || !isMeasuring || (!isSimulated && !isEcgLeadContact)) List(187) { 0.5f } else _livePacket.value.waveform
                    )
                    addLog("Đã kết nối với $watchName (Bắt tay thành công!)")
                }
                path == "/measurement_state" -> {
                    val isMeasuring = json.optBoolean("isMeasuring", false)
                    val bpm = json.optInt("bpm", 0)
                    val status = json.optString("status", "")
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val isEcgLeadContact = json.optBoolean("isEcgLeadContact", false)
                    val isBioActive = json.optBoolean("isBioActive", false)
                    val isSimulated = json.optBoolean("isSimulated", false)
                    val sessionElapsed = json.optInt("sessionElapsedSeconds", _livePacket.value.sessionElapsedSeconds)
                    val sessionTarget = json.optInt("sessionTargetSeconds", 30)
                    val isSessionActive = json.optBoolean("isSessionActive", _livePacket.value.isSessionActive)
                    val isSessionCompleted = json.optBoolean("isSessionCompleted", _livePacket.value.isSessionCompleted)

                    val statusMsg = when {
                        status.isNotBlank() -> status
                        isOffBody -> "Đồng hồ đã tháo khỏi cổ tay"
                        !isMeasuring -> "Đã tạm dừng đo"
                        isBioActive && isEcgLeadContact -> "BioActive đang đo: Giữ yên ngón tay..."
                        isBioActive -> "Chạm ngón tay vào phím trên để đo ECG"
                        else -> "Đang đo thời gian thực..."
                    }
                    _livePacket.value = _livePacket.value.copy(
                        isMeasuring = isMeasuring,
                        bpm = if (isMeasuring) bpm else 0,
                        isOffBody = isOffBody,
                        isEcgLeadContact = isEcgLeadContact,
                        isBioActive = isBioActive,
                        isSimulated = isSimulated,
                        statusMessage = statusMsg,
                        sessionElapsedSeconds = sessionElapsed,
                        sessionTargetSeconds = sessionTarget,
                        isSessionActive = isSessionActive,
                        isSessionCompleted = isSessionCompleted,
                        waveform = if (isOffBody || !isMeasuring || (!isSimulated && !isEcgLeadContact)) List(187) { 0.5f } else _livePacket.value.waveform
                    )
                    addLog("Đồng bộ trạng thái từ Watch: ${if (isMeasuring) "Đang đo ($bpm BPM)" else "Tạm dừng"}")
                }
                path == "/watch_status" -> {
                    val status = json.optString("status", "")
                    val isOffBody = json.optBoolean("isOffBody", false)
                    val isMeasuring = json.optBoolean("isMeasuring", _livePacket.value.isMeasuring)
                    val bpm = json.optInt("bpm", _livePacket.value.bpm)
                    val isBioActive = json.optBoolean("isBioActive", _livePacket.value.isBioActive)
                    val isEcgLeadContact = json.optBoolean("isEcgLeadContact", _livePacket.value.isEcgLeadContact)
                    val isSimulated = json.optBoolean("isSimulated", _livePacket.value.isSimulated)
                    val sessionElapsed = json.optInt("sessionElapsedSeconds", _livePacket.value.sessionElapsedSeconds)
                    val sessionTarget = json.optInt("sessionTargetSeconds", 30)
                    val isSessionActive = json.optBoolean("isSessionActive", _livePacket.value.isSessionActive)
                    val isSessionCompleted = json.optBoolean("isSessionCompleted", _livePacket.value.isSessionCompleted)

                    val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
                    val msg = when {
                        status.isNotBlank() -> status
                        isOffBody -> "Đồng hồ đã tháo khỏi cổ tay"
                        isBioActive && isEcgLeadContact -> "BioActive đang đo: Giữ yên ngón tay..."
                        isBioActive -> "Chạm ngón tay vào phím trên để đo ECG"
                        else -> "Đồng hồ đang trên cổ tay"
                    }
                    _livePacket.value = _livePacket.value.copy(
                        isWatchConnected = true,
                        connectedDeviceName = currentName,
                        statusMessage = msg,
                        isOffBody = isOffBody,
                        isMeasuring = isMeasuring,
                        bpm = if (isMeasuring) bpm else 0,
                        isBioActive = isBioActive,
                        isEcgLeadContact = isEcgLeadContact,
                        isSimulated = isSimulated,
                        sessionElapsedSeconds = sessionElapsed,
                        sessionTargetSeconds = sessionTarget,
                        isSessionActive = isSessionActive,
                        isSessionCompleted = isSessionCompleted,
                        waveform = if (isOffBody || !isMeasuring || (!isSimulated && !isEcgLeadContact)) List(187) { 0.5f } else _livePacket.value.waveform
                    )
                }
                path == "/ecg_stream" || json.has("bpm") -> {
                    parseIncomingPacket(jsonStr)
                }
            }
        } catch (e: Exception) {
            parseIncomingPacket(jsonStr)
        }
    }

    private fun parseCompletedSession(json: JSONObject) {
        val timestamp = json.optLong("timestamp", System.currentTimeMillis())
        val timeFormatted = json.optString("timeFormatted", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp)))
        val dateFormatted = json.optString("dateFormatted", SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp)))
        val duration = json.optInt("durationSeconds", 30)
        val totalBeats = json.optInt("totalBeats", 0)
        val avgBpm = json.optInt("avgBpm", 72)
        val diagnosisLabel = json.optString("diagnosisLabel", "Bình thường (Normal)")
        val aamiClass = json.optString("aamiClass", "N")
        val classId = json.optInt("classId", 0)
        val confidence = json.optDouble("confidence", 0.0).toFloat()
        val latencyMs = json.optLong("latencyMs", 0L)
        val isNormal = json.optBoolean("isNormal", true)

        val probsJson = json.optJSONArray("probabilities")
        val probabilities = mutableListOf<Float>()
        if (probsJson != null && probsJson.length() >= 5) {
            for (i in 0 until probsJson.length()) {
                probabilities.add(probsJson.optDouble(i, 0.0).toFloat())
            }
        } else {
            probabilities.addAll(listOf(0.95f, 0.01f, 0.02f, 0.01f, 0.01f))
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

        val sessionRecord = EcgSessionRecord(
            id = UUID.randomUUID().toString(),
            timestamp = timestamp,
            timeFormatted = timeFormatted,
            dateFormatted = dateFormatted,
            durationSeconds = duration,
            totalBeats = totalBeats,
            avgBpm = avgBpm,
            diagnosisLabel = diagnosisLabel,
            aamiClass = aamiClass,
            confidence = confidence,
            isNormal = isNormal,
            probabilities = probabilities,
            classDistribution = distribution,
            sampleWaveformSnippet = if (snippet.isNotEmpty()) snippet else generateSampleBeat(classId)
        )

        // Đưa vào đầu danh sách lịch sử đo 30s
        val currentSessions = _sessionHistory.value.toMutableList()
        currentSessions.add(0, sessionRecord)
        _sessionHistory.value = currentSessions.take(50)

        // Cập nhật live packet sang trạng thái hoàn tất phiên 30s
        _livePacket.value = _livePacket.value.copy(
            isSessionCompleted = true,
            isSessionActive = false,
            sessionElapsedSeconds = 30,
            statusMessage = "Đã hoàn thành phiên 30s: [$aamiClass] $diagnosisLabel",
            aiResult = AiDiagnosticResult(
                classId = classId,
                aamiCategory = aamiClass,
                label = diagnosisLabel,
                confidence = confidence,
                latencyMs = latencyMs,
                isNormal = isNormal,
                probabilities = probabilities,
                totalBeatsAnalyzed = totalBeats
            )
        )

        addLog("Đã nhận kết quả phiên đo 30s từ Watch: [$aamiClass] $diagnosisLabel (Độ tin cậy: ${confidence}%)")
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

    fun startMeasurement() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch"
        addLog("Gửi lệnh BẮT ĐẦU ĐO sang $currentName...")

        val socket = bluetoothSocket
        if (socket != null && socket.isConnected) {
            val json = JSONObject().apply {
                put("path", "/start_measurement")
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBluetoothPacket(json)
            addLog("Đã gửi lệnh Bắt đầu đo qua Bluetooth SPP.")
            _livePacket.value = _livePacket.value.copy(isMeasuring = true, statusMessage = "Đang khởi động cảm biến Watch...")
            return
        }

        val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
        if (targetId != null && isWearableApiAvailable) {
            scope.launch {
                try {
                    val payload = "START".toByteArray(Charsets.UTF_8)
                    messageClient.sendMessage(targetId, "/start_measurement", payload)
                        .addOnSuccessListener {
                            addLog("Đã gửi lệnh Bắt đầu đo sang $currentName qua Wearable API.")
                            _livePacket.value = _livePacket.value.copy(isMeasuring = true, statusMessage = "Đang khởi động cảm biến Watch...")
                        }
                        .addOnFailureListener { e ->
                            addLog("Gửi lệnh Bắt đầu đo thất bại: ${e.localizedMessage}")
                        }
                } catch (e: Exception) {
                    addLog("Lỗi gửi lệnh Bắt đầu đo: ${e.localizedMessage}")
                }
            }
        } else {
            addLog("Chưa kết nối Galaxy Watch để điều khiển đo.")
        }
    }

    fun stopMeasurement() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch"
        addLog("Gửi lệnh TẠM DỪNG ĐO sang $currentName...")

        val socket = bluetoothSocket
        if (socket != null && socket.isConnected) {
            val json = JSONObject().apply {
                put("path", "/stop_measurement")
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBluetoothPacket(json)
            addLog("Đã gửi lệnh Tạm dừng đo qua Bluetooth SPP.")
            _livePacket.value = _livePacket.value.copy(isMeasuring = false, statusMessage = "Đã tạm dừng đo.")
            return
        }

        val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
        if (targetId != null && isWearableApiAvailable) {
            scope.launch {
                try {
                    val payload = "STOP".toByteArray(Charsets.UTF_8)
                    messageClient.sendMessage(targetId, "/stop_measurement", payload)
                        .addOnSuccessListener {
                            addLog("Đã gửi lệnh Tạm dừng đo sang $currentName qua Wearable API.")
                            _livePacket.value = _livePacket.value.copy(isMeasuring = false, statusMessage = "Đã tạm dừng đo.")
                        }
                        .addOnFailureListener { e ->
                            addLog("Gửi lệnh Tạm dừng thất bại: ${e.localizedMessage}")
                        }
                } catch (e: Exception) {
                    addLog("Lỗi gửi lệnh Tạm dừng: ${e.localizedMessage}")
                }
            }
        } else {
            addLog("Chưa kết nối Galaxy Watch để điều khiển đo.")
        }
    }

    fun restartSession() {
        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch"
        addLog("Gửi yêu cầu BẮT ĐẦU ĐO LẠI 30s sang $currentName...")

        val socket = bluetoothSocket
        if (socket != null && socket.isConnected) {
            val json = JSONObject().apply {
                put("path", "/restart_session")
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBluetoothPacket(json)
            addLog("Đã gửi yêu cầu Đo lại 30s qua Bluetooth SPP.")
            _livePacket.value = _livePacket.value.copy(
                sessionElapsedSeconds = 0,
                isSessionActive = true,
                isSessionCompleted = false,
                statusMessage = "Bắt đầu đo lại 30 giây..."
            )
            return
        }

        val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
        if (targetId != null && isWearableApiAvailable) {
            scope.launch {
                try {
                    val payload = "RESTART".toByteArray(Charsets.UTF_8)
                    messageClient.sendMessage(targetId, "/restart_session", payload)
                        .addOnSuccessListener {
                            addLog("Đã gửi yêu cầu Đo lại 30s sang $currentName.")
                            _livePacket.value = _livePacket.value.copy(
                                sessionElapsedSeconds = 0,
                                isSessionActive = true,
                                isSessionCompleted = false,
                                statusMessage = "Bắt đầu đo lại 30 giây..."
                            )
                        }
                        .addOnFailureListener { e ->
                            addLog("Gửi yêu cầu Đo lại 30s thất bại: ${e.localizedMessage}")
                        }
                } catch (e: Exception) {
                    addLog("Lỗi gửi yêu cầu Đo lại: ${e.localizedMessage}")
                }
            }
        } else {
            addLog("Chưa kết nối Galaxy Watch để đo lại.")
        }
    }

    fun setWatchSimulationMode(enable: Boolean) {
        val socket = bluetoothSocket
        if (socket != null && socket.isConnected) {
            val json = JSONObject().apply {
                put("path", "/set_simulation_mode")
                put("enable", enable)
                put("timestamp", System.currentTimeMillis())
            }.toString()
            sendBluetoothPacket(json)
            return
        }

        val targetId = _activeConnectedNodeId.value ?: _discoveredDevices.value.firstOrNull { it.isWearOsNode }?.id
        if (targetId != null && isWearableApiAvailable) {
            scope.launch {
                try {
                    val payload = JSONObject().apply { put("enable", enable) }.toString().toByteArray(Charsets.UTF_8)
                    messageClient.sendMessage(targetId, "/set_simulation_mode", payload)
                } catch (_: Exception) {}
            }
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
                                try {
                                    val handshakePayload = "HANDSHAKE".toByteArray(Charsets.UTF_8)
                                    messageClient.sendMessage(firstNode.id, "/handshake_request", handshakePayload)
                                } catch (_: Exception) {}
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
        val jsonString = String(event.data, Charsets.UTF_8)
        when (event.path) {
            "/handshake_ack" -> {
                try {
                    _activeConnectedNodeId.value = event.sourceNodeId
                    handleIncomingJson(jsonString)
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
            "/measurement_state" -> {
                handleIncomingJson(jsonString)
            }
            "/watch_status" -> {
                handleIncomingJson(jsonString)
            }
            "/ecg_session_completed" -> {
                handleIncomingJson(jsonString)
            }
            "/ecg_stream" -> {
                parseIncomingPacket(jsonString)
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
        val isOffBody = json.optBoolean("isOffBody", false)
        val sessionElapsed = json.optInt("sessionElapsedSeconds", _livePacket.value.sessionElapsedSeconds)
        val sessionTarget = json.optInt("sessionTargetSeconds", 30)
        val isSessionActive = json.optBoolean("isSessionActive", _livePacket.value.isSessionActive)
        val isSessionCompleted = json.optBoolean("isSessionCompleted", _livePacket.value.isSessionCompleted)

        val aiObj = json.optJSONObject("aiResult")
        val classId = aiObj?.optInt("classId", 0) ?: 0
        val aamiCategory = aiObj?.optString("aamiClass", "N") ?: "N"
        val label = aiObj?.optString("label", "Bình thường (Normal)") ?: "Bình thường (Normal)"
        val confidence = aiObj?.optDouble("confidence", 0.0)?.toFloat() ?: 0f
        val latencyMs = aiObj?.optLong("latencyMs", 0L) ?: 0L
        val isNormal = aiObj?.optBoolean("isNormal", true) ?: true

        val probsJson = aiObj?.optJSONArray("probabilities")
        val probabilities = mutableListOf<Float>()
        if (probsJson != null && probsJson.length() >= 5) {
            for (i in 0 until 5) {
                probabilities.add(probsJson.optDouble(i, 0.0).toFloat())
            }
        } else {
            if (isNormal) {
                probabilities.addAll(listOf(0.96f, 0.01f, 0.02f, 0.005f, 0.005f))
            } else {
                when (classId) {
                    1 -> probabilities.addAll(listOf(0.04f, 0.91f, 0.03f, 0.01f, 0.01f))
                    2 -> probabilities.addAll(listOf(0.03f, 0.02f, 0.92f, 0.02f, 0.01f))
                    3 -> probabilities.addAll(listOf(0.05f, 0.03f, 0.04f, 0.86f, 0.02f))
                    else -> probabilities.addAll(listOf(0.06f, 0.04f, 0.05f, 0.03f, 0.82f))
                }
            }
        }

        val totalBeats = json.optInt("totalBeats", _livePacket.value.aiResult.totalBeatsAnalyzed + 1)

        val waveformJson = json.optJSONArray("waveform")
        val points = mutableListOf<Float>()
        if (waveformJson != null) {
            for (i in 0 until waveformJson.length()) {
                points.add(waveformJson.optDouble(i, 0.5).toFloat())
            }
        }

        val aiResult = AiDiagnosticResult(
            classId = classId,
            aamiCategory = aamiCategory,
            label = label,
            confidence = confidence,
            latencyMs = latencyMs,
            isNormal = isNormal,
            probabilities = probabilities,
            totalBeatsAnalyzed = totalBeats
        )

        val safeAiResult = if (isOffBody) {
            AiDiagnosticResult(
                classId = 0,
                aamiCategory = "N",
                label = "Đồng hồ đã tháo khỏi cổ tay",
                confidence = 0f,
                latencyMs = 0L,
                isNormal = true,
                probabilities = listOf(1.0f, 0f, 0f, 0f, 0f),
                totalBeatsAnalyzed = _livePacket.value.aiResult.totalBeatsAnalyzed
            )
        } else if (!isSimulated && !isEcgLeadContact) {
            AiDiagnosticResult(
                classId = 0,
                aamiCategory = "N",
                label = "Chờ tiếp xúc điện cực...",
                confidence = 0f,
                latencyMs = 0L,
                isNormal = true,
                probabilities = listOf(1.0f, 0f, 0f, 0f, 0f),
                totalBeatsAnalyzed = _livePacket.value.aiResult.totalBeatsAnalyzed
            )
        } else {
            aiResult
        }

        val safeWaveform = if (isOffBody || !isMeasuring || (!isSimulated && !isEcgLeadContact)) {
            List(187) { 0.5f }
        } else if (points.isNotEmpty()) {
            points
        } else {
            _livePacket.value.waveform
        }

        val currentName = _livePacket.value.connectedDeviceName ?: "Galaxy Watch 7"
        val statusMsg = when {
            isOffBody -> "Đồng hồ đã tháo khỏi cổ tay"
            isBioActive && isEcgLeadContact -> "BioActive đang đo: Giữ yên ngón tay..."
            isBioActive -> "Chạm ngón tay vào phím trên để đo ECG"
            isSimulated -> "Chế độ mô phỏng ECG"
            else -> "Đã kết nối với $currentName • Nhận ECG trực tiếp"
        }

        _livePacket.value = _livePacket.value.copy(
            timestamp = System.currentTimeMillis(),
            bpm = 0,
            accuracy = accuracy,
            isMeasuring = isMeasuring,
            isSimulated = isSimulated,
            isWatchConnected = true,
            connectedDeviceName = currentName,
            statusMessage = statusMsg,
            aiResult = safeAiResult,
            waveform = safeWaveform,
            isOffBody = isOffBody,
            isEcgLeadContact = isEcgLeadContact,
            isBioActive = isBioActive,
            sessionElapsedSeconds = sessionElapsed,
            sessionTargetSeconds = sessionTarget,
            isSessionActive = isSessionActive,
            isSessionCompleted = isSessionCompleted
        )

        // Nếu phát hiện nhịp bất thường (PVC/SVEB/Fusion/Unknown) có đồng thuận cao -> tự động thêm vào lịch sử
        if (!isNormal && isMeasuring && !isOffBody && (isEcgLeadContact || isSimulated) && points.size >= 100 && confidence >= 75f) {
            val currentList = _arrhythmiaEvents.value.toMutableList()
            val lastEventTime = currentList.firstOrNull()?.timestamp ?: 0L
            if (System.currentTimeMillis() - lastEventTime > 3000L) {
                val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                val newEvent = ArrhythmiaEvent(
                    timeFormatted = sdf.format(Date()),
                    classId = classId,
                    label = label,
                    confidence = confidence,
                    bpm = 0,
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
        if (_connectionState.value == ConnectionState.CONNECTED) {
            setWatchSimulationMode(enable)
            if (!enable) {
                simulationJob?.cancel()
                simulationJob = null
            }
            return
        }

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
            var sessionSeconds = 0
            var tickSinceSec = 0
            var sessionCompletedTriggered = false

            while (isActive) {
                tickCount++
                tickSinceSec++
                if (tickSinceSec >= 62) {
                    tickSinceSec = 0
                    if (sessionSeconds < 30) {
                        sessionSeconds++
                        if (sessionSeconds >= 30 && !sessionCompletedTriggered) {
                            sessionCompletedTriggered = true
                            // Kích hoạt hoàn tất phiên mô phỏng 30s
                            val now = System.currentTimeMillis()
                            val completedJson = JSONObject().apply {
                                put("path", "/ecg_session_completed")
                                put("timestamp", now)
                                put("durationSeconds", 30)
                                put("totalBeats", 38)
                                put("avgBpm", 76)
                                put("diagnosisLabel", "Ngoại tâm thu thất (PVC)")
                                put("aamiClass", "V")
                                put("classId", 2)
                                put("confidence", 94.6)
                                put("latencyMs", 8L)
                                put("isNormal", false)
                                put("probabilities", JSONArray(listOf(0.04, 0.02, 0.93, 0.005, 0.005)))
                                put("classDistribution", JSONObject().apply {
                                    put("N", 34)
                                    put("V", 4)
                                })
                                put("sampleSnippet", JSONArray(generateSampleBeat(classId = 2)))
                            }
                            parseCompletedSession(completedJson)
                        }
                    }
                }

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
                val currentAi = if (sessionCompletedTriggered) {
                    _livePacket.value.aiResult
                } else if (isPvcActive) {
                    AiDiagnosticResult(
                        classId = 2,
                        aamiCategory = "V",
                        label = "Ngoại tâm thu thất (PVC)",
                        confidence = 94.2f,
                        latencyMs = 7L,
                        isNormal = false,
                        probabilities = listOf(0.03f, 0.02f, 0.942f, 0.005f, 0.003f),
                        totalBeatsAnalyzed = (tickCount / 50) + 1
                    )
                } else {
                    AiDiagnosticResult(
                        classId = 0,
                        aamiCategory = "N",
                        label = "Bình thường (Normal)",
                        confidence = 98.7f,
                        latencyMs = 8L,
                        isNormal = true,
                        probabilities = listOf(0.987f, 0.005f, 0.004f, 0.002f, 0.002f),
                        totalBeatsAnalyzed = (tickCount / 50) + 1
                    )
                }

                val simStatus = when {
                    sessionCompletedTriggered -> "Hoàn tất phiên đo 30s • Đã lưu vào lịch sử"
                    isPvcActive -> "CẢNH BÁO: Phát hiện sóng ngoại tâm thu PVC!"
                    else -> "Mô phỏng phiên đo 30s: ${sessionSeconds}/30s"
                }

                _livePacket.value = _livePacket.value.copy(
                    bpm = 0,
                    accuracy = 3,
                    isMeasuring = true,
                    isSimulated = true,
                    isWatchConnected = true,
                    connectedDeviceName = simName,
                    statusMessage = simStatus,
                    aiResult = currentAi,
                    waveform = buffer.toList(),
                    sessionElapsedSeconds = sessionSeconds,
                    sessionTargetSeconds = 30,
                    isSessionActive = !sessionCompletedTriggered,
                    isSessionCompleted = sessionCompletedTriggered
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
