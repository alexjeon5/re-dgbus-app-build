package net.hanggok.dgbus.android

import androidx.compose.ui.unit.dp
import net.hanggok.dgbus.android.ui.NoticeActions
import net.hanggok.dgbus.android.ui.noticeIsWide
import net.hanggok.dgbus.android.ui.noticeToShow
import net.hanggok.dgbus.android.ui.noticeTopOffset
import net.hanggok.dgbus.store.Notice
import net.hanggok.dgbus.store.NoticeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeHostTest {
    @Test
    fun urgentNoticesCoverTheTopEdgeShortOnesSitUnderTheSearchBarOnPhones() {
        assertEquals(12.dp, noticeTopOffset(NoticeKind.Alert, phone = true))
        assertEquals(12.dp, noticeTopOffset(NoticeKind.Prompt, phone = true))
        assertEquals(64.dp, noticeTopOffset(NoticeKind.Toast, phone = true))
        assertEquals(64.dp, noticeTopOffset(NoticeKind.Update, phone = true))
        assertEquals(64.dp, noticeTopOffset(NoticeKind.Status, phone = true))
        NoticeKind.entries.forEach { assertEquals(12.dp, noticeTopOffset(it, phone = false)) }
    }

    @Test
    fun onlyAlertAndPromptAreTheWideCard() {
        assertTrue(noticeIsWide(NoticeKind.Alert))
        assertTrue(noticeIsWide(NoticeKind.Prompt))
        assertFalse(noticeIsWide(NoticeKind.Toast))
        assertFalse(noticeIsWide(NoticeKind.Status))
        assertFalse(noticeIsWide(NoticeKind.Update))
    }

    @Test
    fun theRidePromptIsLeftToTheRouteScreenCard() {
        val prompt = Notice(NoticeKind.Prompt, "ride-prompt", "401 · 1234 에 타셨나요?")
        val alert = Notice(NoticeKind.Alert, "ride-alert", "다음 정류장에서 내리세요")
        assertNull(noticeToShow(prompt))
        assertEquals(alert, noticeToShow(alert))
        assertNull(noticeToShow(null))
    }

    @Test
    fun actionRegistryDispatchesToTheLatestHandlerUntilItUnregisters() {
        val actions = NoticeActions()
        val seen = mutableListOf<String>()
        assertFalse(actions.dispatch("ride-prompt", "아니요"))
        val off = actions.register("ride-prompt") { seen += "a:$it" }
        assertTrue(actions.dispatch("ride-prompt", "아니요"))
        val offB = actions.register("ride-prompt") { seen += "b:$it" }
        off() // the older registration must not remove the newer handler
        assertTrue(actions.dispatch("ride-prompt", "네"))
        offB()
        assertFalse(actions.dispatch("ride-prompt", "네"))
        assertEquals(listOf("a:아니요", "b:네"), seen)
    }
}
