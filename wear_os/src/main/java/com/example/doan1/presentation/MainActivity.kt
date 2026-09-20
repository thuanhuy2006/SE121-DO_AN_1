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
import com.example.doan1.presentation.theme.DoAn1Theme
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
                    .background(Color.Black),
                contentPadding = contentPadding,
                state = listState,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Header
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                    ) {
                        Text(
                            text = "GALAXY WATCH 7",
                            color = Color(0xFF00E5FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = when {
                                isPhoneConnected -> "Đã liên kết Mobile 📱"
                                heartRateData.isSamsungBioActiveActive -> "BioActive ECG Lead I"
                                heartRateData.isSimulated -> "Mô phỏng ECG"
                                else -> "Cảm biến Cổ tay"
                            },
                            color = if (isPhoneConnected) Color(0xFF00E676) else Color.Gray,
                            fontSize = 10.sp,
                            fontWeight = if (isPhoneConnected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }

                // 2. Chỉ số nhịp tim trung tâm (BPM) & Icon trái tim nhấp nháy
                item {
                    HeartRateDisplaySection(
                        bpm = heartRateData.bpm,
                        isMeasuring = heartRateData.isMeasuring
                    )
                }

                // 3. Kết quả Chẩn đoán 1D-CNN On-Device (AI Badge)
                item {
                    AiDiagnosticBadge(result = classificationResult, bpm = heartRateData.bpm)
                }

                // 4. Đồ thị sóng nhịp tim thời gian thực (Waveform Canvas)
                item {
                    RealtimeEcgCanvas(
                        points = waveformPoints,
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(52.dp)
                            .padding(vertical = 3.dp)
                    )
                }

                // 5. Trạng thái đo & Hướng dẫn tiếp xúc điện cực
                item {
                    val statusColor = when {
                        heartRateData.statusMessage.contains("Lỗi") || 
                        heartRateData.statusMessage.contains("Developer Mode") || 
                        heartRateData.statusMessage.contains("chưa hỗ trợ") ||
                        heartRateData.statusMessage.contains("Chưa cài") -> Color(0xFFFF5252)
                        heartRateData.isEcgLeadContact -> Color(0xFF00E676)
                        heartRateData.isSamsungBioActiveActive -> Color(0xFFFFD54F)
                        else -> Color(0xFFB0BEC5)
                    }
                    Text(
                        text = heartRateData.statusMessage,
                        color = statusColor,
                        fontSize = 10.sp,
                        textAlign = TextAlign.Center,
                        fontWeight = if (heartRateData.isSamsungBioActiveActive || statusColor == Color(0xFFFF5252)) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }

                // 6. Nút điều khiển (Bắt đầu / Tạm dừng / Xin quyền)
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (!hasSensorPermission) {
                        Button(
                            onClick = { permissionLauncher.launch(requiredPermissions) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF00E5FF),
                                contentColor = Color.Black
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(38.dp)
                        ) {
                            Text(
                                "Cấp quyền Cảm biến",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth(0.9f)
                        ) {
                            Button(
                                onClick = {
                                    if (heartRateData.isMeasuring) {
                                        currentSensorManager.stopListening()
                                    } else {
                                        currentSensorManager.startListening()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (heartRateData.isMeasuring) Color(0xFF37474F) else Color(0xFF00E676),
                                    contentColor = if (heartRateData.isMeasuring) Color.White else Color.Black
                                ),
                                modifier = Modifier
                                    .fillMaxWidth(0.85f)
                                    .height(36.dp)
                            ) {
                                Text(
                                    text = if (heartRateData.isMeasuring) "Tạm dừng" else "Tiếp tục đo",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // 7. Ghi chú quy chuẩn y tế (Medical Disclaimer)
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1E232A))
                            .padding(vertical = 4.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Dữ liệu phục vụ nghiên cứu kỹ thuật • Không thay thế chẩn đoán y khoa chuyên sâu",
                            color = Color(0xFF90A4AE),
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
fun AiDiagnosticBadge(result: EcgClassificationResult, bpm: Int) {
    val badgeColor = when {
        bpm <= 0 -> Color.Gray
        result.isNormal -> Color(0xFF00E676)
        else -> Color(0xFFFF5252)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth(0.88f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF131A22))
            .border(1.dp, badgeColor.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "1D-CNN AI:",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (bpm > 0) "${result.latencyMs} ms" else "--",
                color = Color(0xFF00E5FF),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = if (bpm > 0) result.label else "Đang chờ tín hiệu cổ tay...",
            color = badgeColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center
        )

        if (bpm > 0 && result.confidence > 0) {
            Text(
                text = "Độ tin cậy: ${"%.1f".format(result.confidence)}%",
                color = Color(0xFFB0BEC5),
                fontSize = 9.sp
            )
        }
    }
}

@Composable
fun HeartRateDisplaySection(bpm: Int, isMeasuring: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "HeartbeatAnimation")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isMeasuring && bpm > 0) 1.28f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (bpm > 0) (60000 / bpm).coerceIn(400, 1200) else 800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseScale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(Color(0xFFFF1744).copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "❤",
                    color = Color(0xFFFF1744),
                    fontSize = 16.sp
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = if (bpm > 0) bpm.toString() else "--",
                color = Color.White,
                fontSize = 40.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.SansSerif
            )

            Spacer(modifier = Modifier.width(4.dp))

            Text(
                text = "BPM",
                color = Color(0xFF00E5FF),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
    }
}

@Composable
fun RealtimeEcgCanvas(
    points: List<Float>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0A0F14))
            .border(1.dp, Color(0xFF1E2D3D), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 5.dp)) {
            val width = size.width
            val height = size.height

            val gridColor = Color(0xFF00382B).copy(alpha = 0.4f)
            val rows = 3
            val cols = 6
            for (i in 1 until rows) {
                val y = height * (i.toFloat() / rows)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(width, y),
                    strokeWidth = 1f
                )
            }
            for (i in 1 until cols) {
                val x = width * (i.toFloat() / cols)
                drawLine(
                    color = gridColor,
                    start = Offset(x, 0f),
                    end = Offset(x, height),
                    strokeWidth = 1f
                )
            }

            if (points.size < 2) return@Canvas

            val stepX = width / (points.size - 1).coerceAtLeast(1)
            val path = Path()

            points.forEachIndexed { index, value ->
                val x = index * stepX
                val y = height * (1f - value)

                if (index == 0) {
                    path.moveTo(x, y)
                } else {
                    path.lineTo(x, y)
                }
            }

            drawPath(
                path = path,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF00E676).copy(alpha = 0.25f),
                        Color(0xFF00E676),
                        Color(0xFF00FFFF)
                    )
                ),
                style = Stroke(
                    width = 2.5f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            val lastX = (points.size - 1) * stepX
            val lastY = height * (1f - (points.lastOrNull() ?: 0.5f))
            drawCircle(
                color = Color(0xFF00FFFF),
                radius = 3.5f,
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