package com.example.mobile_app.ui.theme

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.*
import org.junit.Test

class OneUiThemeTest {
    @Test
    fun testSamsungHealthBrandColorsDefined() {
        assertEquals(0xFFFA5A32.toInt(), SamsungEcgCoralLight.toArgb())
        assertEquals(0xFFFA7252.toInt(), SamsungEcgCoralDark.toArgb())
        assertEquals(0xFF121316.toInt(), OneUiBgDark.toArgb())
        assertEquals(0xFFF4F6F8.toInt(), OneUiBgLight.toArgb())
    }

    @Test
    fun testSemanticColorsDefined() {
        assertEquals(0xFF039855.toInt(), OneUiSuccessLight.toArgb())
        assertEquals(0xFFD92D20.toInt(), OneUiAlertLight.toArgb())
        assertEquals(0xFF101828.toInt(), OneUiTextPrimaryLight.toArgb())
        assertEquals(0xFFF1F5F9.toInt(), OneUiTextPrimaryDark.toArgb())
        assertEquals(0xFF0284C7.toInt(), OneUiCyanLight.toArgb())
        assertEquals(0xFF38BDF8.toInt(), OneUiCyanDark.toArgb())
    }
}
