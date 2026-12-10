package com.example.doan1.sync

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

/**
 * Manages Watch <-> Phone Data Layer communication across Wearable API,
 * Bluetooth RFCOMM fallback, Wi-Fi LAN fallback, and offline pending session cache.
 */
class WatchTransportBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val buildStatusJson: (path: String) -> String,
    private val onRemoteCommand: (path: String, payloadStr: String, sourceNodeId: String?) -> Unit,
    private val onPhoneConnectionChanged: (Boolean) -> Unit,
    private val onSyncStatusMessage: (String) -> Unit,
    private val onBluetoothConnectedHaptic: () -> Unit
) : MessageClient.OnMessageReceivedListener, DataClient.OnDataChangedListener {

    private val tag = "WatchTransportBridge"

    private val dataClient: DataClient = Wearable.getDataClient(context)
    private val messageClient: MessageClient = Wearable.getMessageClient(context)
    private val nodeClient = Wearable.getNodeClient(context)

    private val sppUuid: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    @Volatile
    private var bluetoothServerSocket: BluetoothServerSocket? = null
    @Volatile
    private var connectedClientSocket: BluetoothSocket? = null
    private var btServerJob: Job? = null
    private var btClientReceiveJob: Job? = null
    private val socketLock = Any()
    private val bridgeLock = Any()

    private var wifiUdpJob: Job? = null
    private var wifiTcpServerJob: Job? = null
    @Volatile
    private var wifiTcpServerSocket: ServerSocket? = null
    @Volatile
    private var wifiUdpSocket: DatagramSocket? = null
    @Volatile
    private var connectedTcpSocket: Socket? = null

    @Volatile
    var cachedTargetNodeId: String? = null
        private set

    private val enableLanBridge: Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val offlinePrefs by lazy {
        context.getSharedPreferences("ecg_watch_offline_cache", Context.MODE_PRIVATE)
    }

    // Phiên chờ đồng bộ chỉ bị xóa khi điện thoại đã ACK
    private val pendingStore: PendingSessionStore by lazy {
        PendingSessionStore(File(context.filesDir, "pending_sessions")).also(::migrateLegacyPendingSessions)
    }
    private val flushBatchSize = 10
    private var nextBatchJob: Job? = null

    /** Chuyển hàng đợi cũ (StringSet trong SharedPreferences) sang file; chỉ xóa bản cũ khi mọi phiên đã ghi xong. */
    private fun migrateLegacyPendingSessions(store: PendingSessionStore) {
        val legacy = offlinePrefs.getStringSet("pending_sessions", null) ?: return
        val failed = legacy.count { !store.save(it) }
        if (failed == 0) {
            offlinePrefs.edit().remove("pending_sessions").apply()
            Log.i(tag, "Đã chuyển ${legacy.size} phiên chờ từ SharedPreferences sang file")
        } else {
            Log.w(tag, "Còn $failed/${legacy.size} phiên chờ cũ chưa chuyển được, giữ nguyên bản cũ")
        }
    }

    // P1-5: Phone gửi cùng một lệnh qua MessageClient, DataItem /mobile_command và bridge.
    // Bỏ lệnh trùng (cùng path + payload) trong cửa sổ ngắn để không chạy 2 lần.
    private val commandDeduplicator = CommandDeduplicator(dedupWindowMs = 3_000L, staleDataItemMs = 15_000L)

    // P1-4: chỉ flush hàng đợi offline khi vừa có kết nối lại, hoặc tối đa mỗi 60 giây
    @Volatile
    private var hadConnectedNode = false
    @Volatile
    private var lastFlushAtMs = 0L
    private val minFlushIntervalMs = 60_000L

    private fun dispatchRemoteCommand(path: String, payloadStr: String, sourceNodeId: String?) {
        if (commandDeduplicator.isDuplicate(path, payloadStr)) {
            Log.d(tag, "Bỏ qua lệnh trùng $path (đã nhận qua kênh khác)")
            return
        }
        onRemoteCommand(path, payloadStr, sourceNodeId)
    }

    fun start() {
        messageClient.addListener(this)
        dataClient.addListener(this)
    }

    fun release() {
        try {
            messageClient.removeListener(this)
        } catch (_: Exception) {}
        try {
            dataClient.removeListener(this)
        } catch (_: Exception) {}
        stopBridgeServers()
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED) {
                val path = event.dataItem.uri.path ?: continue
                if (path == "/mobile_command") {
                    try {
                        val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                        val cmd = dataMap.getString("command", "")
                        val sentAt = dataMap.getLong("timestamp", 0L)
                        if (commandDeduplicator.isStaleDataItem(sentAt)) {
                            // DataItem có thể đến muộn khi đồng hồ kết nối lại: không chạy lệnh cũ
                            Log.d(tag, "Bỏ qua lệnh cũ $cmd từ DataItem (${System.currentTimeMillis() - sentAt} ms)")
                            continue
                        }
                        dispatchRemoteCommand(cmd, dataMap.getString("payload", ""), null)
                    } catch (e: Exception) {
                        Log.w(tag, "Lỗi đọc /mobile_command từ DataClient: ${e.message}")
                    }
                }
            }
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        cachedTargetNodeId = event.sourceNodeId
        onPhoneConnectionChanged(true)
        val payloadStr = try {
            String(event.data, Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        dispatchRemoteCommand(event.path, payloadStr, event.sourceNodeId)
    }

    fun refreshConnectedNodes() {
        try {
            nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                val first = nodes.firstOrNull()
                if (first != null) {
                    cachedTargetNodeId = first.id
                    onPhoneConnectionChanged(true)
                    val justReconnected = !hadConnectedNode
                    hadConnectedNode = true
                    if (justReconnected || System.currentTimeMillis() - lastFlushAtMs >= minFlushIntervalMs) {
                        flushPendingOfflineSessions()
                    }
                } else {
                    hadConnectedNode = false
                    cachedTargetNodeId = null
                    val hasBridge = connectedClientSocket?.isConnected == true || connectedTcpSocket?.isConnected == true
                    if (!hasBridge) onPhoneConnectionChanged(false)
                }
            }
        } catch (_: Exception) {}
    }

    fun sendStatusMessage(path: String, targetNodeId: String? = null, includeDataClient: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            try {
                val now = System.currentTimeMillis()
                val jsonStr = buildStatusJson(path)
                val payload = jsonStr.toByteArray(Charsets.UTF_8)

                if (includeDataClient) {
                    try {
                        val putReq = PutDataMapRequest.create("/watch_status").apply {
                            dataMap.putString("status_json", jsonStr)
                            dataMap.putLong("timestamp", now)
                        }.asPutDataRequest().setUrgent()
                        dataClient.putDataItem(putReq).addOnFailureListener { e ->
                            Log.w(tag, "Ghi /watch_status thất bại: ${e.message}")
                        }
                    } catch (_: Exception) {}
                }

                sendMessageToTargetOrAll(path, payload, targetNodeId)
                sendToDataLayerBridgeSockets(jsonStr)
            } catch (_: Exception) {}
        }
    }

    fun sendMessageToTargetOrAll(path: String, payload: ByteArray, targetNodeId: String? = null) {
        val target = targetNodeId ?: cachedTargetNodeId
        try {
            if (target != null) {
                messageClient.sendMessage(target, path, payload)
            } else {
                nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, path, payload)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    fun sendModelTransferStatus(
        status: String,
        progress: Int,
        modelId: String,
        modelName: String,
        message: String,
        targetNodeId: String?
    ) {
        scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val jsonStr = JSONObject().apply {
                put("path", "/model_transfer_status")
                put("status", status)
                put("progress", progress)
                put("modelId", modelId)
                put("modelName", modelName)
                put("message", message)
                put("timestamp", now)
            }.toString()
            val payload = jsonStr.toByteArray(Charsets.UTF_8)

            try {
                val putReq = PutDataMapRequest.create("/model_transfer_status").apply {
                    dataMap.putString("status_json", jsonStr)
                    dataMap.putLong("timestamp", now)
                }.asPutDataRequest().setUrgent()
                dataClient.putDataItem(putReq).addOnFailureListener { e ->
                    Log.w(tag, "Ghi /model_transfer_status thất bại: ${e.message}")
                }
            } catch (_: Exception) {}

            sendMessageToTargetOrAll("/model_transfer_status", payload, targetNodeId)
            sendToDataLayerBridgeSockets(jsonStr)
        }
    }

    fun pushSessionJsonViaDataLayer(jsonString: String) {
        try {
            val timestamp = try {
                JSONObject(jsonString).optLong("timestamp", System.currentTimeMillis())
            } catch (_: Exception) {
                System.currentTimeMillis()
            }
            val payload = jsonString.toByteArray(Charsets.UTF_8)

            val latestDataReq = PutDataMapRequest.create("/ecg_session_report").apply {
                dataMap.putString("session_json", jsonString)
                dataMap.putLong("timestamp", timestamp)
                dataMap.putLong("sync_nonce", System.nanoTime())
            }.asPutDataRequest().setUrgent()

            val historyItemReq = PutDataMapRequest.create("/ecg_session_report/$timestamp").apply {
                dataMap.putString("session_json", jsonString)
                dataMap.putLong("timestamp", timestamp)
            }.asPutDataRequest().setUrgent()

            dataClient.putDataItem(latestDataReq).addOnSuccessListener {
                Log.i(tag, "Đã ghi báo cáo phiên đo vào Wearable DataClient (/ecg_session_report)")
                // Ghi DataItem thành công chỉ là đã xếp hàng trên đồng hồ, chưa phải điện thoại đã nhận
                onSyncStatusMessage("Đã lưu trên đồng hồ • Chờ điện thoại xác nhận...")
            }.addOnFailureListener { e ->
                // P2-6: DataItem tối đa ~100 KB; trước đây lỗi này bị nuốt im lặng
                Log.e(tag, "Ghi /ecg_session_report thất bại (${payload.size} B): ${e.message}")
                onSyncStatusMessage("Data Layer lỗi, đang thử gửi qua Message...")
            }
            dataClient.putDataItem(historyItemReq).addOnFailureListener { e ->
                Log.e(tag, "Ghi /ecg_session_report/$timestamp thất bại (${payload.size} B): ${e.message}")
            }

            nodeClient.connectedNodes.addOnSuccessListener { nodes ->
                if (nodes.isNotEmpty()) {
                    onPhoneConnectionChanged(true)
                    cachedTargetNodeId = nodes.first().id
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, "/ecg_session_completed", payload)
                            .addOnSuccessListener {
                                onSyncStatusMessage("Đã gửi sang ${node.displayName} • Chờ Phone ACK...")
                            }
                    }
                }
            }

            val deliveredViaBridge = sendToDataLayerBridgeSockets(jsonString)
            if (deliveredViaBridge) {
                onSyncStatusMessage("Đã truyền qua Bridge • Chờ Phone ACK...")
            }
        } catch (e: Exception) {
            Log.e(tag, "Lỗi khi đồng bộ qua Wearable Data Layer: ${e.message}", e)
        }
    }

    fun deleteSessionDataItem(sessionId: String) {
        val tsFromId = sessionId.removePrefix("session_").toLongOrNull()
        if (tsFromId != null && tsFromId > 0L) {
            try {
                dataClient.deleteDataItems(Uri.parse("wear://*/ecg_session_report/$tsFromId"))
            } catch (_: Exception) {}
        }
        // P2-6: khi mọi phiên đã được ACK, xóa luôn DataItem "bản mới nhất" để phiên người dùng
        // đã xóa trên điện thoại không bị đồng bộ lại
        scope.launch(Dispatchers.IO) {
            if (pendingStore.count() == 0) {
                try {
                    dataClient.deleteDataItems(Uri.parse("wear://*/ecg_session_report"))
                } catch (_: Exception) {}
            }
        }
    }

    /** Trả false nếu không lưu được; nơi gọi phải báo cho người dùng vì phiên này chưa an toàn. */
    fun savePendingOfflineSession(sessionJson: String): Boolean {
        val saved = pendingStore.save(sessionJson)
        if (saved) {
            Log.d(tag, "Đã lưu phiên đo vào bộ nhớ đệm offline Watch. Tổng: ${pendingStore.count()} phiên chờ đồng bộ.")
        } else {
            Log.e(tag, "Không lưu được phiên đo vào hàng đợi offline (đang chờ ${pendingStore.count()} phiên)")
        }
        return saved
    }

    fun pendingSessionCount(): Int = pendingStore.count()

    fun removePendingOfflineSessionById(sessionId: String) {
        if (pendingStore.remove(sessionId)) {
            val remaining = pendingStore.count()
            Log.d(tag, "Đã xóa phiên đo $sessionId khỏi offline cache sau khi nhận ACK. Còn lại: $remaining")
            // Điện thoại đang nhận tốt: gửi tiếp lô sau. Không có ACK nào thì cũng không gửi dồn.
            if (remaining > 0) {
                nextBatchJob?.cancel()
                nextBatchJob = scope.launch {
                    delay(2_000L)
                    flushPendingOfflineSessions()
                }
            }
        }
    }

    fun flushPendingOfflineSessions() {
        lastFlushAtMs = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            try {
                val pending = pendingStore.nextBatch(flushBatchSize)
                if (pending.isEmpty()) return@launch
                Log.i(tag, "Bắt đầu đồng bộ ${pending.size} phiên đo từ Watch sang Mobile...")

                for (sessionJson in pending) {
                    pushSessionJsonViaDataLayer(sessionJson)
                }
            } catch (e: Exception) {
                Log.w(tag, "Lỗi khi đồng bộ offline sessions: ${e.message}")
            }
        }
    }

    fun sendToDataLayerBridgeSockets(jsonString: String): Boolean {
        var sentAny = false
        val btSock = connectedClientSocket
        if (btSock != null && btSock.isConnected) {
            try {
                synchronized(socketLock) {
                    btSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                    btSock.outputStream.flush()
                }
                sentAny = true
            } catch (_: Exception) {
                try { btSock.close() } catch (_: Exception) {}
                connectedClientSocket = null
            }
        }

        val tcpSock = connectedTcpSocket
        if (tcpSock != null && tcpSock.isConnected && !tcpSock.isClosed) {
            try {
                synchronized(socketLock) {
                    tcpSock.outputStream.write((jsonString + "\n").toByteArray(Charsets.UTF_8))
                    tcpSock.outputStream.flush()
                }
                sentAny = true
            } catch (_: Exception) {
                try { tcpSock.close() } catch (_: Exception) {}
                connectedTcpSocket = null
            }
        }
        return sentAny
    }

    fun startBridgeServers() {
        startBluetoothDataLayerServer()
        if (enableLanBridge) {
            startWifiLanDataLayerServer()
        }
    }

    fun stopBridgeServers() {
        synchronized(bridgeLock) {
            btServerJob?.cancel()
            btServerJob = null
            btClientReceiveJob?.cancel()
            btClientReceiveJob = null
            wifiUdpJob?.cancel()
            wifiUdpJob = null
            wifiTcpServerJob?.cancel()
            wifiTcpServerJob = null
            try { connectedClientSocket?.close() } catch (_: Exception) {}
            connectedClientSocket = null
            try { bluetoothServerSocket?.close() } catch (_: Exception) {}
            bluetoothServerSocket = null
            try { connectedTcpSocket?.close() } catch (_: Exception) {}
            connectedTcpSocket = null
            try { wifiTcpServerSocket?.close() } catch (_: Exception) {}
            wifiTcpServerSocket = null
            try { wifiUdpSocket?.close() } catch (_: Exception) {}
            wifiUdpSocket = null
        }
    }

    private fun startWifiLanDataLayerServer() {
        if (!enableLanBridge) return
        synchronized(bridgeLock) {
            if (wifiTcpServerJob?.isActive != true) {
                wifiTcpServerJob = scope.launch(Dispatchers.IO) {
                    while (isActive) {
                        var server: ServerSocket? = null
                        try {
                            server = ServerSocket(48952)
                            wifiTcpServerSocket = server
                            Log.i(tag, "Wi-Fi Data Layer Bridge TCP Server lắng nghe tại cổng 48952")
                            while (isActive) {
                                val client = server.accept() ?: break
                                connectedTcpSocket = client
                                onPhoneConnectionChanged(true)
                                handleBridgeStream(client.inputStream) { line ->
                                    synchronized(socketLock) {
                                        client.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
                                        client.outputStream.flush()
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            if (wifiTcpServerSocket === server) {
                                wifiTcpServerSocket = null
                            }
                            try { server?.close() } catch (_: Exception) {}
                        }
                        delay(2000)
                    }
                }
            }

            if (wifiUdpJob?.isActive != true) {
                wifiUdpJob = scope.launch(Dispatchers.IO) {
                    var udp: DatagramSocket? = null
                    try {
                        udp = DatagramSocket(48951).apply { broadcast = true }
                        wifiUdpSocket = udp
                        val buf = ByteArray(4096)
                        while (isActive) {
                            val pkt = DatagramPacket(buf, buf.size)
                            udp.receive(pkt)
                            val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                            if (msg.contains("DISCOVER_WATCH_DATA_LAYER")) {
                                val ack = buildStatusJson("/handshake_ack").toByteArray(Charsets.UTF_8)
                                val reply = DatagramPacket(ack, ack.size, pkt.address, pkt.port)
                                udp.send(reply)
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        if (wifiUdpSocket === udp) {
                            wifiUdpSocket = null
                        }
                        try { udp?.close() } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothDataLayerServer() {
        val adapter = bluetoothAdapter ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasConnect = ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasConnect) return
        }
        synchronized(bridgeLock) {
            if (btServerJob?.isActive == true) return

            btServerJob?.cancel()
            btServerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (!adapter.isEnabled) {
                    delay(4000)
                    continue
                }
                try { bluetoothServerSocket?.close() } catch (_: Exception) {}

                try {
                    // Chỉ dùng RFCOMM secure (yêu cầu thiết bị đã ghép đôi/bonded).
                    // Không fallback sang insecure vì client đó sẽ nhận được dữ liệu ECG đang chờ đồng bộ.
                    val server = adapter.listenUsingRfcommWithServiceRecord("GalaxyWatchEcg", sppUuid)
                    bluetoothServerSocket = server
                    Log.i(tag, "Bluetooth Data Layer Fallback Server sẵn sàng nhận kết nối từ Mobile...")

                    while (isActive) {
                        val clientSocket = try { server.accept() } catch (_: Exception) { break }
                        if (clientSocket != null) {
                            Log.i(tag, "Mobile đã kết nối vào Data Layer Fallback Channel!")
                            try { connectedClientSocket?.close() } catch (_: Exception) {}
                            connectedClientSocket = clientSocket
                            onPhoneConnectionChanged(true)
                            onBluetoothConnectedHaptic()

                            val ack = buildStatusJson("/handshake_ack")
                            sendToDataLayerBridgeSockets(ack)
                            flushPendingOfflineSessions()

                            btClientReceiveJob?.cancel()
                            btClientReceiveJob = scope.launch(Dispatchers.IO) {
                                handleBridgeStream(clientSocket.inputStream) { line ->
                                    sendToDataLayerBridgeSockets(line)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(tag, "Bluetooth Data Layer Server: ${e.localizedMessage}")
                }
                delay(1500)
            }
        }
        }
    }

    private fun handleBridgeStream(inputStream: InputStream, replyWriter: (String) -> Unit) {
        try {
            val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
            replyWriter(buildStatusJson("/handshake_ack"))
            val pending = pendingStore.nextBatch(flushBatchSize)
            for (sessionJson in pending) {
                replyWriter(sessionJson)
            }

            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) {
                    try {
                        val json = JSONObject(line)
                        val path = json.optString("path", "")
                        // P1-3: Phone bọc lệnh thành {"path","payload":"<chuỗi>","timestamp"}.
                        // Bóc payload để handler nhận đúng định dạng như khi đi qua MessageClient.
                        val payloadStr = if (json.has("payload")) json.optString("payload", "") else line
                        dispatchRemoteCommand(path, payloadStr, null)
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }
}
