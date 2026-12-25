package com.example.mobile_app.service

/** Việc điện thoại làm tiếp sau khi gửi lệnh đổi model sang đồng hồ */
enum class ModelSwitchStep { WAIT, FINISHED, SEND_FILE, NO_REPLY }

object ModelSwitchRules {
    /** Đồng hồ thường trả lời trong 0,6 giây; quá chừng này là app trên đồng hồ không mở */
    const val REPLY_TIMEOUT_MS = 5_000L

    /** Chỉ gửi file khi đồng hồ nói chưa có model (NEED_OTA). Đồng hồ im lặng thì gửi file cũng không ai nhận. */
    fun nextStep(replyStatus: String?, hasModelFile: Boolean, waitedMs: Long): ModelSwitchStep = when {
        replyStatus == "SUCCESS" || replyStatus == "ERROR" -> ModelSwitchStep.FINISHED
        replyStatus == "NEED_OTA" && hasModelFile -> ModelSwitchStep.SEND_FILE
        waitedMs >= REPLY_TIMEOUT_MS -> ModelSwitchStep.NO_REPLY
        else -> ModelSwitchStep.WAIT
    }

    /** Cùng một câu trả lời tới qua nhiều kênh, có khi rất muộn: chỉ báo cho yêu cầu còn đang mở */
    fun isReplyFor(requestedModelId: String?, repliedModelId: String): Boolean = requestedModelId == repliedModelId
}
