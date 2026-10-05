package com.example.doan1.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ScreenScaffold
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.keepScreenOn = true
        sensorManager = HeartRateSensorManager(applicationContext)

        onBackPressedDispatcher.addCallback(this) {
            if (::sensorManager.isInitialized) {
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.keepScreenOn = true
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
    val isPhoneConnected by currentSensorManager.isPhoneConnected.collectAsState()

    val requiredPermissions = remember {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.BODY_SENSORS,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BODY_SENSORS,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            arrayOf(Manifest.permission.BODY_SENSORS)
        }
    }

    var hasSensorPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val sensorGranted = perms[Manifest.permission.BODY_SENSORS]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED)
        hasSensorPermission = sensorGranted
        if (sensorGranted) {
            currentSensorManager.startListening()
        }
    }


    DisposableEffect(hasSensorPermission) {
        val allGranted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!allGranted) {
            permissionLauncher.launch(requiredPermissions)
        }
        if (hasSensorPermission) {
            currentSensorManager.startListening()
        }
        onDispose {
            // Không release ở đây để duy trì kết nối Bluetooth Server & BioActive khi Compose recompose
        }
    }

    AppScaffold {
        if (heartRateData.isPoorFitOrFlatline) {
            WatchFitGuideScreen(
                onDismiss = { currentSensorManager.dismissFitGuide() }
            )
        } else if (heartRateData.isSessionCompleted) {
            EcgSessionResultScreen(
                result = classificationResult,
                heartRateData = heartRateData,
                onDismiss = { currentSensorManager.dismissSessionResult() }
            )
        } else if (heartRateData.isSessionActive || heartRateData.isEcgLeadContact) {
            SamsungEcgMeasuringScreen(
                heartRateData = heartRateData,
                waveformPoints = waveformPoints,
                classificationResult = classificationResult
            )
        } else {
            SamsungEcgPromptScreen(
                heartRateData = heartRateData,
                hasSensorPermission = hasSensorPermission,
                onGrantPermission = { permissionLauncher.launch(requiredPermissions) },
                onToggleSimulation = {
                    currentSensorManager.startListening(forceSimulation = !heartRateData.isSimulated)
                }
            )
        }
    }
}

