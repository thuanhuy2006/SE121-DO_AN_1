package com.example.mobile_app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSwitchRulesTest {
    private val late = ModelSwitchRules.REPLY_TIMEOUT_MS

    @Test
    fun waitsForTheWatchToAnswer() {
        assertEquals(ModelSwitchStep.WAIT, ModelSwitchRules.nextStep(null, hasModelFile = true, waitedMs = 0))
        assertEquals(ModelSwitchStep.WAIT, ModelSwitchRules.nextStep(null, hasModelFile = true, waitedMs = late - 1))
    }

    @Test
    fun silenceIsNotAMissingModel() {
        // Đồng hồ im lặng vì app chưa mở: gửi cả file model chỉ làm người dùng chờ thêm 15 giây rồi vẫn lỗi
        assertEquals(ModelSwitchStep.NO_REPLY, ModelSwitchRules.nextStep(null, hasModelFile = true, waitedMs = late))
        assertEquals(ModelSwitchStep.NO_REPLY, ModelSwitchRules.nextStep(null, hasModelFile = false, waitedMs = late))
    }

    @Test
    fun sendsTheFileOnlyWhenTheWatchAsksForIt() {
        assertEquals(ModelSwitchStep.SEND_FILE, ModelSwitchRules.nextStep("NEED_OTA", hasModelFile = true, waitedMs = 100))
        assertEquals(ModelSwitchStep.NO_REPLY, ModelSwitchRules.nextStep("NEED_OTA", hasModelFile = false, waitedMs = late))
    }

    @Test
    fun anAnswerEndsTheWait() {
        assertEquals(ModelSwitchStep.FINISHED, ModelSwitchRules.nextStep("SUCCESS", hasModelFile = true, waitedMs = late))
        assertEquals(ModelSwitchStep.FINISHED, ModelSwitchRules.nextStep("ERROR", hasModelFile = true, waitedMs = 100))
    }

    @Test
    fun ignoresAnswersForAnotherOrFinishedRequest() {
        assertTrue(ModelSwitchRules.isReplyFor("ecg_tiny_cnn", "ecg_tiny_cnn"))
        assertFalse(ModelSwitchRules.isReplyFor("ecg_tiny_cnn", "ecg_1d_cnn"))
        // Đã bấm "Hoàn tất": bản sao của cùng câu trả lời tới qua kênh khác không được mở lại thông báo
        assertFalse(ModelSwitchRules.isReplyFor(null, "ecg_tiny_cnn"))
    }
}
