package net.hanggok.dgbus.store

import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs a state update that Swift can trigger synchronously (a store intent). On Kotlin/Native an
 * exception escaping a call from Swift is "undeclared" and aborts the whole app
 * (`Kotlin_ObjCExport_trapOnUndeclaredException`), while the JVM only fails the call. A failed
 * update therefore keeps the previous state; the next update (live frame, GPS fix) retries.
 */
internal inline fun swiftSafe(block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        recordSwiftSafeError(e)
    }
}

internal fun recordSwiftSafeError(e: Throwable) {
    lastSwiftSafeError = e.stackTraceToString().lineSequence().take(12).joinToString("\n")
}

/** The last swallowed failure with the top of its stack (shown in the app's settings footer for bug reports). */
var lastSwiftSafeError: String? = null
    internal set
