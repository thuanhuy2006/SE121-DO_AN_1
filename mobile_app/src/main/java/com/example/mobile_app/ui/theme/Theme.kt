package com.example.mobile_app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColorScheme = lightColorScheme(
    primary = VitalCyan,
    onPrimary = Color.White,
    primaryContainer = VitalCyanLight,
    onPrimaryContainer = VitalCyan,
    secondary = HealthyGreen,
    onSecondary = Color.White,
    tertiary = WarningOrange,
    background = MedicalWhiteBg,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = CardSurfaceSubtle,
    onSurfaceVariant = TextSecondary,
    outline = CardBorder
)

@Composable
fun DoAn1Theme(
    // Tông màu chủ đạo là trắng sáng chuẩn y tế theo yêu cầu
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        typography = Typography,
        content = content
    )
}