@Composable
fun SamsungEcgMeasuringScreen(
    heartRateData: com.example.doan1.sensor.HeartRateData,
    waveformPoints: List<Float>,
    classificationResult: EcgClassificationResult
) {
    val progress = (heartRateData.sessionElapsedSeconds / 30f).coerceIn(0f, 1f)
    val remainingSeconds = (30 - heartRateData.sessionElapsedSeconds).coerceAtLeast(0)

    val infiniteTransition = rememberInfiniteTransition(label = "HeartBeatTransition")
    val heartScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "HeartScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalDarkBg),
        contentAlignment = Alignment.Center
    ) {
        // 1. VÒNG TIẾN TRÌNH 30 GIÂY CHUẨN GALAXY WATCH 7 (Chạy sát mép màn hình tròn)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidthPx = 4.2.dp.toPx()
            val diameter = size.minDimension - strokeWidthPx - 3.dp.toPx()
            val radius = diameter / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(diameter, diameter)

            // Vòng tròn nền xám đen tinh tế
            drawArc(
                color = Color(0xFF1E2638),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
            )

            // Vòng tiến trình màu cam san hô Samsung Health đặc trưng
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

        // 2. NỘI DUNG CHÍNH Ở TRUNG TÂM
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // A. ĐỈNH (12h): Số giây đếm ngược to rõ chuẩn Samsung
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 16.dp)
            ) {
                Text(
                    text = "${remainingSeconds}s",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
            }

            // B. TRUNG TÂM: Đồ thị sóng ECG thời gian thực hòa nền
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(78.dp),
                contentAlignment = Alignment.Center
            ) {
                val isAbnormal = !classificationResult.isNormal && heartRateData.isMeasuring
                RealtimeEcgCanvas(
                    points = waveformPoints,
                    isAbnormal = isAbnormal,
                    isMeasuring = true,
                    isOffBody = heartRateData.isOffBody,
                    isLeadContact = heartRateData.isEcgLeadContact,
                    isSimulated = heartRateData.isSimulated,
                    modifier = Modifier.fillMaxSize()
                )

                // Cảnh báo nếu ngón tay bị nhấc ra trong khi phiên đo chưa xong
                if (!heartRateData.isEcgLeadContact && !heartRateData.isSimulated) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xD905080E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Chạm ngón tay vào phím trên",
                            color = Color(0xFFFA5A32),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // C. ĐÁY (6h): Nhịp tim tức thời + Dòng nhắc nhở "Không cử động"
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = 18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "❤️",
                        fontSize = 11.sp,
                        modifier = Modifier.scale(if (heartRateData.bpm > 0) heartScale else 1.0f)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "${if (heartRateData.bpm > 0) heartRateData.bpm else "--"} BPM",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "Không cử động hoặc nói chuyện",
                    color = TextMuted,
                    fontSize = 8.5.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun SamsungEcgPromptScreen(
    heartRateData: com.example.doan1.sensor.HeartRateData,
    hasSensorPermission: Boolean,
    onGrantPermission: () -> Unit,
    onToggleSimulation: () -> Unit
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
            Spacer(modifier = Modifier.height(6.dp))

            if (!hasSensorPermission) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(CardSurface)
                        .border(1.dp, CardBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "🛡️", fontSize = 22.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Cần quyền cảm biến",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                Button(
                    onClick = onGrantPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VitalCyan,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .height(34.dp)
                ) {
                    Text("Cấp quyền", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else if (heartRateData.isOffBody) {
                // Đồ họa minh họa đeo đồng hồ vào cổ tay (Thay thế hoàn toàn cho text thô kệch)
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(CardSurface)
                        .border(1.dp, CardBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "⌚", fontSize = 26.sp)
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Đeo đồng hồ lên cổ tay",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Cài dây đeo vừa khít để mặt sau đồng hồ tiếp xúc tốt với da.",
                    color = TextMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.90f)
                )
            } else {
                // Đồ họa ngón tay chạm nhẹ vào phím Home bên phải
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(CardSurface)
                        .border(1.dp, CardBorder, CircleShape)
                        .clickable { onToggleSimulation() },
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedHomeButtonCanvas(
                        modifier = Modifier.size(54.dp, 36.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Đo điện tâm đồ (ECG)",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Đặt nhẹ ngón tay lên phím trên",
                    color = Color(0xFFFA5A32),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = "Tựa cẳng tay lên bàn và giữ yên ngón tay. Không nhấn phím.",
                    color = TextMuted,
                    fontSize = 9.sp,
                    lineHeight = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.92f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}


/**
 * Animation hướng dẫn trực quan: Mô phỏng ngón trỏ tay phải chạm vào nút Home ở mép phải đồng hồ
 * Giúp người dùng nhìn vào là hiểu ngay bên phải có nút Home và cần đặt ngón trỏ vào để đo ECG Lead I.
 */
@Composable
fun HomeButtonGuideAnimation(
    isContact: Boolean,
    isAnimated: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isContact) HealthyGreen.copy(alpha = 0.16f)
                else Color(0xFFFA5A32).copy(alpha = 0.16f)
            )
            .border(
                width = 1.dp,
                color = if (isContact) HealthyGreen.copy(alpha = 0.5f) else Color(0xFFFA5A32).copy(alpha = 0.5f),
                shape = RoundedCornerShape(10.dp)
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.5.dp)
    ) {
        if (isContact) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(HealthyGreen)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "ĐANG ĐO",
                color = HealthyGreen,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.4.sp
            )
        } else {
            Text(
                text = "Chạm nút Home",
                color = Color(0xFFFA5A32),
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.width(4.dp))
            HomeButtonCanvasAnimation(
                modifier = Modifier.size(width = 30.dp, height = 18.dp),
                isAnimated = isAnimated
            )
        }
    }
}

