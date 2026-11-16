package com.example.mobile_app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.mobile_app.MainActivity
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.EcgStorageManager
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

object EcgWearableListenerNotificationHelper {
    const val CHANNEL_ID = "ecg_reports_channel"
    const val NOTIFICATION_ID_BASE = 1001

    fun formatNotificationText(session: EcgSessionRecord): String {
        val cleanLabel = session.diagnosisLabel
            .replace(Regex("\\s*\\((N - )?Tham khảo\\)"), "")
            .trim()
        val bpmStr = if (session.avgBpm > 0) "${session.avgBpm} bpm" else "-- bpm"
        val afibAlert = if (session.isAfib) " • ⚠️ Nghi ngờ Rung nhĩ" else ""
        val sympAlert = if (session.symptoms.isNotEmpty()) " • [${session.symptoms.joinToString(", ")}]" else ""

        return "$cleanLabel • $bpmStr$afibAlert$sympAlert"
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Báo cáo Điện tâm đồ ECG"
            val descriptionText = "Nhận thông báo khi Galaxy Watch 7 hoàn thành phiên đo điện tâm đồ 30 giây."
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
            }
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun sendEcgReportNotification(context: Context, session: EcgSessionRecord) {
        try {
            createNotificationChannel(context)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("extra_session_id", session.id)
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                session.timestamp.toInt(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notificationText = formatNotificationText(session)
            val subtext = "Chỉ số điện tâm đồ Lead I"

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Galaxy Watch 7: Báo cáo ECG mới")
                .setContentText(notificationText)
                .setSubText(subtext)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$notificationText\nKết quả đo 30s đã được đồng bộ và lưu trữ an toàn. Chạm để xem dải sóng và phân tích chi tiết.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            val notificationManager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                val notifId = (NOTIFICATION_ID_BASE + (session.timestamp % 1000).toInt())
                notificationManager.notify(notifId, builder.build())
            }
        } catch (e: Exception) {
            Log.w("EcgBackgroundService", "Không thể gửi Notification: ${e.message}")
        }
    }
}

class EcgWearableListenerService : WearableListenerService() {

    private val TAG = "EcgBackgroundService"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var storageManager: EcgStorageManager

    override fun onCreate() {
        super.onCreate()
        storageManager = EcgStorageManager(applicationContext)
        EcgWearableListenerNotificationHelper.createNotificationChannel(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            for (event in dataEvents) {
                if (event.type == DataEvent.TYPE_CHANGED) {
                    val item = event.dataItem
                    val path = item.uri.path ?: continue
                    if (path == "/ecg_session_report" || path.startsWith("/ecg_session_report/")) {
                        val dataMap = DataMapItem.fromDataItem(item).dataMap
                        val sessionJsonStr = dataMap.getString("session_json", "")
                        if (sessionJsonStr.isNotBlank()) {
                            processAndStoreSessionJson(sessionJsonStr, null)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lỗi xử lý onDataChanged background: ${e.message}")
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        val path = event.path
        if (path == "/ecg_session_completed") {
            try {
                val jsonStr = String(event.data, Charsets.UTF_8)
                if (jsonStr.isNotBlank()) {
                    processAndStoreSessionJson(jsonStr, event.sourceNodeId)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi xử lý onMessageReceived background: ${e.message}")
            }
        } else if (path == "/update_symptoms") {
            try {
                val jsonStr = String(event.data, Charsets.UTF_8)
                if (jsonStr.isNotBlank()) {
                    val json = JSONObject(jsonStr)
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
                        scope.launch {
                            val currentList = storageManager.loadSessions().map { session ->
                                if (session.id == sessionId) session.copy(symptoms = newSymptoms) else session
                            }
                            storageManager.saveSessions(currentList)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi cập nhật symptoms background: ${e.message}")
            }
        }
    }

    private fun processAndStoreSessionJson(jsonStr: String, sourceNodeId: String?) {
        scope.launch {
            try {
                val json = JSONObject(jsonStr)
                val sessionRecord = EcgStorageManager.parseWatchSessionPacket(json)

                // Chống trùng lặp với danh sách đã lưu
                val existingSessions = storageManager.loadSessions()
                val isDuplicate = existingSessions.any { kotlin.math.abs(it.timestamp - sessionRecord.timestamp) < 2000L }
                if (isDuplicate) {
                    sendAckToWatch(sessionRecord.id, sourceNodeId)
                    return@launch
                }

                val updatedSessions = (listOf(sessionRecord) + existingSessions)
                    .sortedByDescending { it.timestamp }
                    .take(100)
                storageManager.saveSessions(updatedSessions)

                if (!sessionRecord.isNormal && sessionRecord.aamiClass != "I") {
                    val newEvent = ArrhythmiaEvent(
                        timeFormatted = "${sessionRecord.timeFormatted} (${sessionRecord.dateFormatted})",
                        classId = json.optInt("classId", 2),
                        label = sessionRecord.diagnosisLabel,
                        confidence = sessionRecord.confidence,
                        bpm = sessionRecord.avgBpm,
                        waveformSnippet = sessionRecord.sampleWaveformSnippet
                    )
                    val existingEvents = storageManager.loadArrhythmiaEvents()
                    val updatedEvents = (listOf(newEvent) + existingEvents).take(50)
                    storageManager.saveArrhythmiaEvents(updatedEvents)
                }

                sendAckToWatch(sessionRecord.id, sourceNodeId)

                EcgWearableListenerNotificationHelper.sendEcgReportNotification(
                    applicationContext,
                    sessionRecord
                )

                Log.i(TAG, "Đã lưu background phiên đo ${sessionRecord.id} và bắn Notification thành công.")
            } catch (e: Exception) {
                Log.e(TAG, "Lỗi phân tích và lưu phiên background: ${e.message}", e)
            }
        }
    }

    private fun sendAckToWatch(sessionId: String, sourceNodeId: String?) {
        try {
            val ackObj = JSONObject().apply {
                put("path", "/session_ack")
                put("sessionId", sessionId)
                put("status", "STORED_OK")
                put("timestamp", System.currentTimeMillis())
            }
            val payload = ackObj.toString().toByteArray(Charsets.UTF_8)
            val messageClient = Wearable.getMessageClient(applicationContext)

            if (sourceNodeId != null) {
                messageClient.sendMessage(sourceNodeId, "/session_ack", payload)
            } else {
                Wearable.getNodeClient(applicationContext).connectedNodes.addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        messageClient.sendMessage(node.id, "/session_ack", payload)
                    }
                }
            }
        } catch (_: Exception) {}
    }
}
