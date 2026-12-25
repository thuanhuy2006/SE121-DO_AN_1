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
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.ui.tooling.preview.WearPreviewDevices
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.presentation.theme.*
import com.example.doan1.sensor.HeartRateSensorManager
import com.example.doan1.sensor.MeasurementSessionRules

class MainActivity : ComponentActivity() {
    private lateinit var sensorManager: HeartRateSensorManager

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (::sensorManager.isInitialized) {
            sensorManager.onResume()
        }
    }

    private fun requestRequiredWatchPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 36) {
            val readHeartRatePerm = "android.permission.health.READ_HEART_RATE"
            if (ContextCompat.checkSelfPermission(this, readHeartRatePerm) != PackageManager.PERMISSION_GRANTED) {
                needed.add(readHeartRatePerm)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BODY_SENSORS)
            }
        }
        val samsungHealthDataPerm = "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA"
        if (ContextCompat.checkSelfPermission(this, samsungHealthDataPerm) != PackageManager.PERMISSION_GRANTED) {
            needed.add(samsungHealthDataPerm)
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
        // Hỗ trợ phím vật lý phía trên của Galaxy Watch (Stem keys / Hardware button)
        when (keyCode) {
            KeyEvent.KEYCODE_STEM_1,
            KeyEvent.KEYCODE_STEM_PRIMARY,
            KeyEvent.KEYCODE_STEM_2,
            KeyEvent.KEYCODE_STEM_3,
            KeyEvent.KEYCODE_NAVIGATE_NEXT,
            KeyEvent.KEYCODE_BUTTON_1 -> {
                if (sensorManager.heartRateData.value.isSessionActive) sensorManager.restartSession()
                else sensorManager.armMeasurement()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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

    val keepAwake = MeasurementSessionRules.keepsScreenOn(heartRateData)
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

    // Đồng hồ hệ thống chỉ hiện ở màn hình đầu: lúc đo và xem kết quả nó che mất nội dung ở mép trên
    val showsClock = !heartRateData.isDevModeRequired && !heartRateData.isPoorFitOrFlatline &&
        !heartRateData.isSessionCompleted && !heartRateData.isSessionActive && !heartRateData.isArmed &&
        !WatchDisplayRules.isAnalysing(heartRateData)

    AppScaffold(timeText = { if (showsClock) TimeText() }) {
        when {
            heartRateData.isDevModeRequired -> {
                SamsungDevModeGuideScreen(
                    onDismiss = { currentSensorManager.dismissDevModeGuide() }
                )
            }
            heartRateData.isPoorFitOrFlatline -> {
                FlatlineFitGuideScreen(
                    message = heartRateData.statusMessage,
                    onDismiss = { currentSensorManager.dismissFitGuide() }
                )
            }
            heartRateData.isSessionCompleted -> {
                EcgSessionResultScreen(
                    result = classificationResult,
                    heartRateData = heartRateData,
                    onDismiss = { currentSensorManager.dismissSessionResult() }
                )
            }
            else -> {
                SamsungEcgMeasuringScreen(
                    heartRateData = heartRateData,
                    waveformPoints = waveformPoints,
                    onStartMeasure = { currentSensorManager.armMeasurement() }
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
            Text(
                text = "Bật Developer Mode",
                color = WarningOrange,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "1. Cài đặt ➔ Ứng dụng\n2. Health Sensor Service\n3. Chạm Phiên bản 10 lần\n4. Bật Developer Mode",
                color = Color(0xFFD0D6E2),
                fontSize = 12.sp,
                textAlign = TextAlign.Start,
                lineHeight = 16.sp,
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
                    .fillMaxWidth(0.6f)
                    .height(34.dp)
            ) {
                Text(
                    text = "THỬ LẠI",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun WatchFitIllustration(
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val skinColor = Color(0xFFFF9E79)
        val watchBodyColor = Color(0xFF222630)
        val watchStrapColor = Color(0xFF8E9AAF)
        val arrowColor = Color(0xFF00E5FF)

        // 1. Cẳng tay (từ mép trái đến trước cổ tay)
        val armPath = Path().apply {
            moveTo(0f, h * 0.22f)
            lineTo(w * 0.72f, h * 0.32f)
            lineTo(w * 0.72f, h * 0.78f)
            lineTo(0f, h * 0.88f)
            close()
        }
        drawPath(armPath, color = skinColor)

        // 2. Bàn tay nắm nhẹ bên phải
        val handX = w * 0.72f
        val handW = w * 0.25f
        drawRoundRect(
            color = skinColor,
            topLeft = Offset(handX, h * 0.28f),
            size = Size(handW * 0.58f, h * 0.52f),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        )
        // 4 ngón tay nằm ngang
        for (i in 0 until 4) {
            val fingerY = h * (0.30f + i * 0.125f)
            drawRoundRect(
                color = skinColor,
                topLeft = Offset(handX + handW * 0.44f, fingerY),
                size = Size(handW * 0.54f, h * 0.10f),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
        }

        // 3. Dây đeo đồng hồ (kéo dọc quanh cẳng tay)
        val watchX = w * 0.50f
        val strapW = w * 0.10f
        drawRoundRect(
            color = watchStrapColor,
            topLeft = Offset(watchX - strapW / 2, h * 0.15f),
            size = Size(strapW, h * 0.78f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        )

        // 4. Thân mặt đồng hồ tròn
        val watchRadius = h * 0.28f
        drawCircle(
            color = watchBodyColor,
            radius = watchRadius,
            center = Offset(watchX, h * 0.52f)
        )
        drawCircle(
            color = Color(0xFF5A667A),
            radius = watchRadius,
            center = Offset(watchX, h * 0.52f),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // 5. Mũi tên xanh Cyan chỉ hướng lùi lên cẳng tay (hướng sang trái)
        val arrowStartX = watchX - watchRadius - 4.dp.toPx()
        val arrowEndX = arrowStartX - w * 0.18f
        val arrowY = h * 0.52f

        val arrowPath = Path().apply {
            moveTo(arrowStartX, arrowY - h * 0.08f)
            lineTo(arrowEndX + h * 0.10f, arrowY - h * 0.08f)
            lineTo(arrowEndX + h * 0.10f, arrowY - h * 0.16f)
            lineTo(arrowEndX, arrowY)
            lineTo(arrowEndX + h * 0.10f, arrowY + h * 0.16f)
            lineTo(arrowEndX + h * 0.10f, arrowY + h * 0.08f)
            lineTo(arrowStartX, arrowY + h * 0.08f)
            close()
        }
        drawPath(arrowPath, color = arrowColor)
    }
}

/** Báo đã dừng phiên: một hình cho biết cần sửa gì, một câu ngắn; tự về màn hình đo sau vài giây */
@Composable
fun FlatlineFitGuideScreen(
    message: String = "",
    onDismiss: () -> Unit
) {
    val showsFinger = WatchDisplayRules.noticeShowsFinger(message)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (showsFinger) {
                FingerGuideAnimation(
                    progress = rememberFingerGuideProgress(),
                    isFlipped = isWatchFlipped(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(88.dp)
                )
            } else {
                WatchFitIllustration(
                    modifier = Modifier
                        .fillMaxWidth(0.66f)
                        .height(60.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            Text(
                text = message.ifBlank { MeasurementSessionRules.LOOSE_WATCH_MESSAGE },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.85f)
            )

            Spacer(modifier = Modifier.height(10.dp))

            OkButton(onClick = onDismiss)
        }
    }
}

@Composable
private fun OkButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF3860F4),
            contentColor = Color.White
        ),
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .width(84.dp)
            .height(32.dp)
    ) {
        Text(
            text = "OK",
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Màn hình đo. Chữ chỉ còn số giây, nhịp tim và tối đa một câu nhắc ([WatchDisplayRules.measurePrompt]); trạng thái còn lại
 * thể hiện bằng hình: hoạt hình chạm nút Home lúc chờ, vòng tiến trình lúc đo, sóng đổi màu khi nhiễu.
 */
@Composable
fun SamsungEcgMeasuringScreen(
    heartRateData: com.example.doan1.sensor.HeartRateData,
    waveformPoints: List<Float>,
    onStartMeasure: () -> Unit = {}
) {
    val isQuickBpmMode = heartRateData.activeModelId == "quick_heart_rate"
    val targetSeconds = if (isQuickBpmMode) 5 else heartRateData.sessionTargetSeconds.coerceAtLeast(1)
    val progress = (heartRateData.sessionElapsedSeconds.toFloat() / targetSeconds).coerceIn(0f, 1f)
    val prompt = WatchDisplayRules.measurePrompt(heartRateData)
    val isActive = heartRateData.isSessionActive
    val isHome = !isActive && !heartRateData.isArmed && !WatchDisplayRules.isAnalysing(heartRateData)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        if (!isHome) MeasureProgressRing(progress)

        when {
            isHome -> StartButton(
                text = if (isQuickBpmMode) "ĐO NHANH" else "ĐO ECG",
                isEnabled = !heartRateData.isCharging,
                onClick = onStartMeasure
            )
            // Cảm biến quang chỉ trả về BPM, không có dạng sóng để vẽ
            isQuickBpmMode -> BpmReading(bpm = heartRateData.bpm, color = EcgCoral, fontSize = 44.sp)
            prompt.showsFingerGuide -> {
                val guideProgress = rememberFingerGuideProgress()
                val isFlipped = isWatchFlipped()
                FingerGuideAnimation(
                    progress = guideProgress,
                    isFlipped = isFlipped,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 18.dp)
                        .fillMaxWidth()
                        .height(128.dp)
                )
                // Vẽ sau để bàn tay trong hình không che vệt sáng cạnh nút thật
                HomeKeyGlow(progress = guideProgress, isFlipped = isFlipped)
            }
            isActive -> RealtimeEcgCanvas(
                points = waveformPoints,
                isNoisy = prompt.isWarning,
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .height(84.dp)
            )
        }

        if (isActive && !isQuickBpmMode && !prompt.showsFingerGuide && heartRateData.bpm > 0) {
            BpmReading(
                bpm = heartRateData.bpm,
                color = EcgCoral,
                fontSize = 20.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
            )
        }

        // Phía dưới: một câu nhắc (nếu có) và số giây còn lại
        // Mất tiếp xúc thì đồng hồ cũng ngừng đếm, nên nhường chỗ cho hình hướng dẫn
        val isCounting = isActive && !heartRateData.isSettling && !isQuickBpmMode && !prompt.showsFingerGuide
        Column(
            modifier = when {
                WatchDisplayRules.isAnalysing(heartRateData) -> Modifier
                else -> Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (isCounting) 14.dp else 30.dp)
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (prompt.text.isNotEmpty()) {
                Text(
                    text = prompt.text,
                    color = if (prompt.isWarning) WarningOrange else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
            if (isCounting) {
                Text(
                    text = "${(targetSeconds - heartRateData.sessionElapsedSeconds).coerceAtLeast(0)}",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    }
}

private val EcgCoral = Color(0xFFFA5A32) // Màu cam san hô đặc trưng của Samsung Health ECG

/** Vòng tiến trình sát mép màn hình */
@Composable
private fun MeasureProgressRing(progress: Float) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawEdgeArc(color = Color(0xFF1E2638), startAngle = -90f, sweepAngle = 360f)
        if (progress > 0f) drawEdgeArc(color = EcgCoral, startAngle = -90f, sweepAngle = 360f * progress)
    }
}

private fun DrawScope.drawEdgeArc(color: Color, startAngle: Float, sweepAngle: Float, width: Dp = 4.2.dp) {
    val diameter = size.minDimension - width.toPx() - 3.dp.toPx()
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f),
        size = Size(diameter, diameter),
        style = Stroke(width = width.toPx(), cap = StrokeCap.Round)
    )
}

/** Vệt sáng trên mép màn hình ngay cạnh nút Home thật, nhấp nháy theo nhịp ngón tay trong hoạt hình */
@Composable
private fun HomeKeyGlow(progress: State<Float>, isFlipped: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val frame = FingerGuideTimeline.at(progress.value)
        val strength = if (frame.approach < 1f) 0.45f else 1f - 0.55f * frame.ripple
        val angle = if (isFlipped) HOME_KEY_ANGLE + 180f else HOME_KEY_ANGLE
        drawEdgeArc(color = VitalCyan.copy(alpha = strength), startAngle = angle - 13f, sweepAngle = 26f, width = 6.dp)
    }
}

/** Nút duy nhất của màn hình đầu: bật cảm biến rồi chờ chạm nút Home, hoặc đo nhanh bằng cảm biến quang */
@Composable
private fun StartButton(text: String, isEnabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = isEnabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = VitalCyan,
            contentColor = Color.Black,
            disabledContainerColor = Color(0xFF1E2638),
            disabledContentColor = TextMuted
        ),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier
            .fillMaxWidth(0.70f)
            .height(54.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "♥ ",
                color = if (isEnabled) EcgCoral else TextMuted,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black
            )
            Text(text = text, fontSize = 16.sp, fontWeight = FontWeight.Black)
        }
    }
}

/** Trái tim và số nhịp tim, không cần đơn vị; "--" khi chưa bắt được tín hiệu */
@Composable
private fun BpmReading(bpm: Int, color: Color, fontSize: TextUnit, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(text = "♥", color = color, fontSize = fontSize * 0.6f)
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = if (bpm > 0) "$bpm" else "--",
            color = Color.White,
            fontSize = fontSize,
            lineHeight = fontSize * 1.05f,
            fontWeight = FontWeight.Black
        )
    }
}

/**
 * Màn hình kết quả: nhịp tim, một kết luận, tối đa hai ô thông tin và một việc nên làm ([WatchDisplayRules.resultView]).
 * Màu của vòng mép màn hình cho biết ngay kết quả tốt, cần đo lại hay đáng chú ý. Chi tiết xem trên điện thoại.
 */
@Composable
fun EcgSessionResultScreen(
    result: EcgClassificationResult,
    heartRateData: com.example.doan1.sensor.HeartRateData,
    onDismiss: () -> Unit
) {
    val view = WatchDisplayRules.resultView(result, heartRateData)
    val color = toneColor(view.tone)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawEdgeArc(color = color, startAngle = 0f, sweepAngle = 360f)
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (view.bpmText == "--") {
                // Không có số đo đáng tin: hiện dấu chấm than thay cho hai gạch ngang khó hiểu
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "!", color = color, fontSize = 26.sp, fontWeight = FontWeight.Black)
                }
                Spacer(modifier = Modifier.height(6.dp))
            } else {
                BpmReading(bpm = heartRateData.bpm, color = color, fontSize = 36.sp)
            }

            Text(
                text = view.conclusion,
                color = color,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )

            if (view.facts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    view.facts.forEach { ResultFactTile(it) }
                }
            }

            if (view.note.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = view.note,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            OkButton(onClick = onDismiss)
        }
    }
}

@Composable
private fun ResultFactTile(fact: ResultFact) {
    Column(
        modifier = Modifier
            .width(80.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF161D2A))
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = fact.value, color = toneColor(fact.tone), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(text = fact.label, color = TextMuted, fontSize = 10.sp, maxLines = 1)
    }
}

private fun toneColor(tone: ResultTone): Color = when (tone) {
    ResultTone.GOOD -> HealthyGreen
    ResultTone.CAUTION -> WarningOrange
    ResultTone.ALERT -> AlertRed
}

@Composable
fun RealtimeEcgCanvas(
    points: List<Float>,
    isNoisy: Boolean,
    modifier: Modifier = Modifier
) {
    val flatBaseline = remember { List(360) { 0.5f } }
    val wavePath = remember { Path() }
    val areaPath = remember { Path() }

    val safePoints = points.ifEmpty { flatBaseline }
    // Sóng đang nhiễu thì đổi màu, để người đo thấy ngay cả khi không kịp đọc câu nhắc
    val themeColor = if (isNoisy) WarningOrange else EcgCoral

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
                        themeColor.copy(alpha = 0.18f),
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

@WearPreviewDevices
@Composable
fun HeartRatePreview() {
    DoAn1Theme {
        HeartRateApp()
    }
}