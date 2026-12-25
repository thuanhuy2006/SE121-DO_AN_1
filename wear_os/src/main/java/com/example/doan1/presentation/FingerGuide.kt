package com.example.doan1.presentation

import android.view.Surface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.example.doan1.presentation.theme.VitalCyan
import kotlin.math.cos
import kotlin.math.sin

/** Một khung hình của hoạt hình chạm nút Home; mọi giá trị trong 0..1 */
data class FingerGuideFrame(
    /** 0: ngón tay còn ở xa, 1: đang chạm nút */
    val approach: Float,
    val alpha: Float,
    /** Vòng sáng lan ra từ chỗ chạm, chạy lại nhiều lần trong lúc giữ */
    val ripple: Float,
    /** Phần sóng ECG đã vẽ trên mặt đồng hồ: chỉ chạy khi ngón tay đang giữ */
    val trace: Float
)

/** Ngón tay tới gần, chạm rồi GIỮ gần hết vòng lặp, vì đo ECG cần giữ chứ không phải bấm rồi nhả */
object FingerGuideTimeline {
    const val LOOP_MS = 4000
    const val TOUCH_AT = 0.28f
    private const val FADE_IN_UNTIL = 0.08f
    private const val FADE_OUT_FROM = 0.92f
    private const val RIPPLES_PER_HOLD = 2.4f

    fun at(progress: Float): FingerGuideFrame {
        val t = progress.coerceIn(0f, 1f)
        val move = (t / TOUCH_AT).coerceIn(0f, 1f)
        val hold = if (t < TOUCH_AT) 0f else (t - TOUCH_AT) / (1f - TOUCH_AT)
        return FingerGuideFrame(
            // Chậm dần khi tới nút, cho thấy chạm nhẹ chứ không ấn mạnh (ấn hẳn nút Home sẽ thoát app)
            approach = if (move >= 1f) 1f else 1f - (1f - move) * (1f - move),
            alpha = when {
                t < FADE_IN_UNTIL -> t / FADE_IN_UNTIL
                t > FADE_OUT_FROM -> (1f - t) / (1f - FADE_OUT_FROM)
                else -> 1f
            },
            ripple = (hold * RIPPLES_PER_HOLD) % 1f,
            trace = (hold / 0.85f).coerceIn(0f, 1f)
        )
    }
}

/** Nút Home của Galaxy Watch nằm khoảng hướng 2 giờ, nút Back khoảng 4 giờ (độ, 0 = bên phải, âm = lên trên) */
internal const val HOME_KEY_ANGLE = -30f
private const val BACK_KEY_ANGLE = 30f

private val SkinColor = Color(0xFFFFB08E)
private val NailColor = Color(0xFFFFDCCB)
/** Tay đeo đồng hồ: tối hơn ngón tay đang chạm để mắt vẫn nhìn vào nút Home trước */
private val WristColor = Color(0xFF7D5848)
private val CaseColor = Color(0xFF46536B)
private val StrapColor = Color(0xFF232C3D)
private val TraceColor = EcgCoral

@Composable
fun rememberFingerGuideProgress(): State<Float> =
    rememberInfiniteTransition(label = "fingerGuide").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(FingerGuideTimeline.LOOP_MS, easing = LinearEasing)),
        label = "fingerGuideProgress"
    )

/** Đeo với nút ở bên trái (đeo tay phải) thì hệ thống xoay màn hình 180 độ, nút Home nằm phía đối diện */
@Composable
fun isWatchFlipped(): Boolean = LocalView.current.display?.rotation == Surface.ROTATION_180

/**
 * Đồng hồ đang đeo trên cổ tay với ngón tay của tay kia tới chạm và giữ nút Home. Phải thấy cả cánh tay: ECG cần mặt lưng đồng hồ
 * chạm da, chỉ chạm nút mà không đeo thì không đo được. [progress] được đọc lúc vẽ nên không phải dựng lại
 * giao diện.
 */
@Composable
fun FingerGuideAnimation(progress: State<Float>, modifier: Modifier = Modifier, isFlipped: Boolean = false) {
    val wave = remember { Path() }
    val drawnWave = remember { Path() }
    val measure = remember { PathMeasure() }
    val palm = remember { Path() }
    Canvas(modifier = modifier) {
        val frame = FingerGuideTimeline.at(progress.value)
        val radius = size.minDimension * 0.29f
        // Nút luôn nằm phía bàn tay: bên phải khi đeo tay trái, bên trái khi đeo tay phải
        val toHand = if (isFlipped) -1f else 1f
        // Bàn tay và ngón tay chiếm phía nút, nên đồng hồ lùi về phía đối diện cho cân
        val center = Offset(size.width / 2f - toHand * 0.62f * radius, size.height * 0.5f)
        drawWrist(center, radius, toHand, palm)
        rotate(if (isFlipped) 180f else 0f, center) {
            drawWatchBody(center, radius)
            drawFinger(center, radius, frame)
        }
        drawTrace(center, radius, frame.trace, wave, drawnWave, measure)
    }
}

/** Đồng hồ hạ xuống cổ tay rồi nằm yên: dùng khi dừng đo vì chưa đeo hoặc đeo lỏng. Cùng kiểu vẽ với [FingerGuideAnimation]. */
@Composable
fun WearWatchAnimation(progress: State<Float>, modifier: Modifier = Modifier, isFlipped: Boolean = false) {
    val palm = remember { Path() }
    val toHand = if (isFlipped) -1f else 1f
    fun DrawScope.watchRadius() = size.minDimension * 0.29f
    fun DrawScope.watchCenter() = Offset(size.width / 2f - toHand * 0.62f * watchRadius(), size.height * 0.5f)
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) { drawWrist(watchCenter(), watchRadius(), toHand, palm) }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val frame = FingerGuideTimeline.at(progress.value)
                    alpha = frame.alpha
                    translationY = -(1f - frame.approach) * size.minDimension * 0.35f
                }
        ) {
            rotate(if (isFlipped) 180f else 0f, watchCenter()) { drawWatchBody(watchCenter(), watchRadius()) }
        }
    }
}

