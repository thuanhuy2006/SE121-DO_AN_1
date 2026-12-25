package com.example.mobile_app.ui.components

import androidx.annotation.DrawableRes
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.R
import com.example.mobile_app.ui.theme.OnCoral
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
        isPrimary -> OnCoral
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

/** Dùng khi đang đọc dữ liệu đã lưu, để không ghi nhầm là chưa có kết quả */
@Composable
fun OneUiLoadingIndicator() {
    Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = OneUiTheme.colors.ecgCoral)
    }
}

/** Biểu tượng nét của app (res/drawable/ic_*.xml), tô theo màu truyền vào; chỉ để minh họa vì luôn đi kèm chữ */
@Composable
fun AppIcon(@DrawableRes icon: Int, color: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    Icon(painter = painterResource(icon), contentDescription = null, tint = color, modifier = modifier.size(size))
}

/** Mũi tên báo mục đang mở hay thu gọn */
@Composable
fun ExpandIcon(isExpanded: Boolean) {
    AppIcon(if (isExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, OneUiTheme.colors.textMuted, size = 20.dp)
}

/** Một dòng cài đặt: biểu tượng, tên, một dòng phụ (nếu có) và phần bên phải */
@Composable
fun SettingRow(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    subtitleColor: Color = OneUiTheme.colors.textSecondary,
    iconColor: Color = OneUiTheme.colors.textPrimary,
    iconBackground: Color = OneUiTheme.colors.cardSubtle,
    trailing: @Composable () -> Unit = {}
) {
    val colors = OneUiTheme.colors
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(iconBackground),
            contentAlignment = Alignment.Center
        ) {
            AppIcon(icon, iconColor)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, color = subtitleColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        trailing()
    }
}
