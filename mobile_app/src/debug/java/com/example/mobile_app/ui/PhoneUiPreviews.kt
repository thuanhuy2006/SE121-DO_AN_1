package com.example.mobile_app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.example.mobile_app.data.AbnormalBeatMarker
import com.example.mobile_app.data.DiscoveredWatchDevice
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.EcgSessionRecord
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.data.ModelTransferState
import com.example.mobile_app.ui.screens.AdvancedCard
import com.example.mobile_app.ui.screens.BeatInspectorScreen
import com.example.mobile_app.ui.screens.DevicePairingSheet
import com.example.mobile_app.ui.screens.HistoryAnalyticsScreen
import com.example.mobile_app.ui.screens.LiveMonitorScreen
import com.example.mobile_app.ui.screens.ModelManagementSheet
import com.example.mobile_app.ui.screens.ReportsAndSettingsScreen
import com.example.mobile_app.ui.theme.DoAn1Theme
import kotlin.math.exp

/**
 * Xem trước từng màn hình với phiên đo dựng sẵn, chỉ có trong bản debug và không nằm trong luồng của app. Mở trên máy:
 * adb shell am start -n com.example.doan1/androidx.compose.ui.tooling.PreviewActivity
 *   --es composable com.example.mobile_app.ui.PhoneUiPreviewsKt.HomePreview
 */
private const val RATE = 120

/** Sóng vẽ bằng công thức (hai đỉnh Gauss mỗi nhịp), không phải dữ liệu đo */
private val drawnWave = List(30 * RATE) { i ->
    val x = (i % 100) / 100f
    fun bump(at: Float, width: Float) = exp(-((x - at) / width) * ((x - at) / width))
    0.9f * bump(0.4f, 0.02f) + 0.2f * bump(0.68f, 0.06f)
}
private val normal = EcgSessionRecord(
    id = "a", timeFormatted = "10:42:11", dateFormatted = "22/12/2026", totalBeats = 36, avgBpm = 72, aamiClass = "N",
    diagnosisLabel = "Nhịp xoang bình thường", isNormal = true, confidence = 97f, classDistribution = mapOf("N" to 36), afibValid = true,
    afibProbability = 0.04f, sqiScore = 92, rmssdMs = 34, sdnnMs = 41, stressLevel = "Thấp", stressScore = 28,
    fullWaveform = drawnWave, waveformSampleRateHz = RATE, isWaveformInMillivolts = true
)
private val ventricular = normal.copy(
    id = "b", timeFormatted = "09:15:02", avgBpm = 84, aamiClass = "V", isNormal = false, isLowConfidence = true, afibValid = false,
    classDistribution = mapOf("N" to 30, "V" to 4),
    abnormalBeats = listOf(140, 740, 1540, 2640).map { AbnormalBeatMarker(peakSampleIndex = it, aamiClass = "V") }
)
private val poor = normal.copy(
    id = "c", timeFormatted = "08:03:40", aamiClass = "I", isNormal = false, isPoorSignal = true, diagnosisLabel = "Tín hiệu kém",
    resultAdvice = "Tựa cẳng tay lên bàn, đặt ngón tay nhẹ và giữ nguyên lực chạm trên nút Home. " +
        "Siết dây vừa khít, lau khô tay và mặt sau đồng hồ, rồi đo lại."
)
private val afib = normal.copy(id = "d", avgBpm = 108, aamiClass = "AF", isAfib = true, isNormal = false, afibProbability = 0.91f)
private val quick = normal.copy(id = "e", activeModelId = "quick_heart_rate", aamiClass = "HR", avgBpm = 66, fullWaveform = emptyList())

@Preview @Composable fun HomePreview() = DoAn1Theme { LiveMonitorScreen(listOf(normal, ventricular, poor, afib)) }
@Preview @Composable fun HomePoorPreview() = DoAn1Theme { LiveMonitorScreen(listOf(poor, normal)) }
@Preview @Composable fun HomeEmptyPreview() = DoAn1Theme { LiveMonitorScreen() }
@Preview @Composable fun HistoryPreview() = DoAn1Theme { HistoryAnalyticsScreen(listOf(normal, ventricular, poor, afib, quick)) }
@Preview @Composable fun ReportNormalPreview() = DoAn1Theme { BeatInspectorScreen(normal, onDismiss = {}) }
@Preview @Composable fun ReportAlertPreview() = DoAn1Theme { BeatInspectorScreen(ventricular, onDismiss = {}) }
@Preview @Composable fun SettingsPreview() = DoAn1Theme {
    ReportsAndSettingsScreen(
        packet = LiveEcgPacket(isWatchConnected = true), connectionState = ConnectionState.CONNECTED, onOpenBluetoothConfig = {},
        onOpenModelManagement = {}, onSyncNow = {}, onClearSessionHistory = {}
    )
}
@Preview @Composable fun AdvancedPreview() = DoAn1Theme {
    AdvancedCard(
        isConnected = true, activeModelName = "ECG 1D-CNN", connectionLogs = emptyList(), onOpenModelManagement = {}, onSendPingTest = {},
        startsExpanded = true
    )
}
@Preview @Composable fun HomeLightPreview() = DoAn1Theme(darkTheme = false) { LiveMonitorScreen(listOf(normal, ventricular, poor, afib)) }
@Preview @Composable fun PairingPreview() = DoAn1Theme {
    DevicePairingSheet(
        isOpen = true, onDismiss = {}, isBluetoothOn = true, connectionState = ConnectionState.CONNECTED,
        discoveredDevices = listOf(DiscoveredWatchDevice(id = "1", name = "Galaxy Watch7", isConnected = true)),
        onToggleBluetooth = {}, onScanDevices = {}, onConnectDevice = {}, onDisconnectDevice = {}
    )
}
@Preview @Composable fun ModelPreview() = DoAn1Theme {
    ModelManagementSheet(
        isOpen = true, onDismiss = {}, activeModelId = "ecg_1d_cnn", activeModelName = "", transferState = ModelTransferState.Idle,
        isConnected = true, onDeployModel = {}, onResetDefault = {}, onClearTransferState = {}
    )
}
