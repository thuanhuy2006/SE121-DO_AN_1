package com.example.mobile_app.data

data class AiDiagnosticResult(
    val classId: Int = 0,
    val label: String = "Bình thường (Normal)",
    val confidence: Float = 0.0f,
    val latencyMs: Long = 0L,
    val isNormal: Boolean = true
)

data class LiveEcgPacket(
    val timestamp: Long = System.currentTimeMillis(),
    val bpm: Int = 0,
    val accuracy: Int = 0,
    val isMeasuring: Boolean = false,
    val isSimulated: Boolean = false,
    val isWatchConnected: Boolean = false,
    val connectedDeviceName: String? = null,
    val statusMessage: String = "Đang chờ kết nối Galaxy Watch 7...",
    val aiResult: AiDiagnosticResult = AiDiagnosticResult(),
    val waveform: List<Float> = List(187) { 0.5f }
)

data class ArrhythmiaEvent(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String = "14:32:10",
    val classId: Int = 2,
    val label: String = "Ngoại tâm thu thất (PVC)",
    val confidence: Float = 94.5f,
    val bpm: Int = 88,
    val waveformSnippet: List<Float> = emptyList()
)

data class DailyHeartSummary(
    val minBpm: Int = 58,
    val avgBpm: Int = 74,
    val maxBpm: Int = 126,
    val normalCount: Int = 72450,
    val pvcCount: Int = 184,
    val svebCount: Int = 92,
    val fusionCount: Int = 31,
    val unknownCount: Int = 15,
    val hrvRmssdMs: Int = 46,
    val hourlyBpmTrend: List<Pair<String, Int>> = listOf(
        "00h" to 62, "02h" to 58, "04h" to 60, "06h" to 68,
        "08h" to 82, "10h" to 76, "12h" to 79, "14h" to 85,
        "16h" to 78, "18h" to 92, "20h" to 75, "22h" to 67
    )
)

enum class ConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

data class DiscoveredWatchDevice(
    val id: String,
    val name: String,
    val isBonded: Boolean = true,
    val isWearOsNode: Boolean = true,
    val isConnected: Boolean = false
)
