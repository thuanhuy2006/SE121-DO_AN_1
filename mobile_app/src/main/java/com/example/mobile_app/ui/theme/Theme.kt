package com.example.mobile_app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class OneUiColors(
    val isDark: Boolean,
    val background: Color,
    val cardBg: Color,
    val cardSubtle: Color,
    val cardBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val ecgCoral: Color,
    val ecgCoralBg: Color,
    val success: Color,
    val successBg: Color,
    val alert: Color,
    val alertBg: Color,
    val warning: Color,
    val warningBg: Color,
    val purple: Color,
    val purpleBg: Color,
    val vitalCyan: Color,
    val vitalCyanBg: Color,
    val ecgGridMajor: Color,
    val ecgGridMinor: Color,
    val ecgPaperBg: Color
)

val OneUiLightPalette = OneUiColors(
    isDark = false,
    background = OneUiBgLight,
    cardBg = OneUiCardLight,
    cardSubtle = OneUiCardSubtleLight,
    cardBorder = OneUiCardBorderLight,
    textPrimary = OneUiTextPrimaryLight,
    textSecondary = OneUiTextSecondaryLight,
    textMuted = OneUiTextMutedLight,
    ecgCoral = SamsungEcgCoralLight,
    ecgCoralBg = SamsungEcgCoralLightBg,
    success = OneUiSuccessLight,
    successBg = OneUiSuccessBgLight,
    alert = OneUiAlertLight,
    alertBg = OneUiAlertBgLight,
    warning = OneUiWarningLight,
    warningBg = OneUiWarningBgLight,
    purple = OneUiPurpleLight,
    purpleBg = OneUiPurpleBgLight,
    vitalCyan = OneUiCyanLight,
    vitalCyanBg = OneUiCyanBgLight,
    ecgGridMajor = EcgPaperGridLight,
    ecgGridMinor = EcgPaperSubGridLight,
    ecgPaperBg = EcgPaperBgLight
)

val OneUiDarkPalette = OneUiColors(
    isDark = true,
    background = OneUiBgDark,
    cardBg = OneUiCardDark,
    cardSubtle = OneUiCardSubtleDark,
    cardBorder = OneUiCardBorderDark,
    textPrimary = OneUiTextPrimaryDark,
    textSecondary = OneUiTextSecondaryDark,
    textMuted = OneUiTextMutedDark,
    ecgCoral = SamsungEcgCoralDark,
    ecgCoralBg = SamsungEcgCoralDarkBg,
    success = OneUiSuccessDark,
    successBg = OneUiSuccessBgDark,
    alert = OneUiAlertDark,
    alertBg = OneUiAlertBgDark,
    warning = OneUiWarningDark,
    warningBg = OneUiWarningBgDark,
    purple = OneUiPurpleDark,
    purpleBg = OneUiPurpleBgDark,
    vitalCyan = OneUiCyanDark,
    vitalCyanBg = OneUiCyanBgDark,
    ecgGridMajor = EcgPaperGridDark,
    ecgGridMinor = EcgPaperSubGridDark,
    ecgPaperBg = EcgPaperBgDark
)

val LocalOneUiColors = staticCompositionLocalOf { OneUiLightPalette }

object OneUiTheme {
    val colors: OneUiColors
        @Composable
        get() = LocalOneUiColors.current
}

private val LightColorScheme = lightColorScheme(
    primary = SamsungEcgCoralLight,
    onPrimary = Color.White,
    primaryContainer = SamsungEcgCoralLightBg,
    onPrimaryContainer = SamsungEcgCoralLight,
    secondary = OneUiSuccessLight,
    onSecondary = Color.White,
    tertiary = OneUiWarningLight,
    background = OneUiBgLight,
    onBackground = OneUiTextPrimaryLight,
    surface = OneUiCardLight,
    onSurface = OneUiTextPrimaryLight,
    surfaceVariant = OneUiCardSubtleLight,
    onSurfaceVariant = OneUiTextSecondaryLight,
    outline = OneUiCardBorderLight
)

private val DarkColorScheme = darkColorScheme(
    primary = SamsungEcgCoralDark,
    onPrimary = Color.Black,
    primaryContainer = SamsungEcgCoralDarkBg,
    onPrimaryContainer = SamsungEcgCoralDark,
    secondary = OneUiSuccessDark,
    onSecondary = Color.Black,
    tertiary = OneUiWarningDark,
    background = OneUiBgDark,
    onBackground = OneUiTextPrimaryDark,
    surface = OneUiCardDark,
    onSurface = OneUiTextPrimaryDark,
    surfaceVariant = OneUiCardSubtleDark,
    onSurfaceVariant = OneUiTextSecondaryDark,
    outline = OneUiCardBorderDark
)

@Composable
fun DoAn1Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val oneUiColors = if (darkTheme) OneUiDarkPalette else OneUiLightPalette
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalOneUiColors provides oneUiColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
