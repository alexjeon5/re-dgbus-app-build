package net.hanggok.dgbus.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NoticeCenterTest {
    private var now = 0L
    private val nc = NoticeCenter { now }

    private fun n(kind: NoticeKind, key: String = kind.name) = Notice(kind, key, kind.name)

    @Test
    fun priorityOrder() {
        nc.show(n(NoticeKind.Status))
        assertEquals(NoticeKind.Status, nc.current.value?.kind)
        nc.show(n(NoticeKind.Update))
        assertEquals(NoticeKind.Update, nc.current.value?.kind)
        nc.show(n(NoticeKind.Toast))
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
        nc.show(n(NoticeKind.Prompt))
        assertEquals(NoticeKind.Prompt, nc.current.value?.kind)
        nc.show(n(NoticeKind.Alert))
        assertEquals(NoticeKind.Alert, nc.current.value?.kind)
        nc.clear("Alert")
        assertEquals(NoticeKind.Prompt, nc.current.value?.kind)
        nc.clear("Prompt")
        nc.clear("Toast")
        assertEquals(NoticeKind.Update, nc.current.value?.kind)
        nc.clear("Update")
        assertEquals(NoticeKind.Status, nc.current.value?.kind)
        nc.clear("Status")
        assertNull(nc.current.value)
    }

    @Test
    fun toastExpiresAfter3800ms() {
        nc.show(n(NoticeKind.Status))
        nc.show(n(NoticeKind.Toast))
        now = 3799
        nc.tick()
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
        now = 3800
        nc.tick()
        assertEquals(NoticeKind.Status, nc.current.value?.kind)
    }

    @Test
    fun newToastRestartsTimer() {
        nc.show(n(NoticeKind.Toast))
        now = 3000
        nc.show(Notice(NoticeKind.Toast, "toast", "second"))
        now = 6000
        nc.tick()
        assertEquals("second", nc.current.value?.text)
        now = 6800
        nc.tick()
        assertNull(nc.current.value)
    }

    @Test
    fun updateHiddenWhileRidingButKept() {
        nc.show(n(NoticeKind.Update))
        nc.show(n(NoticeKind.Status))
        nc.riding = true
        assertEquals(NoticeKind.Status, nc.current.value?.kind)
        nc.riding = false
        assertEquals(NoticeKind.Update, nc.current.value?.kind)
    }

    @Test
    fun clearUnknownKeyIsNoop() {
        nc.show(n(NoticeKind.Prompt))
        nc.clear("zzz")
        assertEquals(NoticeKind.Prompt, nc.current.value?.kind)
    }
}