/**
 * Cẳng tay và bàn tay úp nằm sau đồng hồ, ngón cái ở phía dưới như khi đưa tay lên xem giờ. Đeo tay phải thì chỉ lật trái - phải
 * ([toHand] = -1), không xoay 180 độ như đồng hồ, vì ngón cái vẫn ở phía dưới. Tọa độ tính theo bán kính đồng hồ.
 */
private fun DrawScope.drawWrist(center: Offset, radius: Float, toHand: Float, palm: Path) {
    fun x(units: Float) = center.x + toHand * units * radius
    fun y(units: Float) = center.y + units * radius
    fun finger(fromX: Float, fromY: Float, toX: Float, toY: Float) = drawLine(
        color = WristColor,
        start = Offset(x(fromX), y(fromY)),
        end = Offset(x(toX), y(toY)),
        strokeWidth = radius * 0.55f,
        cap = StrokeCap.Round
    )
    finger(1.25f, 0.75f, 2.1f, 1.5f) // ngón cái
    finger(1.9f, -1.0f, 2.5f, -1.0f)
    finger(1.9f, -0.38f, 2.82f, -0.38f)
    finger(1.9f, 0.24f, 2.88f, 0.24f)
    finger(1.9f, 0.86f, 2.68f, 0.86f)

    palm.rewind()
    palm.moveTo(x(-4f), y(-1.12f))
    palm.lineTo(x(0.9f), y(-1f))
    palm.cubicTo(x(1.35f), y(-1f), x(1.55f), y(-1.27f), x(1.95f), y(-1.27f))
    palm.lineTo(x(1.95f), y(1.13f))
    palm.cubicTo(x(1.55f), y(1.2f), x(1.35f), y(1f), x(0.9f), y(1f))
    palm.lineTo(x(-4f), y(1.12f))
    palm.close()
    drawPath(palm, WristColor)
}

private fun DrawScope.drawWatchBody(center: Offset, radius: Float) {
    val strapWidth = radius * 1.15f
    drawRoundRect(
        color = StrapColor,
        topLeft = Offset(center.x - strapWidth / 2f, center.y - radius * 1.2f),
        size = Size(strapWidth, radius * 2.4f),
        cornerRadius = CornerRadius(radius * 0.14f)
    )
    for (angle in listOf(HOME_KEY_ANGLE, BACK_KEY_ANGLE)) {
        rotate(angle, center) {
            drawRoundRect(
                color = if (angle == HOME_KEY_ANGLE) VitalCyan else CaseColor,
                topLeft = Offset(center.x + radius * 0.94f, center.y - radius * 0.17f),
                size = Size(radius * 0.18f, radius * 0.34f),
                cornerRadius = CornerRadius(radius * 0.06f)
            )
        }
    }
    drawCircle(color = CaseColor, radius = radius, center = center)
    drawCircle(color = Color.Black, radius = radius * 0.86f, center = center)
}

private fun DrawScope.drawFinger(center: Offset, radius: Float, frame: FingerGuideFrame) {
    val angle = Math.toRadians(HOME_KEY_ANGLE.toDouble())
    val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
    val touchPoint = center + direction * (radius * 1.12f)
    val thickness = radius * 0.52f

    if (frame.approach >= 1f) {
        drawCircle(
            color = VitalCyan.copy(alpha = 0.75f * (1f - frame.ripple) * frame.alpha),
            radius = radius * (0.2f + 0.55f * frame.ripple),
            center = touchPoint,
            style = Stroke(width = 2.dp.toPx())
        )
    }

    val gap = (1f - frame.approach) * radius * 0.9f
    val tip = touchPoint + direction * (gap + thickness / 2f)
    drawLine(
        color = SkinColor.copy(alpha = frame.alpha),
        start = tip,
        end = tip + direction * (radius * 2.6f),
        strokeWidth = thickness,
        cap = StrokeCap.Round
    )
    rotate(HOME_KEY_ANGLE, tip) {
        drawRoundRect(
            color = NailColor.copy(alpha = frame.alpha),
            topLeft = Offset(tip.x - thickness * 0.3f, tip.y - thickness * 0.26f),
            size = Size(thickness * 0.62f, thickness * 0.52f),
            cornerRadius = CornerRadius(thickness * 0.24f)
        )
    }
}

/** Sóng ECG tượng trưng trên mặt đồng hồ nhỏ, chạy dần trong lúc ngón tay giữ nút */
private fun DrawScope.drawTrace(center: Offset, radius: Float, amount: Float, wave: Path, drawnWave: Path, measure: PathMeasure) {
    if (amount <= 0f) return
    val half = radius * 0.7f
    wave.rewind()
    wave.moveTo(center.x - half, center.y)
    for (beat in 0 until 2) {
        val start = center.x - half + beat * half
        wave.lineTo(start + half * 0.35f, center.y)
        wave.lineTo(start + half * 0.45f, center.y + radius * 0.10f)
        wave.lineTo(start + half * 0.55f, center.y - radius * 0.42f)
        wave.lineTo(start + half * 0.65f, center.y + radius * 0.20f)
        wave.lineTo(start + half * 0.75f, center.y)
    }
    wave.lineTo(center.x + half, center.y)
    measure.setPath(wave, false)
    drawnWave.rewind()
    measure.getSegment(0f, measure.length * amount, drawnWave, true)
    drawPath(drawnWave, TraceColor, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
