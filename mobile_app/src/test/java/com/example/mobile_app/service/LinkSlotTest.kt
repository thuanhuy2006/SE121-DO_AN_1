package com.example.mobile_app.service

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.IOException

class LinkSlotTest {
    private class Link : Closeable {
        var isOpen = true
        override fun close() { isOpen = false }
    }

    private val slot = LinkSlot<Link> { it.isOpen }

    @Test
    fun aSecondAttemptAtTheSameTimeDoesNotLoseTheWorkingLink() = runBlocking {
        // Mở app là quét hai lần: đồng hồ chỉ nhận một kết nối, lần thứ hai hỏng. Trước đây lần hỏng xóa luôn đường nối
        // đang tốt, nên app vẫn báo "Đã kết nối" mà lệnh đổi model gửi đi không tới đồng hồ.
        val good = Link()
        val first = async { slot.connect("watch") { delay(20); good } }
        val second = async { runCatching { slot.connect("watch") { delay(40); throw IOException("đang bận") } } }
        first.await(); second.await()
        assertSame(good, slot.current)
        assertTrue(good.isOpen)
    }

    @Test
    fun reusesTheOpenLinkToTheSameWatch() = runBlocking {
        val link = Link()
        assertTrue(slot.connect("watch") { link })
        assertFalse(slot.connect("watch") { Link() })
        assertSame(link, slot.current)
    }

    @Test
    fun opensAgainWhenTheLinkIsDeadOrTheWatchIsDifferent() = runBlocking {
        val old = Link(); val again = Link(); val other = Link()
        slot.connect("watch") { old }
        old.close()
        assertTrue(slot.connect("watch") { again })
        assertTrue(slot.connect("other") { other })
        assertFalse(again.isOpen)
        assertSame(other, slot.current)
    }

    @Test
    fun aFailedAttemptLeavesNoLinkAndCanBeRetried() = runBlocking {
        assertEquals("hỏng", runCatching { slot.connect("watch") { throw IOException("hỏng") } }.exceptionOrNull()?.message)
        assertNull(slot.current)
        assertTrue(slot.connect("watch") { Link() })
    }

    @Test
    fun anOldReaderCannotCloseTheNewLink() = runBlocking {
        val old = Link(); val new = Link()
        slot.connect("a") { old }
        slot.connect("b") { new }
        assertFalse(slot.closeIfCurrent(old))
        assertTrue(new.isOpen)
        assertTrue(slot.closeIfCurrent(new))
        assertNull(slot.current)
    }
}
