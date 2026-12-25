package com.example.doan1.sensor

/**
 * Đồng hồ có đang sạc hay không. Trạng thái pin mà hệ thống lưu cập nhật chậm hơn thông báo cắm, rút sạc vài chục ms: hỏi lại
 * ngay khi vừa rút sạc sẽ nhận câu trả lời cũ "đang sạc" và nút Đo ECG bị khóa tới khi mở lại app. Vì vậy trong
 * [EVENT_TRUST_MS] sau thông báo thì tin thông báo; ngoài khoảng đó hỏi hệ thống, phòng khi app ở nền lỡ một thông báo.
 *
 * @param readSystem trạng thái pin hệ thống đang lưu
 * @param nowMs đồng hồ chỉ tăng, không đổi theo giờ hệ thống
 */
class ChargerState(private val readSystem: () -> Boolean, private val nowMs: () -> Long) {

    private class PowerEvent(val plugged: Boolean, val atMs: Long)

    @Volatile
    private var lastEvent: PowerEvent? = null

    fun onPowerEvent(plugged: Boolean) {
        lastEvent = PowerEvent(plugged, nowMs())
    }

    fun isCharging(): Boolean {
        val event = lastEvent
        return if (event != null && nowMs() - event.atMs < EVENT_TRUST_MS) event.plugged else readSystem()
    }

    companion object {
        const val EVENT_TRUST_MS = 5_000L
    }
}
