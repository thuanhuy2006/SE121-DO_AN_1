package com.example.doan1.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.compose.ui.tooling.preview.WearPreviewDevices
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.presentation.theme.*
import com.example.doan1.sensor.HeartRateSensorManager

class MainActivity : ComponentActivity() {
    private lateinit var sensorManager: HeartRateSensorManager

    private val testReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (!::sensorManager.isInitialized || intent == null) return
            if (intent.hasExtra("mock_completed")) {
                val isNormal = intent.getBooleanExtra("is_normal", true)
                val bpm = intent.getIntExtra("bpm", 72)
                sensorManager.mockCompleteSession(isNormal, bpm)
                return
            }
            if (intent.hasExtra("mock_flatline")) {
                sensorManager.mockTriggerFlatlineGuide()
                return
            }
            val enable = intent.getBooleanExtra("enable", true)
            sensorManager.startListening(forceSimulation = enable)
        }
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (::sensorManager.isInitialized) {
            sensorManager.onResume()
        }
    }

    private fun requestRequiredWatchPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.BODY_SENSORS)
        }
        val samsungHealthDataPerm = "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA"
        if (ContextCompat.checkSelfPermission(this, samsungHealthDataPerm) != PackageManager.PERMISSION_GRANTED) {
            needed.add(samsungHealthDataPerm)
        }
        val readHeartRatePerm = "android.permission.health.READ_HEART_RATE"
        if (ContextCompat.checkSelfPermission(this, readHeartRatePerm) != PackageManager.PERMISSION_GRANTED) {
            needed.add(readHeartRatePerm)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            try {
                runtimePermissionLauncher.launch(needed.toTypedArray())
            } catch (_: Exception) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = HeartRateSensorManager(applicationContext)
        requestRequiredWatchPermissionsIfNeeded()

        onBackPressedDispatcher.addCallback(this) {
            if (::sensorManager.isInitialized) {
                if (sensorManager.heartRateData.value.isDevModeRequired) {
                    sensorManager.dismissDevModeGuide()
                    return@addCallback
                }
                if (sensorManager.heartRateData.value.isPoorFitOrFlatline) {
                    sensorManager.dismissFitGuide()
                    return@addCallback
                }
                if (sensorManager.heartRateData.value.isSessionCompleted) {
                    sensorManager.dismissSessionResult()
                    return@addCallback
                }
            }
            finish()
        }

        try {
            val testFilter = android.content.IntentFilter("com.example.doan1.ACTION_TEST_SIMULATION")
            ContextCompat.registerReceiver(
                this,
                testReceiver,
                testFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
        } catch (_: Exception) {}

        setContent {
            DoAn1Theme {
                HeartRateApp(sensorManager)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::sensorManager.isInitialized) {
            sensorManager.onResume()
        }
    }

    override fun onPause() {
        super.onPause()
        if (::sensorManager.isInitialized) {
            sensorManager.onPause()
        }
    }

    override fun onStop() {
        super.onStop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.keepScreenOn = false
        if (::sensorManager.isInitialized) {
            sensorManager.onStop()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (::sensorManager.isInitialized) {
                if (sensorManager.heartRateData.value.isDevModeRequired) {
                    sensorManager.dismissDevModeGuide()
                    return true
                }
                if (sensorManager.heartRateData.value.isPoorFitOrFlatline) {
                    sensorManager.dismissFitGuide()
                    return true
                }
                if (sensorManager.heartRateData.value.isSessionCompleted) {
                    sensorManager.dismissSessionResult()
                    return true
                }
            }
            finish()
            return true
        }
        // Hỗ trợ phím vật lý phía trên của Galaxy Watch (Stem keys / Hardware button)
        when (keyCode) {
            KeyEvent.KEYCODE_STEM_1,
            KeyEvent.KEYCODE_STEM_PRIMARY,
            KeyEvent.KEYCODE_STEM_2,
            KeyEvent.KEYCODE_STEM_3,
            KeyEvent.KEYCODE_NAVIGATE_NEXT,
            KeyEvent.KEYCODE_BUTTON_1 -> {
                sensorManager.restartSession()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try {
            unregisterReceiver(testReceiver)
        } catch (_: Exception) {}
        if (::sensorManager.isInitialized) {
            sensorManager.release()
        }
    }
}

@Composable
fun HeartRateApp(sensorManager: HeartRateSensorManager? = null) {
    val context = LocalContext.current
    val currentSensorManager = remember(sensorManager) {
        sensorManager ?: HeartRateSensorManager(context.applicationContext)
    }
    val heartRateData by currentSensorManager.heartRateData.collectAsState()
    val waveformPoints by currentSensorManager.waveformPoints.collectAsState()
    val classificationResult by currentSensorManager.classificationResult.collectAsState()

    // Chỉ giữ sáng màn hình AMOLED khi đang chạm đo thực tế hoặc đang trong phiên đo 30s,
    // tự động nhả Wakelock màn hình khi chờ hoặc đã xem kết quả để chống nóng máy & tụt pin
    val keepAwake = !heartRateData.isPoorFitOrFlatline
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.LaunchedEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        (context as? android.app.Activity)?.window?.let { win ->
            if (keepAwake) {
                win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Chỉ khởi động riêng khi chạy trong Preview (sensorManager == null); khi chạy thật đã có lifecycle onResume quản lý
    DisposableEffect(sensorManager) {
        if (sensorManager == null) {
            currentSensorManager.startListening()
        }
        onDispose {
            if (sensorManager == null) {
                currentSensorManager.release()
            }
        }
    }

    AppScaffold {
        when {
            heartRateData.isDevModeRequired -> {
                SamsungDevModeGuideScreen(
                    onDismiss = { currentSensorManager.dismissDevModeGuide() }
                )
            }
            heartRateData.isPoorFitOrFlatline -> {
                FlatlineFitGuideScreen(
                    onDismiss = { currentSensorManager.dismissFitGuide() },
                    onStartSimulation = { currentSensorManager.startSimulation() }
                )
            }
            heartRateData.isSessionCompleted -> {
                EcgSessionResultScreen(
                    result = classificationResult,
                    heartRateData = heartRateData,
                    onSymptomsChanged = { symptoms ->
                        currentSensorManager.updateSessionSymptoms(symptoms)
                    },
                    onDismiss = { currentSensorManager.dismissSessionResult() }
                )
            }
            else -> {
                // Luôn hiển thị màn hình ECG – chạm ngón tay vào phím trên là bắt đầu đo
                SamsungEcgMeasuringScreen(
                    heartRateData = heartRateData,
                    waveformPoints = waveformPoints,
                    classificationResult = classificationResult,
                    onStartMeasure = { currentSensorManager.startFreshMeasurementSession() }
                )
            }
        }
    }
}

@Composable
fun SamsungDevModeGuideScreen(
    onDismiss: () -> Unit
) {
    val scrollState = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = "⚙️", fontSize = 20.sp)
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "Bật Developer Mode",
                color = WarningOrange,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "1. Cài đặt đồng hồ ➔ Ứng dụng\n2. Mở Samsung Health Sensor Service\n3. Chạm 10 lần vào Phiên bản (Version)\n4. Bật Developer mode & cấp quyền",
                color = Color(0xFFD0D6E2),
                fontSize = 9.sp,
                textAlign = TextAlign.Start,
                lineHeight = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1E2638))
                    .padding(8.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = VitalCyan,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(34.dp)
            ) {
                Text(
                    text = "ĐÃ BẬT • THỬ LẠI",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    }
}

@Composable
fun FlatlineFitGuideScreen(
    onDismiss: () -> Unit,
    onStartSimulation: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(top = 22.dp, bottom = 12.dp, start = 14.dp, end = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 1. Tiêu đề cảnh báo (đặt dưới vạch đồng hồ hệ thống)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(WarningOrange.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("!", color = WarningOrange, fontSize = 9.5.sp, fontWeight = FontWeight.Black)
                }
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "Không có tín hiệu đo",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. Hai thẻ minh họa trực quan 2 cột ngang One UI
            Row(
                modifier = Modifier.fillMaxWidth(0.92f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Ô 1: Thoa nước
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSurface)
                        .border(1.dp, VitalCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(VitalCyan.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("💧", fontSize = 12.sp)
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Làm ẩm da",
                            color = VitalCyan,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "ngón & cổ tay",
                            color = TextMuted,
                            fontSize = 7.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Ô 2: Lùi đồng hồ
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSurface)
                        .border(1.dp, WarningOrange.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(WarningOrange.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("⌚↑", fontSize = 11.5.sp)
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Lùi đồng hồ",
                            color = WarningOrange,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "cách khớp 1cm",
                            color = TextMuted,
                            fontSize = 7.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 3. Ghi chú phụ siêu ngắn gọn
            Text(
                text = "👆 Đặt nhẹ ngón trỏ lên phím, không ấn",
                color = TextMuted,
                fontSize = 7.5.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(5.dp))

            // 4. Nút Thử Lại
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFFA5A32),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(28.dp)
            ) {
                Text(
                    text = "THỬ LẠI",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            // 5. Chế độ mô phỏng
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        onDismiss()
                        onStartSimulation()
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Mô phỏng ❯",
                    color = TextMuted.copy(alpha = 0.8f),
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun SamsungEcgMeasuringScreen(
    heartRateData: com.example.doan1.sensor.HeartRateData,
    waveformPoints: List<Float>,
    classificationResult: EcgClassificationResult,
    onStartMeasure: () -> Unit = {}
) {
    val progress = (heartRateData.sessionElapsedSeconds / 30f).coerceIn(0f, 1f)
    val isContact = heartRateData.isEcgLeadContact || heartRateData.isSimulated

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        // Arc tiến trình 30 giây (chạy sát mép màn hình)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidthPx = 4.2.dp.toPx()
            val diameter = size.minDimension - strokeWidthPx - 3.dp.toPx()
            val radius = diameter / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(diameter, diameter)

            drawArc(
                color = Color(0xFF1E2638),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
            )

            if (progress > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color(0xFFFA5A32), Color(0xFFFF8A65), Color(0xFFFA5A32)),
                        center = center
                    ),
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                )
            }
        }

        // Header phía trên: Đếm giây hoặc BPM hoặc thông báo trạng thái
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (heartRateData.isSessionActive && heartRateData.sessionElapsedSeconds > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${30 - heartRateData.sessionElapsedSeconds}s",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black
                    )
                    if (heartRateData.bpm > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "•  ${heartRateData.bpm} BPM",
                            color = Color(0xFFFA5A32),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Text(
                    text = if (isContact) "Đang giữ tiếp xúc..." else "Chạm nhẹ phím trên",
                    color = if (isContact) VitalCyan else TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // ECG canvas chiếm phần trung tâm màn hình (chạm để bắt đầu đo nếu chưa đo)
        val isAbnormal = !classificationResult.isNormal && heartRateData.isMeasuring
        RealtimeEcgCanvas(
            points = waveformPoints,
            isAbnormal = isAbnormal,
            isMeasuring = true,
            isOffBody = heartRateData.isOffBody,
            isLeadContact = heartRateData.isEcgLeadContact,
            isSimulated = heartRateData.isSimulated,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .height(90.dp)
                .clickable {
                    if (!heartRateData.isSessionActive) {
                        onStartMeasure()
                    }
                }
        )
    }
}

/**
 * Màn hình kết quả tối giản theo phong cách app sức khỏe mặc định (Samsung Health ECG):
 * biểu tượng trạng thái → kết luận → nhịp tim TB → lưu ý tham khảo → 1 nút ĐO LẠI.
 * Chi tiết kỹ thuật (xác suất 5 lớp AAMI, SQI, latency, HRV, QRS mẫu) được đồng bộ
 * tự động sang ứng dụng điện thoại qua Wearable Data Layer để xem chi tiết.
 */
@Composable
fun EcgSessionResultScreen(
    result: EcgClassificationResult,
    heartRateData: com.example.doan1.sensor.HeartRateData,
    onSymptomsChanged: (List<String>) -> Unit = {},
    onDismiss: () -> Unit
) {
    val scrollState = rememberScrollState()
    val isInconclusive = result.aamiClass == "I" || result.label.contains("Không thể kết luận")
    val isNormal = result.isNormal && !isInconclusive

    val statusColor = when {
        isInconclusive -> WarningOrange
        isNormal -> HealthyGreen
        else -> AlertRed
    }

    // Hiển thị trực diện tên chẩn đoán súc tích (Nhịp xoang bình thường / Ngoại tâm thu thất / ...)
    val displayTitle = when {
        isInconclusive -> "Không thể kết luận"
        result.aamiClass == "AF" || result.label.contains("rung nhĩ", ignoreCase = true) -> "Nghi ngờ Rung nhĩ"
        result.aamiClass == "V" || result.label.contains("ngoại tâm thu thất", ignoreCase = true) || result.label.contains("sớm thất", ignoreCase = true) -> "Ngoại tâm thu thất"
        result.aamiClass == "S" || result.label.contains("ngoại tâm thu trên thất", ignoreCase = true) || result.label.contains("sớm trên thất", ignoreCase = true) -> "Ngoại tâm thu trên thất"
        result.aamiClass == "F" || result.label.contains("hợp nhất", ignoreCase = true) -> "Nhịp hợp nhất"
        result.label.contains("chậm", ignoreCase = true) -> "Nhịp tim chậm"
        result.label.contains("nhanh", ignoreCase = true) -> "Nhịp tim nhanh"
        isNormal -> "Nhịp xoang bình thường"
        else -> result.label
            .replace(Regex("\\s*\\([^)]*\\)"), "")
            .trim()
            .ifBlank { "Nhịp xoang bình thường" }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 14.dp, top = 38.dp, end = 14.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            // 1. Biểu tượng trạng thái
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isInconclusive) "!" else "♥",
                    color = statusColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 2. Kết luận chính (Gọn gàng, không ghi chú nhóm N hay Tham khảo)
            Text(
                text = displayTitle,
                color = Color.White,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp,
                maxLines = 2
            )

            Spacer(modifier = Modifier.height(4.dp))

            // 3. Số BPM ở bên dưới
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (heartRateData.bpm > 0) "${heartRateData.bpm}" else "--",
                    color = statusColor,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "BPM",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            // 3.5. Chỉ số Rung nhĩ (AFib) ở dưới BPM
            val afib = heartRateData.afibResult
            val isAfibDetected = !isInconclusive && ((afib != null && afib.isValid && afib.isAfib) || result.aamiClass == "AF")
            val afibColor = when {
                isInconclusive -> WarningOrange
                isAfibDetected -> AlertRed
                else -> HealthyGreen
            }
            val afibText = when {
                isInconclusive -> "Rung nhĩ: Không xác định"
                isAfibDetected -> "⚠️ Nghi ngờ Rung nhĩ"
                else -> "✓ Rung nhĩ: Âm tính"
            }

            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(afibColor.copy(alpha = 0.18f))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = afibText,
                    color = afibColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 4. Ghi nhận triệu chứng sau đo (Symptom Logging)
            Text(
                text = "Triệu chứng lúc này:",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            SymptomSelectorSection(
                onSymptomsChanged = onSymptomsChanged
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 5. Nút Đo lại
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2C3240),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(36.dp)
            ) {
                Text(
                    text = "Đo lại",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun RealtimeEcgCanvas(
    points: List<Float>,
    isAbnormal: Boolean,
    isMeasuring: Boolean,
    isOffBody: Boolean = false,
    isLeadContact: Boolean = false,
    isSimulated: Boolean = false,
    modifier: Modifier = Modifier
) {
    val flatBaseline = remember { List(360) { 0.5f } }
    val wavePath = remember { Path() }
    val areaPath = remember { Path() }

    val safePoints = if ((isOffBody && !isSimulated) || !isMeasuring || points.isEmpty()) {
        flatBaseline
    } else {
        points
    }

    val themeColor = when {
        isOffBody && !isSimulated -> TextMuted
        !isSimulated && !isLeadContact -> WarningOrange.copy(alpha = 0.6f)
        isAbnormal -> AlertRed
        else -> Color(0xFFFA5A32) // Màu cam san hô đặc trưng của Samsung Health ECG
    }

    Box(
        modifier = modifier
            .background(Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp)) {
            val width = size.width
            val height = size.height

            // 1. Lưới y tế phụ và chính
            val minorRows = 15
            val minorCols = 20
            for (i in 1 until minorRows) {
                val y = height * (i.toFloat() / minorRows)
                drawLine(color = MinorGridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 0.5f)
            }
            for (i in 1 until minorCols) {
                val x = width * (i.toFloat() / minorCols)
                drawLine(color = MinorGridColor, start = Offset(x, 0f), end = Offset(x, height), strokeWidth = 0.5f)
            }

            val majorRows = 3
            val majorCols = 5
            for (i in 1 until majorRows) {
                val y = height * (i.toFloat() / majorRows)
                drawLine(color = MedicalGridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
            }
            for (i in 1 until majorCols) {
                val x = width * (i.toFloat() / majorCols)
                drawLine(color = MedicalGridColor, start = Offset(x, 0f), end = Offset(x, height), strokeWidth = 1f)
            }

            if (safePoints.size < 2) return@Canvas

            val stepX = width / (safePoints.size - 1).coerceAtLeast(1)
            wavePath.rewind()
            areaPath.rewind()

            safePoints.forEachIndexed { index, value ->
                val x = index * stepX
                val y = height * (1f - value)
                if (index == 0) {
                    wavePath.moveTo(x, y)
                    areaPath.moveTo(x, height)
                    areaPath.lineTo(x, y)
                } else {
                    wavePath.lineTo(x, y)
                    areaPath.lineTo(x, y)
                }
            }

            val lastX = (safePoints.size - 1) * stepX
            val lastY = height * (1f - (safePoints.lastOrNull() ?: 0.5f))
            areaPath.lineTo(lastX, height)
            areaPath.close()

            // 3. Đổ bóng diện tích Gradient
            drawPath(
                path = areaPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        themeColor.copy(alpha = if (isAbnormal) 0.28f else 0.18f),
                        themeColor.copy(alpha = 0.04f),
                        Color.Transparent
                    ),
                    startY = height * 0.1f,
                    endY = height
                )
            )

            // 4. Đường sóng chính
            drawPath(
                path = wavePath,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        themeColor.copy(alpha = 0.2f),
                        themeColor.copy(alpha = 0.7f),
                        themeColor
                    )
                ),
                style = Stroke(
                    width = 2.4f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // 5. Con trỏ quét phát sáng ở đầu sóng
            if (isMeasuring && !isOffBody && (isSimulated || isLeadContact)) {
                drawCircle(
                    color = themeColor.copy(alpha = 0.35f),
                    radius = 7.0f,
                    center = Offset(lastX, lastY)
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.8f,
                    center = Offset(lastX, lastY)
                )
            }
        }
    }
}

@WearPreviewDevices
@Composable
fun HeartRatePreview() {
    DoAn1Theme {
        HeartRateApp()
    }
}


@Composable
fun SymptomSelectorSection(
    onSymptomsChanged: (List<String>) -> Unit
) {
    var selectedSymptoms by remember { mutableStateOf(setOf<String>()) }

    fun toggleSymptom(symptom: String) {
        val updated = selectedSymptoms.toMutableSet()
        if (symptom == "Không có triệu chứng") {
            if (updated.contains(symptom)) {
                updated.remove(symptom)
            } else {
                updated.clear()
                updated.add(symptom)
            }
        } else {
            updated.remove("Không có triệu chứng")
            if (updated.contains(symptom)) {
                updated.remove(symptom)
            } else {
                updated.add(symptom)
            }
        }
        selectedSymptoms = updated
        onSymptomsChanged(updated.toList())
    }

    Column(
        modifier = Modifier.fillMaxWidth(0.92f),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Hàng 1: Không có triệu chứng (full width nổi bật)
        SymptomChipItem(
            text = "Không có triệu chứng",
            isSelected = selectedSymptoms.contains("Không có triệu chứng"),
            onClick = { toggleSymptom("Không có triệu chứng") },
            modifier = Modifier.fillMaxWidth()
        )

        // Hàng 2: 2 cột bằng nhau (Hồi hộp & Tức ngực)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            SymptomChipItem(
                text = "Hồi hộp",
                isSelected = selectedSymptoms.contains("Hồi hộp") || selectedSymptoms.contains("Đánh trống ngực"),
                onClick = { toggleSymptom("Hồi hộp") },
                modifier = Modifier.weight(1f)
            )
            SymptomChipItem(
                text = "Tức ngực",
                isSelected = selectedSymptoms.contains("Tức ngực"),
                onClick = { toggleSymptom("Tức ngực") },
                modifier = Modifier.weight(1f)
            )
        }

        // Hàng 3: 2 cột bằng nhau (Khó thở & Chóng mặt)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            SymptomChipItem(
                text = "Khó thở",
                isSelected = selectedSymptoms.contains("Khó thở"),
                onClick = { toggleSymptom("Khó thở") },
                modifier = Modifier.weight(1f)
            )
            SymptomChipItem(
                text = "Chóng mặt",
                isSelected = selectedSymptoms.contains("Chóng mặt"),
                onClick = { toggleSymptom("Chóng mặt") },
                modifier = Modifier.weight(1f)
            )
        }

        // Hàng 4: Mệt mỏi (full width cân đối)
        SymptomChipItem(
            text = "Mệt mỏi",
            isSelected = selectedSymptoms.contains("Mệt mỏi"),
            onClick = { toggleSymptom("Mệt mỏi") },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SymptomChipItem(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isSelected) VitalCyan else Color(0xFF1E2638)
    val textColor = if (isSelected) Color.Black else Color(0xFFD0D6E2)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            softWrap = true
        )
    }
}