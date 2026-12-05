package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Runs [action] so that it never runs twice at the same time and always runs once more after
 * every [run] call that arrived while it was busy, without a lock or a suspension point.
 * The caller that finds it idle becomes the owner and repeats until no call arrived meanwhile; a
 * caller that loses the race returns at once and its change is picked up by the owner. [action]
 * must read the latest state itself.
 */
internal class Serialized(private val action: () -> Unit) {
    /** 0 idle, 1 running, 2 running and a call arrived meanwhile. */
    private val gate = MutableStateFlow(0)

    fun run() {
        if (gate.getAndUpdate { if (it == 0) 1 else 2 } != 0) return
        try {
            do {
                gate.value = 1
                action()
            } while (!gate.compareAndSet(1, 0))
        } catch (e: Throwable) {
            gate.value = 0
            throw e
        }
    }
}
