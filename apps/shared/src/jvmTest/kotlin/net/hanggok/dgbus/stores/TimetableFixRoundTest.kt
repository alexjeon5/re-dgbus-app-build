package net.hanggok.dgbus.stores

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.api.createHttpClient
import net.hanggok.dgbus.store.DepartureState
import net.hanggok.dgbus.store.TimetableRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

class TimetableFixRoundTest {
    private class FixedClock(val millis: Long) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
    }

    private val body = """{"service":true,"times":["14:00"]}"""

    /** An api whose requests wait for [gate]; [calls] counts the requests that reached the engine. */
    private fun gatedApi(gate: CompletableDeferred<Unit>, calls: AtomicInteger): DgbusApi {
        val config = DgbusConfig(baseUrl = "https://example.test")
        val engine = MockEngine {
            calls.incrementAndGet()
            gate.await()
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return DgbusApi(createHttpClient(config, engine = engine), config)
    }

    @Test
    fun cancellingTheCallerThatStartedTheRequestDoesNotAbortTheOtherAwaiters() = runTest {
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val tt = TimetableRepository(gatedApi(gate, calls), FixedClock(kst("2026-10-18T10:00:00")))
        val first = async { tt.state("326", "R", "0") }
        runCurrent()
        val second = async { tt.state("326", "R", "0") }
        awaitEngine { calls.get() == 1 }
        first.cancelAndJoin()
        gate.complete(Unit)
        awaitEngine { second.isCompleted }
        assertEquals(DepartureState.Upcoming("14:00"), second.await())
        assertEquals(1, calls.get(), "the shared request is not repeated")
    }

    @Test
    fun theTodayLookupSurvivesTheCancelledStarterToo() = runTest {
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val config = DgbusConfig(baseUrl = "https://example.test")
        val engine = MockEngine {
            calls.incrementAndGet()
            gate.await()
            respond("""{"today":{"service":true}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val tt = TimetableRepository(DgbusApi(createHttpClient(config, engine = engine), config), FixedClock(kst("2026-10-18T10:00:00")))
        val first = async { tt.loadToday("326") }
        runCurrent()
        val second = async { tt.loadToday("326") }
        awaitEngine { calls.get() == 1 }
        first.cancelAndJoin()
        gate.complete(Unit)
        awaitEngine { second.isCompleted }
        assertEquals(true, second.await()?.service)
        assertEquals(1, calls.get())
    }
}
