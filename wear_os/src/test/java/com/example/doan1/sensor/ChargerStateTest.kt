package com.example.doan1.sensor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargerStateTest {

    /** Trạng thái pin hệ thống đang lưu; cập nhật chậm hơn thông báo cắm, rút sạc vài chục ms */
    private var systemSaysPlugged = false
    private var nowMs = 1_000L
    private val charger = ChargerState(readSystem = { systemSaysPlugged }, nowMs = { nowMs })

    @Test
    fun beforeAnyPowerEventTheSystemAnswers() {
        assertFalse(charger.isCharging())
        systemSaysPlugged = true
        assertTrue(charger.isCharging())
    }

    @Test
    fun unpluggingIsBelievedEvenWhileTheSystemStillSaysPlugged() {
        systemSaysPlugged = true
        charger.onPowerEvent(plugged = false)
        assertFalse("Vừa rút sạc mà vẫn coi là đang sạc thì nút Đo ECG bị khóa", charger.isCharging())
        nowMs += 66
        assertFalse(charger.isCharging())
    }

    @Test
    fun pluggingInIsBelievedEvenWhileTheSystemStillSaysUnplugged() {
        charger.onPowerEvent(plugged = true)
        assertTrue(charger.isCharging())
    }

    @Test
    fun theLatestPowerEventWins() {
        charger.onPowerEvent(plugged = true)
        nowMs += 500
        charger.onPowerEvent(plugged = false)
        assertFalse(charger.isCharging())
    }

    @Test
    fun longAfterAnEventTheSystemAnswersAgain() {
        // App bị đóng băng ở nền có thể lỡ một thông báo cắm sạc, nên không tin thông báo cũ mãi
        charger.onPowerEvent(plugged = false)
        systemSaysPlugged = true
        nowMs += ChargerState.EVENT_TRUST_MS
        assertTrue(charger.isCharging())
    }
}
