package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NoticeKind { Alert, Prompt, Toast, Update, Status }

data class Notice(val kind: NoticeKind, val key: String, val text: String, val sub: String? = null, val actions: List<String> = emptyList())

/** One notice bar: priority Alert > Prompt > Toast (3.8 s) > Update > Status (web `showNotice`). One notice per kind. */
class NoticeCenter internal constructor(private val nowMs: () -> Long = { 0L }) {
    private val slots = HashMap<NoticeKind, Notice>()
    private var toastUntil = 0L

    private val _current = MutableStateFlow<Notice?>(null)
    val current: StateFlow<Notice?> = _current.asStateFlow()

    /** While true the Update notice is hidden but kept (a reload would lose the ride). */
    var riding: Boolean = false
        set(value) {
            field = value
            publish()
        }

    fun show(n: Notice) {
        if (n.kind == NoticeKind.Toast) toastUntil = nowMs() + TOAST_MS
        slots[n.kind] = n
        publish()
    }

    fun clear(key: String) {
        val kinds = slots.filterValues { it.key == key }.keys
        if (kinds.isEmpty()) return
        kinds.forEach { slots.remove(it) }
        publish()
    }

    /** Advance time (expires toasts); the UI calls it about once per second. */
    fun tick() {
        if (slots.containsKey(NoticeKind.Toast) && nowMs() >= toastUntil) {
            slots.remove(NoticeKind.Toast)
            publish()
        }
    }

    private fun publish() {
        _current.value = NoticeKind.entries.firstOrNull { k -> slots[k] != null && !(k == NoticeKind.Update && riding) }
            ?.let { slots[it] }
    }

    private companion object {
        const val TOAST_MS = 3800L
    }
}
