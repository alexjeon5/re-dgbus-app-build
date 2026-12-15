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
    lastSwiftSafeError = describeFailure(e)
}

/**
 * Server and network failures are expected (server down, tunnel 502, no signal): one readable line
 * instead of a stack trace. Anything else is a bug and keeps the top of its stack.
 */
internal fun describeFailure(e: Throwable): String {
    if (e is net.hanggok.dgbus.api.DgbusHttpException) {
        return if (e.status >= 500) "서버 응답 오류 (HTTP ${e.status})" else "요청 거절 (HTTP ${e.status}) ${e.message.orEmpty()}".trim()
    }
    val name = e::class.simpleName.orEmpty()
    if ("IOException" in name || "Timeout" in name || "Darwin" in name || "Socket" in name || "Connect" in name) {
        return "서버 연결 실패: ${e.message ?: name}"
    }
    return e.stackTraceToString().lineSequence().take(12).joinToString("\n")
}

/** The last swallowed failure with the top of its stack (shown in the app's settings footer for bug reports). */
var lastSwiftSafeError: String? = null
    internal set