@Composable
fun HomeButtonCanvasAnimation(
    modifier: Modifier = Modifier,
    isAnimated: Boolean = true
) {
    if (!isAnimated) {
        StaticHomeButtonCanvas(modifier = modifier)
    } else {
        AnimatedHomeButtonCanvas(modifier = modifier)
    }
}

@Composable
fun StaticHomeButtonCanvas(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val bezelColor = Color(0xFF475569)
        val bezelRadius = h * 0.95f
        drawArc(
            color = bezelColor,
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(w * 0.76f - bezelRadius, (h - bezelRadius * 2) / 2f),
            size = Size(bezelRadius * 2, bezelRadius * 2),
            style = Stroke(width = 1.6f, cap = StrokeCap.Round)
        )
        val btnW = w * 0.14f
        val btnH = h * 0.58f
        val btnX = w - btnW - 1f
        val btnY = (h - btnH) / 2f
        val buttonColor = Color(0xFFFA5A32)
        drawRoundRect(
            color = buttonColor.copy(alpha = 0.5f),
            topLeft = Offset(btnX, btnY),
            size = Size(btnW, btnH),
            cornerRadius = CornerRadius(btnW * 0.4f, btnW * 0.4f)
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.6f),
            topLeft = Offset(btnX, btnY),
            size = Size(btnW, btnH),
            cornerRadius = CornerRadius(btnW * 0.4f, btnW * 0.4f),
            style = Stroke(width = 1f)
        )
    }
}

@Composable
fun AnimatedHomeButtonCanvas(
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "HomeButtonTouchTransition")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "TouchPhase"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // 1. Cung viền cong mặt phải của đồng hồ Galaxy Watch
        val bezelColor = Color(0xFF475569)
        val bezelRadius = h * 0.95f
        drawArc(
            color = bezelColor,
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(w * 0.76f - bezelRadius, (h - bezelRadius * 2) / 2f),
            size = Size(bezelRadius * 2, bezelRadius * 2),
            style = Stroke(width = 1.6f, cap = StrokeCap.Round)
        )

        // 2. Nút Home vật lý nhô ra bên mép phải (Điện cực ECG Lead I)
        val btnW = w * 0.14f
        val btnH = h * 0.58f
        val btnX = w - btnW - 1f
        val btnY = (h - btnH) / 2f
        val isTouching = phase in 0.42f..0.85f

        val buttonColor = Color(0xFFFA5A32)
        val glowAlpha = if (isTouching) {
            val t = (phase - 0.42f) / 0.43f
            (1f - kotlin.math.abs(t - 0.5f) * 1.8f).coerceIn(0.35f, 1f)
        } else {
            0.35f
        }

        // Khối nút Home vật lý
        drawRoundRect(
            color = buttonColor.copy(alpha = glowAlpha),
            topLeft = Offset(btnX, btnY),
            size = Size(btnW, btnH),
            cornerRadius = CornerRadius(btnW * 0.4f, btnW * 0.4f)
        )
        // Viền kim loại sáng của nút Home
        drawRoundRect(
            color = Color.White.copy(alpha = if (isTouching) 0.95f else 0.55f),
            topLeft = Offset(btnX, btnY),
            size = Size(btnW, btnH),
            cornerRadius = CornerRadius(btnW * 0.4f, btnW * 0.4f),
            style = Stroke(width = 1f)
        )

        // 3. Vòng tròn xung điện sinh học tỏa ra khi ngón tay chạm vào nút
        if (isTouching) {
            val rippleProgress = ((phase - 0.42f) / 0.43f).coerceIn(0f, 1f)
            val rippleRadius = btnW * 0.6f + rippleProgress * (h * 0.55f)
            val rippleAlpha = (1f - rippleProgress) * 0.9f
            drawCircle(
                color = buttonColor.copy(alpha = rippleAlpha),
                radius = rippleRadius,
                center = Offset(btnX + btnW / 2f, h / 2f),
                style = Stroke(width = 1.2f)
            )
        }

        // 4. Ngón trỏ tay phải di chuyển từ trái sang phải chạm vào nút Home
        val fingerProgress = if (phase < 0.45f) {
            phase / 0.45f // Tiến dần về nút
        } else if (phase < 0.82f) {
            1f // Chạm giữ ổn định
        } else {
            1f - (phase - 0.82f) / 0.18f * 0.35f // Lùi nhẹ lại chuẩn bị chu kỳ mới
        }

        val startTipX = w * 0.22f
        val touchTipX = btnX - 0.8f
        val currentTipX = startTipX + (touchTipX - startTipX) * fingerProgress
        val fingerLen = w * 0.38f
        val fingerH = h * 0.34f
        val fingerY = (h - fingerH) / 2f

        // Thân ngón tay (màu da tự nhiên)
        drawRoundRect(
            color = Color(0xFFFFCE9F),
            topLeft = Offset(currentTipX - fingerLen, fingerY),
            size = Size(fingerLen, fingerH),
            cornerRadius = CornerRadius(fingerH / 2f, fingerH / 2f)
        )

        // Móng tay ở đầu ngón trỏ
        drawRoundRect(
            color = Color.White.copy(alpha = 0.85f),
            topLeft = Offset(currentTipX - fingerH * 0.7f, fingerY + 0.8f),
            size = Size(fingerH * 0.55f, fingerH - 1.6f),
            cornerRadius = CornerRadius(1.2f, 1.2f)
        )
    }
}

