package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NoticeKind { Alert, Prompt, Toast, Update, Status }

data class Notice(val kind: NoticeKind, val key: String, val text: String, val sub: String? = null, val actions: List<String> = emptyList())

/** One notice bar: priority Alert > Prompt > Toast (3.8 s) > Update > Status. STUB. */
class NoticeCenter internal constructor(private val nowMs: () -> Long = { 0L }) {
    private val _current = MutableStateFlow<Notice?>(null)
    val current: StateFlow<Notice?> = _current.asStateFlow()
    fun show(n: Notice) {}
    fun clear(key: String) {}
    /** Advance time (expires toasts); the UI calls it about once per second. */
    fun tick() {}
}
