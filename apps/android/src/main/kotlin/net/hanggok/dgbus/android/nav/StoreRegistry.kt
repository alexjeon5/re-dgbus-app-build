package net.hanggok.dgbus.android.nav

/**
 * Reference-counted store cache owned above composition.
 *
 * - [getOrCreate] returns or creates the cached store without starting it.
 * - [acquire] increments the active holder count and calls [start] on the 0 -> 1 transition.
 * - [release] decrements the active holder count and calls [stop] on the 1 -> 0 transition,
 *   keeping the instance cached so re-entering a screen preserves its state.
 * - [retainOnly] drops unheld cached stores whose keys are not in [keys], stopping only if started.
 * - [clear] stops every started store exactly once and empties the cache.
 */
class StoreRegistry<S : Any>(
    private val start: (S) -> Unit,
    private val stop: (S) -> Unit,
) {
    private class Entry<S : Any>(
        val store: S,
        var holders: Int = 0,
        var started: Boolean = false,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<S>>()

    fun getOrCreate(key: String, factory: () -> S): S = synchronized(lock) {
        entries.getOrPut(key) { Entry(factory()) }.store
    }

    fun acquire(key: String, factory: () -> S): S {
        var toStart: S? = null
        val store = synchronized(lock) {
            val entry = entries.getOrPut(key) { Entry(factory()) }
            entry.holders += 1
            if (!entry.started) {
                entry.started = true
                toStart = entry.store
            }
            entry.store
        }
        toStart?.let(start)
        return store
    }

    fun release(key: String) {
        var toStop: S? = null
        synchronized(lock) {
            val entry = entries[key] ?: return
            if (entry.holders <= 0) return
            entry.holders -= 1
            if (entry.holders == 0 && entry.started) {
                entry.started = false
                toStop = entry.store
            }
        }
        toStop?.let(stop)
    }

    fun retainOnly(keys: Set<String>) {
        val toStop = mutableListOf<S>()
        synchronized(lock) {
            val iterator = entries.iterator()
            while (iterator.hasNext()) {
                val (key, entry) = iterator.next()
                if (key !in keys && entry.holders == 0) {
                    if (entry.started) {
                        entry.started = false
                        toStop += entry.store
                    }
                    iterator.remove()
                }
            }
        }
        toStop.forEach(stop)
    }

    fun clear() {
        val toStop = mutableListOf<S>()
        synchronized(lock) {
            for (entry in entries.values) {
                if (entry.started) {
                    entry.started = false
                    toStop += entry.store
                }
                entry.holders = 0
            }
            entries.clear()
        }
        toStop.forEach(stop)
    }

    fun contains(key: String): Boolean = synchronized(lock) { key in entries }

    fun size(): Int = synchronized(lock) { entries.size }

    fun holderCount(key: String): Int = synchronized(lock) { entries[key]?.holders ?: 0 }
}
