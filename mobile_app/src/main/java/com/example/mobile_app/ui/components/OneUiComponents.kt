package com.example.mobile_app.ui.components

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.ui.theme.OneUiTheme

/**
 * Thẻ Card chuẩn Samsung One UI bo góc Squircle 24dp,
 * viền mảnh tinh tế và đổ bóng mềm mại thích ứng Sáng / Tối.
 */
@Composable
fun OneUiCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    borderColor: Color? = null,
    backgroundColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = OneUiTheme.colors
    val bg = backgroundColor ?: colors.cardBg
    val border = borderColor ?: colors.cardBorder

    val baseModifier = modifier
        .fillMaxWidth()
        .shadow(
            elevation = if (colors.isDark) 0.dp else 4.dp,
            shape = RoundedCornerShape(cornerRadius),
            ambientColor = Color(0x0A0F172A),
            spotColor = Color(0x0A0F172A)
        )
        .clip(RoundedCornerShape(cornerRadius))
        .background(bg)
        .border(1.dp, border, RoundedCornerShape(cornerRadius))

    val finalModifier = if (onClick != null) {
        baseModifier.clickable(onClick = onClick)
    } else {
        baseModifier
    }

    Column(
        modifier = finalModifier.padding(18.dp),
        content = content
    )
}

/**
 * Nút bấm dạng viên thuốc (Pill Shape bo tròn 50%) chuẩn Samsung One UI.
 */
@Composable
fun OneUiPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = true,
    enabled: Boolean = true,
    icon: (@Composable () -> Unit)? = null
) {
    val colors = OneUiTheme.colors
    val targetBg = when {
        !enabled -> colors.cardSubtle
        isPrimary -> colors.ecgCoral
        else -> colors.cardSubtle
    }
    val targetTextColor = when {
        !enabled -> colors.textMuted
        isPrimary -> Color.White
        else -> colors.textPrimary
    }
    val targetBorder = when {
        !enabled -> colors.cardBorder
        isPrimary -> Color.Transparent
        else -> colors.cardBorder
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(targetBg)
            .border(1.dp, targetBorder, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                icon()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                color = targetTextColor,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }
    }
}

/**
 * Huy hiệu trạng thái dạng con nhộng (Pill Badge) bo tròn mềm mại chuẩn Samsung Health.
 */
@Composable
fun OneUiPillBadge(
    text: String,
    backgroundColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(backgroundColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Thanh tiêu đề lớn One UI (One UI Collapsible Large Header)
 * Giúp người dùng dễ dàng thao tác bằng một tay trên màn hình lớn.
 */
@Composable
fun OneUiLargeHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    val colors = OneUiTheme.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp)
    ) {
        Text(
            text = title,
            color = colors.textPrimary,
            fontSize = 27.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.5).sp
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.textSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/**
 * Bộ Vector Icon y tế chuyên nghiệp vẽ bằng Canvas cho Bottom Navigation Bar
 */
@Composable
fun EcgPulseIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        val path = Path().apply {
            moveTo(w * 0.05f, h * 0.52f)
            lineTo(w * 0.28f, h * 0.52f)
            lineTo(w * 0.38f, h * 0.22f)
            lineTo(w * 0.52f, h * 0.85f)
            lineTo(w * 0.65f, h * 0.38f)
            lineTo(w * 0.74f, h * 0.52f)
            lineTo(w * 0.95f, h * 0.52f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun HistoryChartIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        val barWidth = w * 0.20f
        val gap = w * 0.13f

        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.45f),
            size = Size(barWidth, h * 0.45f),
            cornerRadius = CornerRadius(4f, 4f)
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f + barWidth + gap, h * 0.20f),
            size = Size(barWidth, h * 0.70f),
            cornerRadius = CornerRadius(4f, 4f)
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f + (barWidth + gap) * 2, h * 0.35f),
            size = Size(barWidth, h * 0.55f),
            cornerRadius = CornerRadius(4f, 4f)
        )
    }
}

@Composable
fun SettingsGearIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)

        drawCircle(
            color = color,
            radius = w * 0.20f,
            center = center,
            style = Stroke(width = 2.2f)
        )
        drawCircle(
            color = color,
            radius = w * 0.38f,
            center = center,
            style = Stroke(
                width = 2.2f,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f, 6f), 0f)
            )
        )
    }
}

/**
 * Hiển thị danh sách huy hiệu triệu chứng người dùng ghi nhận sau khi đo (Symptom Badges)
 * Tự động xuống dòng bằng FlowRow, không bao giờ bị tràn mép màn hình.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SymptomBadgesRow(
    symptoms: List<String>,
    modifier: Modifier = Modifier
) {
    if (symptoms.isEmpty()) return
    val colors = OneUiTheme.colors

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        symptoms.forEach { symptom ->
            val isUrgent = symptom.contains("Tức ngực") || symptom.contains("Đau ngực") || symptom.contains("Khó thở")
            val isNone = symptom.contains("Không có triệu chứng")
            val bg = when {
                isUrgent -> colors.alertBg
                isNone -> colors.cardSubtle
                else -> colors.vitalCyanBg
            }
            val textColor = when {
                isUrgent -> colors.alert
                isNone -> colors.textSecondary
                else -> colors.vitalCyan
            }
            val icon = when {
                isUrgent -> "⚠️ "
                isNone -> "✓ "
                else -> "🩺 "
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$icon$symptom",
                    color = textColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}