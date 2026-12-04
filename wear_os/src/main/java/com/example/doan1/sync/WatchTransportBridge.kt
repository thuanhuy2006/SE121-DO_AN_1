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

    private var wifiUdpJob: Job? = null
    private var wifiTcpServerJob: Job? = null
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
    private val offlineLock = Any()

    // P2-6: mỗi phiên chờ đồng bộ là một file riêng thay vì StringSet trong SharedPreferences
    // (StringSet nạp toàn bộ ~10 x 40 KB vào RAM mỗi lần và ghi lại cả khối khi đổi 1 phiên)
    private val maxPendingSessions = 10
    private val pendingDir: File by lazy {
        File(context.filesDir, "pending_sessions").apply { if (!exists()) mkdirs() }
    }
    @Volatile
    private var legacyPrefsMigrated = false

    private fun pendingFileNameFor(sessionJson: String): String? {
        return try {
            val obj = JSONObject(sessionJson)
            val ts = obj.optLong("timestamp", 0L)
            val id = obj.optString("id", "").ifBlank { if (ts > 0L) "session_$ts" else "" }
            if (id.isBlank()) null else id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
        } catch (_: Exception) {
            null
        }
    }

    /** Gọi trong synchronized(offlineLock). Chuyển hàng đợi cũ (StringSet) sang file, chỉ chạy một lần. */
    private fun migrateLegacyPendingLocked() {
        if (legacyPrefsMigrated) return
        legacyPrefsMigrated = true
        try {
            val legacy = offlinePrefs.getStringSet("pending_sessions", null) ?: return
            for (json in legacy) {
                val name = pendingFileNameFor(json) ?: continue
                File(pendingDir, name).writeText(json, Charsets.UTF_8)
            }
            offlinePrefs.edit().remove("pending_sessions").apply()
            Log.i(tag, "Đã chuyển ${legacy.size} phiên chờ từ SharedPreferences sang file")
        } catch (e: Exception) {
            Log.w(tag, "Lỗi chuyển hàng đợi offline cũ: ${e.message}")
        }
    }

    /** Gọi trong synchronized(offlineLock). Trả các file phiên chờ, cũ nhất trước. */
    private fun pendingFilesLocked(): List<File> {
        migrateLegacyPendingLocked()
        val files = pendingDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.sortedBy { it.lastModified() }
    }

    private fun readPendingSessionsSnapshot(): List<String> = synchronized(offlineLock) {
        pendingFilesLocked().mapNotNull { f ->
            try { f.readText(Charsets.UTF_8) } catch (_: Exception) { null }
        }
    }

    // P1-5: Phone gửi cùng một lệnh qua MessageClient, DataItem /mobile_command và bridge.
    // Bỏ lệnh trùng (cùng path + payload) trong cửa sổ ngắn để không chạy 2 lần.
    private val recentCommands = LinkedHashMap<String, Long>()
    private val commandDedupLock = Any()
    private val commandDedupWindowMs = 3_000L
    private val staleDataItemCommandMs = 15_000L

    // P1-4: chỉ flush hàng đợi offline khi vừa có kết nối lại, hoặc tối đa mỗi 60 giây
    @Volatile
    private var hadConnectedNode = false
    @Volatile
    private var lastFlushAtMs = 0L
    private val minFlushIntervalMs = 60_000L

    private fun dispatchRemoteCommand(path: String, payloadStr: String, sourceNodeId: String?) {
        val now = System.currentTimeMillis()
        val key = path + "|" + payloadStr.hashCode() + "|" + payloadStr.length
        val isDuplicate = synchronized(commandDedupLock) {
            val iter = recentCommands.entries.iterator()
            while (iter.hasNext()) {
                if (now - iter.next().value > commandDedupWindowMs) iter.remove()
            }
            val seen = recentCommands.containsKey(key)
            recentCommands[key] = now
            seen
        }
        if (isDuplicate) {
            Log.d(tag, "Bỏ qua lệnh trùng $path (đã nhận qua kênh khác)")
            return
        }
        onRemoteCommand(path, payloadStr, sourceNodeId)
    }

    fun start() {
        messageClient.addListener(this)
        dataClient.addListener(this)
        startBridgeServers()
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
                        if (sentAt > 0L && kotlin.math.abs(System.currentTimeMillis() - sentAt) > staleDataItemCommandMs) {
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
                onSyncStatusMessage("✓ Đã đồng bộ sang Mobile (Wearable Data Layer)")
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
            if (!hasPendingSessions()) {
                try {
                    dataClient.deleteDataItems(Uri.parse("wear://*/ecg_session_report"))
                } catch (_: Exception) {}
            }
        }
    }

    fun savePendingOfflineSession(sessionJson: String) {
        synchronized(offlineLock) {
            try {
                val name = pendingFileNameFor(sessionJson) ?: run {
                    Log.w(tag, "Phiên đo không có id/timestamp, không lưu được vào hàng đợi offline")
                    return
                }
                val files = pendingFilesLocked()
                // Ghi ra file tạm rồi đổi tên để không để lại file dở dang khi hết pin giữa chừng
                val target = File(pendingDir, name)
                val tmp = File(pendingDir, "$name.tmp")
                tmp.writeText(sessionJson, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(sessionJson, Charsets.UTF_8)
                    tmp.delete()
                }
                val all = files.filter { it.name != name } + target
                if (all.size > maxPendingSessions) {
                    all.take(all.size - maxPendingSessions).forEach { it.delete() }
                }
                Log.d(tag, "Đã lưu phiên đo vào bộ nhớ đệm offline Watch. Tổng: ${all.size.coerceAtMost(maxPendingSessions)} phiên chờ đồng bộ.")
            } catch (e: Exception) {
                Log.w(tag, "Lỗi lưu phiên chờ offline: ${e.message}")
            }
        }
    }

    fun removePendingOfflineSessionById(sessionId: String) {
        synchronized(offlineLock) {
            try {
                val files = pendingFilesLocked()
                var removed = 0
                for (f in files) {
                    val matches = try {
                        val obj = JSONObject(f.readText(Charsets.UTF_8))
                        obj.optString("id") == sessionId || obj.optLong("timestamp").toString() == sessionId || "session_${obj.optLong("timestamp")}" == sessionId
                    } catch (_: Exception) {
                        false
                    }
                    if (matches && f.delete()) removed++
                }
                if (removed > 0) {
                    Log.d(tag, "Đã xóa phiên đo $sessionId khỏi offline cache sau khi nhận ACK. Còn lại: ${files.size - removed}")
                }
            } catch (_: Exception) {}
        }
    }

    private fun hasPendingSessions(): Boolean = synchronized(offlineLock) { pendingFilesLocked().isNotEmpty() }

    fun flushPendingOfflineSessions() {
        lastFlushAtMs = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            try {
                val pending = readPendingSessionsSnapshot()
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

    private fun stopBridgeServers() {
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
    }

    private fun startWifiLanDataLayerServer() {
        if (!enableLanBridge) return
        if (wifiTcpServerJob?.isActive != true) {
            wifiTcpServerJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    var server: ServerSocket? = null
                    try {
                        server = ServerSocket(48952)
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
                    try { udp?.close() } catch (_: Exception) {}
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
        if (btServerJob?.isActive == true && bluetoothServerSocket != null) return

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

    private fun handleBridgeStream(inputStream: InputStream, replyWriter: (String) -> Unit) {
        try {
            val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
            replyWriter(buildStatusJson("/handshake_ack"))
            val pending = readPendingSessionsSnapshot()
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
