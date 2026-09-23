package com.example.doan1.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensorManager = HeartRateSensorManager(applicationContext)
        setContent {
            DoAn1Theme {
                HeartRateApp(sensorManager)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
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
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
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
        val listState = rememberTransformingLazyColumnState()
        ScreenScaffold(scrollState = listState) { contentPadding ->
            TransformingLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MedicalDarkBg),
                contentPadding = contentPadding,
                state = listState,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Header
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                    ) {
                        Text(
                            text = "GALAXY WATCH 7",
                            color = VitalCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(CardSurface)
                                .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = when {
                                    isPhoneConnected -> "📱 Đã liên kết Mobile"
                                    heartRateData.isSamsungBioActiveActive -> "BioActive Lead I"
                                    heartRateData.isSimulated -> "Mô phỏng ECG"
                                    else -> "Cảm biến Cổ tay"
                                },
                                color = if (isPhoneConnected) HealthyGreen else TextMuted,
                                fontSize = 9.sp,
                                fontWeight = if (isPhoneConnected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                // 2. Thẻ Tiến trình đo 30s hoặc Kết quả Sơ bộ 1D-CNN
                item {
                    if (heartRateData.isSessionCompleted) {
                        WatchPreliminaryResultCard(
                            result = classificationResult,
                            heartRateData = heartRateData,
                            onRestart = { currentSensorManager.restartSession() }
                        )
                    } else {
                        WatchSessionProgressCard(
                            heartRateData = heartRateData,
                            result = classificationResult
                        )
                    }
                }

                // 3. Đồ thị sóng ECG y tế thời gian thực (Waveform Canvas mở rộng)
                item {
                    RealtimeEcgCanvas(
                        points = waveformPoints,
                        isAbnormal = !classificationResult.isNormal && heartRateData.isMeasuring,
                        isMeasuring = heartRateData.isMeasuring,
                        isOffBody = heartRateData.isOffBody,
                        isLeadContact = heartRateData.isEcgLeadContact,
                        isSimulated = heartRateData.isSimulated,
                        modifier = Modifier
                            .fillMaxWidth(0.94f)
                            .height(88.dp)
                            .padding(vertical = 2.dp)
                    )
                }

                // 5. Trạng thái đo & Hướng dẫn tiếp xúc điện cực
                item {
                    val statusText = when {
                        heartRateData.isOffBody -> "⚠️ Đã tháo đồng hồ khỏi cổ tay"
                        heartRateData.isSessionCompleted -> "✅ Hoàn thành 30s • Đã gửi về Mobile"
                        heartRateData.isSamsungBioActiveActive && heartRateData.isEcgLeadContact -> "⚡ Đang đo: ${heartRateData.sessionElapsedSeconds}/30s (Giữ yên ngón tay)"
                        heartRateData.isSamsungBioActiveActive -> "👆 Chạm ngón tay vào phím trên để đo"
                        heartRateData.isSimulated -> "🧪 Đang mô phỏng ECG: ${heartRateData.sessionElapsedSeconds}/30s"
                        else -> heartRateData.statusMessage
                    }
                    val statusColor = when {
                        heartRateData.isOffBody -> AlertRed
                        heartRateData.isSessionCompleted -> HealthyGreen
                        heartRateData.isSamsungBioActiveActive && heartRateData.isEcgLeadContact -> HealthyGreen
                        heartRateData.isSamsungBioActiveActive -> WarningOrange
                        else -> TextMuted
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.90f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSurface)
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                            .padding(vertical = 4.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = statusText,
                            color = statusColor,
                            fontSize = 9.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // 6. Nút điều khiển (Bắt đầu / Tạm dừng / Đo lại 30s)
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (!hasSensorPermission) {
                        Button(
                            onClick = { permissionLauncher.launch(requiredPermissions) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VitalCyan,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .height(38.dp)
                        ) {
                            Text(
                                "Cấp quyền Cảm biến",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else if (heartRateData.isSessionCompleted) {
                        Button(
                            onClick = { currentSensorManager.restartSession() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HealthyGreen,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .height(36.dp)
                        ) {
                            Text(
                                text = "▶️ Đo phiên 30s mới",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                if (heartRateData.isMeasuring) {
                                    currentSensorManager.stopListening()
                                } else {
                                    currentSensorManager.startListening()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (heartRateData.isMeasuring) CardSurface else HealthyGreen,
                                contentColor = if (heartRateData.isMeasuring) AlertRed else Color.Black
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .height(36.dp)
                        ) {
                            Text(
                                text = if (heartRateData.isMeasuring) "⏸️ Tạm dừng đo" else "▶️ Tiếp tục đo",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // 7. Ghi chú quy chuẩn y tế (Medical Disclaimer)
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSurface)
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                            .padding(vertical = 4.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Nghiên cứu kỹ thuật • Không thay thế chẩn đoán y khoa chuyên sâu",
                            color = TextMuted,
                            fontSize = 8.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 10.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
fun WatchSessionProgressCard(
    heartRateData: com.example.doan1.sensor.HeartRateData,
    result: EcgClassificationResult
) {
    val progress = (heartRateData.sessionElapsedSeconds / 30f).coerceIn(0f, 1f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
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
                        .background(if (heartRateData.isEcgLeadContact || heartRateData.isSimulated) HealthyGreen else WarningOrange)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "ĐO ECG 30 GIÂY",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "${heartRateData.sessionElapsedSeconds}/30s",
                color = VitalCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Thanh tiến trình 30s
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(CardBorder)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (progress > 0.8f) HealthyGreen else VitalCyan)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (heartRateData.isEcgLeadContact || heartRateData.isSimulated)
                "Giữ yên ngón tay trong 30 giây để AI phân tích"
            else
                "Chạm ngón tay vào phím trên để bắt đầu đếm 30s",
            color = if (heartRateData.isEcgLeadContact || heartRateData.isSimulated) HealthyGreen else WarningOrange,
            fontSize = 8.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun WatchPreliminaryResultCard(
    result: EcgClassificationResult,
    heartRateData: com.example.doan1.sensor.HeartRateData,
    onRestart: () -> Unit
) {
    val badgeColor = if (result.isNormal) HealthyGreen else AlertRed

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.2.dp, badgeColor.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "✅ KẾT QUẢ SƠ BỘ (30s)",
                color = VitalCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "${heartRateData.totalBeatsAnalyzed} nhịp",
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(badgeColor.copy(alpha = 0.2f))
                    .border(1.dp, badgeColor.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = "[${result.aamiClass}]",
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = result.label,
                color = badgeColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Độ tin cậy AI",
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

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "📱 Đã đồng bộ chi tiết sang điện thoại",
            color = HealthyGreen,
            fontSize = 8.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = onRestart,
            colors = ButtonDefaults.buttonColors(
                containerColor = VitalCyan,
                contentColor = Color.Black
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        ) {
            Text(
                text = "🔄 Đo lại (30 giây)",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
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
    val infiniteTransition = rememberInfiniteTransition(label = "PulseTransition")
    val pulseGlowScale by infiniteTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = if (isMeasuring && !isOffBody && (isSimulated || isLeadContact)) 1.5f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseGlowScale"
    )

    val safePoints = if (isOffBody || (!isSimulated && !isLeadContact)) {
        List(points.size.coerceAtLeast(187)) { 0.5f }
    } else {
        points
    }

    val warningThreshold = 0.82f
    val isCrossingThreshold = if (isOffBody || (!isSimulated && !isLeadContact)) false else safePoints.takeLast(30).any { it >= warningThreshold }
    val themeColor = when {
        isOffBody -> TextMuted
        !isSimulated && !isLeadContact -> WarningOrange.copy(alpha = 0.6f)
        isAbnormal || isCrossingThreshold -> AlertRed
        else -> VitalCyan
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF05080E))
            .border(
                1.dp,
                if (isAbnormal || isCrossingThreshold) AlertRed.copy(alpha = 0.6f) else CardBorder,
                RoundedCornerShape(10.dp)
            ),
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

            // 2. Đường ngưỡng cảnh báo nét đứt 0.82
            val thresholdY = height * (1f - warningThreshold)
            drawLine(
                color = if (isCrossingThreshold || isAbnormal) AlertRed else WarningOrange.copy(alpha = 0.5f),
                start = Offset(0f, thresholdY),
                end = Offset(width, thresholdY),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
            )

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
                    radius = 6.5f * pulseGlowScale,
                    center = Offset(lastX, lastY)
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.8f,
                    center = Offset(lastX, lastY)
                )
            }
        }

        // Lớp phủ cảnh báo trực quan khi tháo đồng hồ hoặc chưa chạm phím
        if (isOffBody) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEA05080E)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "⚠️ ĐÃ THÁO KHỎI CỔ TAY",
                        color = AlertRed,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Đeo lại để tiếp tục đo",
                        color = TextMuted,
                        fontSize = 8.sp
                    )
                }
            }
        } else if (isMeasuring && !isSimulated && !isLeadContact) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD905080E)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "👆 CHẠM PHÍM TRÊN",
                        color = WarningOrange,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Giữ ngón tay trên điện cực để đo",
                        color = TextMuted,
                        fontSize = 8.sp
                    )
                }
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