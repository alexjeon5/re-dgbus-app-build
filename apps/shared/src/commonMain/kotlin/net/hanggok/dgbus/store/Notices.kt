package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

enum class NoticeKind { Alert, Prompt, Toast, Update, Status }

data class Notice(val kind: NoticeKind, val key: String, val text: String, val sub: String? = null, val actions: List<String> = emptyList())

/** Read-only view of [source] through [transform], always current: no coroutine scope needed. */
internal class ProjectedStateFlow<S, T>(private val source: StateFlow<S>, private val transform: (S) -> T) : StateFlow<T> {
    override val value: T get() = transform(source.value)
    override val replayCache: List<T> get() = listOf(value)
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        source.map(transform).distinctUntilChanged().collect(collector)
        error("a StateFlow never completes")
    }
}

internal fun systemNowMs(): Long = Clock.System.now().toEpochMilliseconds()

/** One notice bar: priority Alert > Prompt > Toast (3.8 s) > Update > Status (web `showNotice`). One notice per kind. */
class NoticeCenter internal constructor(private val nowMs: () -> Long = ::systemNowMs) {
    private data class Core(
        val slots: Map<NoticeKind, Notice> = emptyMap(),
        val toastUntil: Long = 0L,
        val riding: Boolean = false,
    ) {
        val current: Notice?
            get() = NoticeKind.entries.firstOrNull { k -> slots[k] != null && !(k == NoticeKind.Update && riding) }?.let { slots[it] }
    }

    private val core = MutableStateFlow(Core())

    val current: StateFlow<Notice?> = ProjectedStateFlow(core) { it.current }

    /** While true the Update notice is hidden but kept (a reload would lose the ride). */
    var riding: Boolean
        get() = core.value.riding
        set(value) {
            core.update { it.copy(riding = value) }
        }

    fun show(n: Notice) {
        val until = if (n.kind == NoticeKind.Toast) nowMs() + TOAST_MS else null
        core.update { it.copy(slots = it.slots + (n.kind to n), toastUntil = until ?: it.toastUntil) }
    }

    fun clear(key: String) {
        core.update { c ->
            if (c.slots.none { it.value.key == key }) c else c.copy(slots = c.slots.filterValues { it.key != key })
        }
    }

    /** Advance time (expires toasts); the UI calls it about once per second. */
    fun tick() {
        val now = nowMs()
        core.update { c ->
            if (c.slots.containsKey(NoticeKind.Toast) && now >= c.toastUntil) c.copy(slots = c.slots - NoticeKind.Toast) else c
        }
    }

    private companion object {
        const val TOAST_MS = 3800L
    }
}