@Composable
fun EcgSessionResultScreen(
    result: EcgClassificationResult,
    heartRateData: com.example.doan1.sensor.HeartRateData,
    onDismiss: () -> Unit
) {
    val scrollState = rememberScrollState()
    val isInconclusive = result.label.contains("Không thể kết luận")
    val isNormal = result.isNormal && !isInconclusive

    val statusColor = when {
        isInconclusive -> WarningOrange
        isNormal -> HealthyGreen
        else -> AlertRed
    }

    val resultTitle = when {
        isInconclusive -> "Không thể kết luận"
        isNormal -> "Nhịp tim bình thường"
        result.aamiClass == "V" -> "Nhịp tim bất thường\n(Ngoại tâm thu thất)"
        result.aamiClass == "S" -> "Nhịp tim bất thường\n(Ngoại tâm thu nhĩ)"
        else -> "Nhịp tim bất thường"
    }

    val resultSubDesc = when {
        isInconclusive -> "Tín hiệu bị nhiễu do cử động hoặc tiếp xúc kém"
        isNormal -> "Không phát hiện dấu hiệu loạn nhịp"
        else -> "Phát hiện nhịp co bóp sớm bất thường"
    }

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
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // 1. Icon tròn trạng thái
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = 0.18f))
                    .border(1.5.dp, statusColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = when {
                        isInconclusive -> "⚠️"
                        isNormal -> "❤️"
                        else -> "⚡"
                    },
                    fontSize = 22.sp
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 2. Tiêu đề kết quả đo to rõ
            Text(
                text = resultTitle,
                color = statusColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .padding(horizontal = 4.dp)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 4. Mô tả 1 dòng ngắn gọn
            Text(
                text = resultSubDesc,
                color = TextMuted,
                fontSize = 9.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .padding(horizontal = 2.dp)
            )

            // 4.5. Thẻ hiển thị chỉ số HRV & Stress
            heartRateData.hrvResult?.let { hrv ->
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "HRV", color = TextMuted, fontSize = 8.5.sp)
                        Text(text = "${hrv.rmssdMs} ms", color = VitalCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(modifier = Modifier.width(1.dp).height(18.dp).background(CardBorder))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "STRESS", color = TextMuted, fontSize = 8.5.sp)
                        Text(
                            text = "${hrv.stressScore} (${hrv.stressLevel})",
                            color = when {
                                hrv.stressScore <= 35 -> HealthyGreen
                                hrv.stressScore <= 65 -> VitalCyan
                                else -> WarningOrange
                            },
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 5. Nút "ĐO LẠI" để quay lại giao diện đo ban đầu
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = VitalCyan,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .height(36.dp)
            ) {
                Text(
                    text = "ĐO LẠI",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
fun WatchFitGuideScreen(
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(14.dp))

            // 1. Icon cảnh báo tín hiệu phẳng / tiếp xúc kém
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(WarningOrange.copy(alpha = 0.2f))
                    .border(1.5.dp, WarningOrange, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "⚠️",
                    fontSize = 20.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. Tiêu đề
            Text(
                text = "TÍN HIỆU ECG BỊ PHẲNG",
                color = WarningOrange,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Không ghi nhận được tín hiệu nhịp tim do tiếp xúc kém hoặc lỏng dây đeo.",
                color = TextMuted,
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                lineHeight = 13.sp,
                modifier = Modifier.fillMaxWidth(0.92f)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Các bước hướng dẫn cách đeo chuẩn Samsung Health Monitor
            Column(
                modifier = Modifier.fillMaxWidth(0.94f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FitGuideStepItem(
                    stepNumber = "1",
                    title = "Vị trí đeo đồng hồ",
                    desc = "Đeo cách xương nhô ở cổ tay khoảng 1 ngón tay về phía cẳng tay."
                )
                FitGuideStepItem(
                    stepNumber = "2",
                    title = "Độ ôm vừa vặn",
                    desc = "Cài dây vừa khít, êm ái trên cổ tay. Không để đồng hồ lỏng lẻo trượt trên da."
                )
                FitGuideStepItem(
                    stepNumber = "3",
                    title = "Tư thế ngồi thả lỏng",
                    desc = "Đặt cẳng tay và bàn tay thoải mái trên mặt bàn phẳng, tránh cử động hoặc nói chuyện."
                )
                FitGuideStepItem(
                    stepNumber = "4",
                    title = "Giữ da tiếp xúc ẩm nhẹ",
                    desc = "Nếu da hoặc ngón tay quá khô, hãy thoa nhẹ một ít nước hoặc kem ẩm để tăng độ dẫn điện."
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 4. Nút bấm xác nhận và thử lại
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = VitalCyan,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(38.dp)
            ) {
                Text(
                    text = "ĐÃ HIỂU • ĐO LẠI",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun FitGuideStepItem(
    stepNumber: String,
    title: String,
    desc: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardSurface)
            .border(0.8.dp, Color(0xFF2C3240), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(VitalCyan.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stepNumber,
                color = VitalCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = desc,
                color = TextMuted,
                fontSize = 9.sp,
                lineHeight = 12.sp
            )
        }
    }
}

@Composable
fun AiDiagnosticBadge(result: EcgClassificationResult, isMeasuring: Boolean) {
    val badgeColor = when {
        !isMeasuring -> TextMuted
        result.isNormal -> HealthyGreen
        else -> AlertRed
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.2.dp, badgeColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "1D-CNN AI",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = if (isMeasuring) "${result.latencyMs} ms" else "--",
                color = VitalCyan,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isMeasuring) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(badgeColor.copy(alpha = 0.2f))
                        .border(1.dp, badgeColor.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "AAMI [${result.aamiClass}]",
                        color = badgeColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = if (isMeasuring) result.label else "Đang chờ phân đoạn ECG...",
                color = badgeColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }

        if (isMeasuring && result.confidence > 0) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Độ tin cậy",
                    color = TextMuted,
                    fontSize = 8.sp
                )
                Text(
                    text = "${"%.1f".format(result.confidence)}%",
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(CardBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((result.confidence / 100f).coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(badgeColor)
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
    val safePoints = if ((isOffBody && !isSimulated) || !isMeasuring) {
        List(points.size.coerceAtLeast(360)) { 0.5f }
    } else if (points.isEmpty()) {
        List(360) { 0.5f }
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
            val wavePath = Path()
            val areaPath = Path()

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