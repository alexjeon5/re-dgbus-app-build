package net.hanggok.dgbus.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.V1Fetcher
import net.hanggok.dgbus.api.DgbusHttpException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val HELLO =
    """{"type":"hello","protocol":2,"minProtocol":2,"build":"0123456789ab","heartbeat":30,"idleTimeout":90,
        "limits":{"maxSubs":8,"maxRoutes":48,"maxMessageBytes":4096,"subBurst":10,"subPerSec":2}}"""

private class FakeWs(sendHello: Boolean = true) : WsSession {
    private val incoming = Channel<String>(Channel.UNLIMITED)
    val sent = mutableListOf<JsonObject>()
    var closed = false
    var code: Int? = null

    /** close() / send() never return (a dead TCP connection that cannot flush). */
    var hangClose = false
    var hangSend = false

    init {
        if (sendHello) push(HELLO)
    }

    fun push(json: String) {
        incoming.trySend(json)
    }

    /** The server closes the socket (optionally with a close code). */
    fun serverClose(closeCode: Int? = null) {
        code = closeCode
        incoming.close()
    }

    fun sentOfType(type: String): List<JsonObject> = sent.filter { (it["type"] as JsonPrimitive).content == type }

    override suspend fun receive(): String? = incoming.receiveCatching().getOrNull()

    override suspend fun send(text: String) {
        if (hangSend) awaitCancellation()
        sent += ContractFiles.parseObject(text)
    }

    override suspend fun closeCode(): Int? = code

    override suspend fun close() {
        closed = true
        incoming.close()
        if (hangClose) awaitCancellation()
    }
}

/** [next] gets the attempt number (0-based); null makes the attempt fail like a refused connection. */
private class FakeConnector(private val clock: () -> Long, private val next: (Int) -> FakeWs?) : WsConnector {
    /** When set, every connect throws it. */
    var failWith: Throwable? = null

    val times = mutableListOf<Long>()
    val urls = mutableListOf<String>()
    val sockets = mutableListOf<FakeWs>()

    override suspend fun connect(url: String): WsSession {
        val n = times.size
        times += clock()
        urls += url
        failWith?.let { throw it }
        val ws = next(n) ?: throw IOException("refused")
        sockets += ws
        return ws
    }
}

private fun snapJson(id: String, gen: Long, seq: Long, vararg vehicleIds: String, reason: String = "sub", kind: String = "routes") =
    """{"type":"snap","id":"$id","gen":$gen,"seq":$seq,"reason":"$reason","kind":"$kind",
        "data":{"updatedAt":1.0,"mode":"precise","message":"","vehicles":[${vehicleIds.joinToString(",") { """{"id":"$it","chunks":[]}""" }}]}}"""

private fun vehicleIds(view: JsonObject): List<String> =
    view["vehicles"]!!.jsonArray.map { (it.jsonObject["id"] as JsonPrimitive).content }

class LiveHubTest {
    private val config = DgbusConfig()
    private val routes = LiveTarget.Routes(listOf(RouteSpec("3000326000")))
    private val noFetch = V1Fetcher { error("polling must not run") }

    private fun TestScope.hub(
        connector: WsConnector,
        fetcher: V1Fetcher = noFetch,
        tuning: HubTuning = HubTuning(jitter = 0.0),
        onAuthRejected: () -> Unit = {},
        wallClock: () -> Long = { currentTime },
        current: () -> DgbusConfig = { config },
    ): LiveHub = LiveHub(
        config = config,
        client = HttpClient(MockEngine { respond("") }),
        fetcher = fetcher,
        scope = backgroundScope,
        connector = connector,
        tuning = tuning,
        timeSource = testTimeSource,
        onAuthRejected = onAuthRejected,
        wallClock = wallClock,
        current = current,
    )

    private suspend fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun helloThenSubThenSnapDeliversTheV1Object() = runTest {
        val ws = FakeWs()
        val conn = FakeConnector({ currentTime }) { ws }
        val hub = hub(conn)
        assertEquals(ConnectionState.Connecting, hub.connection.value)

        val sub = hub.open(routes)
        runCurrent()

        assertEquals(listOf("wss://test.hanggok.net/ws?v=2"), conn.urls)
        assertEquals(ConnectionState.Live, hub.connection.value)
        val msg = ws.sentOfType("sub").single()
        assertEquals("s1", (msg["id"] as JsonPrimitive).content)
        assertEquals(1, (msg["gen"] as JsonPrimitive).content.toInt())
        assertEquals("routes", (msg["target"]!!.jsonObject["kind"] as JsonPrimitive).content)

        ws.push(snapJson("s1", 1, 0, "v1", "v2"))
        runCurrent()
        val view = sub.updates.first()
        assertEquals(listOf("v1", "v2"), vehicleIds(view))
        assertEquals("precise", (view["mode"] as JsonPrimitive).content)
    }

    @Test
    fun pingEveryHeartbeatWhileThePongsKeepTheSocketAlive() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        hub.open(routes)
        runCurrent()
        assertEquals(0, ws.sentOfType("ping").size)

        for (n in 1..4) {
            advance(30_000)
            assertEquals(n, ws.sentOfType("ping").size, "ping $n at ${n * 30} s")
            ws.push("""{"type":"pong"}""")
            runCurrent()
        }
        assertTrue(!ws.closed)
        assertEquals(ConnectionState.Live, hub.connection.value)
    }

    @Test
    fun deadConnectionIsDetectedAfterSixtyFiveSecondsAndReconnects() = runTest {
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { sockets += it } }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        assertEquals(1, sockets.size)

        advance(64_000)
        assertTrue(!sockets[0].closed, "still alive at 64 s")
        assertEquals(ConnectionState.Live, hub.connection.value)
        // pings kept going out even though nothing came back
        assertEquals(2, sockets[0].sentOfType("ping").size)

        advance(1_000)
        assertTrue(sockets[0].closed, "dead at 65 s")
        assertEquals(ConnectionState.Connecting, hub.connection.value)
        assertEquals(1, conn.times.size)

        advance(1_000) // base backoff of 1 s
        assertEquals(2, conn.times.size)
        assertEquals(66_000L, conn.times[1])
        assertEquals(ConnectionState.Live, hub.connection.value)
        // all subscriptions are sent again with a fresh gen
        val resent = sockets[1].sentOfType("sub").single()
        assertEquals("s1", (resent["id"] as JsonPrimitive).content)
        assertEquals(2, (resent["gen"] as JsonPrimitive).content.toInt())
    }

    @Test
    fun reconnectBackoffDoublesUpToTheCap() = runTest {
        val hub = hub(FakeConnector({ currentTime }) { null })
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (1..7).map { hub.backoffMillis(it) })
        val jittery = LiveHub(
            config = config,
            client = HttpClient(MockEngine { respond("") }),
            fetcher = noFetch,
            scope = backgroundScope,
            connector = WsConnector { error("unused") },
            tuning = HubTuning(jitter = 0.2),
            timeSource = testTimeSource,
        )
        repeat(50) {
            val ms = jittery.backoffMillis(3)
            assertTrue(ms in 3_200..4_800, "4 s ± 20 % but was $ms")
        }
    }

    @Test
    fun resyncOnSeqGapWithFreshGenRateLimitedToOnePerSecond() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(routes)
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a", "b"))
        runCurrent()

        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":5,"updatedAt":2.0,"del":["a"]}""")
        runCurrent()
        val resub = ws.sentOfType("sub").last()
        assertEquals(2, ws.sentOfType("sub").size)
        assertEquals(2, (resub["gen"] as JsonPrimitive).content.toInt())
        assertEquals("s1", (resub["id"] as JsonPrimitive).content)
        // the old state stays on screen until the new snap arrives
        assertEquals(listOf("a", "b"), vehicleIds(sub.updates.first()))

        // pushes of the dead generation are ignored, the new snap replaces everything
        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":6,"updatedAt":2.0,"del":["b"]}""")
        ws.push(snapJson("s1", 2, 0, "c"))
        runCurrent()
        assertEquals(listOf("c"), vehicleIds(sub.updates.first()))

        // a second gap right away waits for the one-per-second limit
        ws.push("""{"type":"delta","id":"s1","gen":2,"seq":9,"updatedAt":3.0,"del":["c"]}""")
        runCurrent()
        assertEquals(2, ws.sentOfType("sub").size)
        advance(1_000)
        assertEquals(3, ws.sentOfType("sub").size)
        assertEquals(3, (ws.sentOfType("sub").last()["gen"] as JsonPrimitive).content.toInt())
    }

    @Test
    fun replacesAreCoalescedToTheTrailingEdge() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(LiveTarget.Area(35.87, 128.60, 800.0))
        runCurrent()
        ws.push(snapJson("s1", 1, 0, kind = "area"))
        runCurrent()

        sub.replace(LiveTarget.Area(35.88, 128.60, 800.0))
        sub.replace(LiveTarget.Area(35.89, 128.60, 800.0))
        sub.replace(LiveTarget.Area(35.90, 128.60, 800.0))
        runCurrent()
        assertEquals(1, ws.sentOfType("sub").size, "nothing inside the 1 / subPerSec window")

        advance(500)
        val subs = ws.sentOfType("sub")
        assertEquals(2, subs.size)
        assertEquals(35.90, (subs.last()["target"]!!.jsonObject["lat"] as JsonPrimitive).content.toDouble())
        assertEquals(2, (subs.last()["gen"] as JsonPrimitive).content.toInt())

        // outside the window a replace goes out at once
        advance(2_000)
        sub.replace(LiveTarget.Area(35.91, 128.60, 800.0))
        runCurrent()
        assertEquals(3, ws.sentOfType("sub").size)
    }

    @Test
    fun mergedObjectIsDeliveredAgainEverySecond() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(routes)
        val got = mutableListOf<JsonObject>()
        backgroundScope.launch { sub.updates.collect { got += it } }
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        assertEquals(1, got.size)
        for (n in 1..3) {
            advance(1_000)
            ws.push("""{"type":"pong"}""")
            runCurrent()
            assertEquals(1 + n, got.size)
        }
    }

    @Test
    fun closeSendsUnsubAndEndsTheUpdatesFlow() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(routes)
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        sub.close()
        runCurrent()
        assertEquals("s1", (ws.sentOfType("unsub").single()["id"] as JsonPrimitive).content)
        assertEquals(emptyList(), sub.updates.toList())
    }

    @Test
    fun threeFailedAttemptsFallBackToV1PollingThenTheSocketIsTriedAgainAfterFiveMinutes() = runTest {
        val fetched = mutableListOf<Long>()
        val fetcher = V1Fetcher {
            fetched += currentTime
            ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[{"id":"p1"}]}""")
        }
        val ws = FakeWs()
        // fails three times, the fourth attempt (after 5 minutes) works
        val conn = FakeConnector({ currentTime }) { n -> if (n < 3) null else ws }
        val hub = hub(conn, fetcher)
        val sub = hub.open(routes)

        runCurrent()
        advance(1_000)
        advance(2_000)
        assertEquals(listOf(0L, 1_000L, 3_000L), conn.times)
        assertEquals(ConnectionState.Polling, hub.connection.value)
        assertEquals(listOf("p1"), vehicleIds(sub.updates.first()))

        // routes are polled once a second
        val before = fetched.size
        advance(3_000)
        assertEquals(before + 3, fetched.size)
        assertTrue(fetched.takeLast(4).zipWithNext { a, b -> b - a }.all { it == 1_000L })

        // the socket is tried again after 5 minutes; polling stops once it is up
        advance(300_000 - 3_000)
        assertEquals(4, conn.times.size)
        assertEquals(3_000L + 300_000L, conn.times[3])
        assertEquals(ConnectionState.Live, hub.connection.value)
        val polled = fetched.size
        advance(10_000)
        assertEquals(polled, fetched.size, "polling stopped")
        assertEquals(1, ws.sentOfType("sub").size)
    }

    @Test
    fun stopSubscriptionsArePolledEveryFiveSeconds() = runTest {
        val fetched = mutableListOf<Long>()
        val fetcher = V1Fetcher {
            fetched += currentTime
            ContractFiles.parseObject("""{"bsId":"7001012300"}""")
        }
        val hub = hub(FakeConnector({ currentTime }) { null }, fetcher)
        hub.open(LiveTarget.Stop("7001012300"))
        runCurrent()
        advance(1_000)
        advance(2_000) // third failure: polling starts at 3 s
        val start = fetched.size
        advance(10_000)
        assertEquals(start + 2, fetched.size)
    }

    @Test
    fun failedPollingMeansOffline() = runTest {
        val hub = hub(FakeConnector({ currentTime }) { null }, V1Fetcher { throw IOException("no network") })
        hub.open(routes)
        runCurrent()
        advance(3_000)
        assertEquals(ConnectionState.Offline, hub.connection.value)
    }

    @Test
    fun unsupportedVersionMeansUpdateRequiredAndNoReconnect() = runTest {
        val ws = FakeWs()
        val conn = FakeConnector({ currentTime }) { ws }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        ws.push(
            """{"type":"error","code":"unsupported_version","message":"client protocol 1 is older than minProtocol 2","fatal":true}""",
        )
        ws.serverClose(4426)
        runCurrent()
        assertIs<ConnectionState.UpdateRequired>(hub.connection.value)
        advance(120_000)
        assertEquals(1, conn.times.size)
        assertIs<ConnectionState.UpdateRequired>(hub.connection.value)
    }

    @Test
    fun closeCode4426BeforeHelloMeansUpdateRequired() = runTest {
        val conn = FakeConnector({ currentTime }) { FakeWs(sendHello = false).also { it.serverClose(4426) } }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        assertIs<ConnectionState.UpdateRequired>(hub.connection.value)
        advance(60_000)
        assertEquals(1, conn.times.size)
    }

    @Test
    fun refusedReplaceIsRetriedWhenRateLimited() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(LiveTarget.Area(35.87, 128.60, 800.0))
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a", kind = "area"))
        runCurrent()
        advance(1_000)
        sub.replace(LiveTarget.Area(35.88, 128.60, 800.0))
        runCurrent()
        assertEquals(2, ws.sentOfType("sub").size)
        ws.push("""{"type":"error","code":"rate_limited","message":"sub rate limit","id":"s1","gen":2,"fatal":false}""")
        runCurrent()
        // the old generation keeps running ...
        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":1,"updatedAt":2.0,"add":[{"id":"b"}]}""")
        runCurrent()
        assertEquals(listOf("a", "b"), vehicleIds(sub.updates.first()))
        // ... and the replace is sent again once the window has passed
        advance(500)
        val subs = ws.sentOfType("sub")
        assertEquals(3, subs.size)
        assertEquals(3, (subs.last()["gen"] as JsonPrimitive).content.toInt())
    }

    // --- fix round: blocked sockets ---

    @Test
    fun hubReconnectsEvenWhenCloseOnTheDeadSocketNeverReturns() = runTest {
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { it.hangClose = true; sockets += it } }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        advance(65_000)
        assertTrue(sockets[0].closed, "dead at 65 s, close() was called")
        assertEquals(1, conn.times.size, "close() is still blocked")
        advance(2_000) // close timeout
        advance(1_000) // base backoff
        assertEquals(2, conn.times.size)
        assertEquals(68_000L, conn.times[1])
        assertEquals(ConnectionState.Live, hub.connection.value)
    }

    @Test
    fun aBlockedSendDropsTheSessionInsteadOfStallingTheLoop() = runTest {
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { sockets += it } }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        sockets[0].hangSend = true
        sockets[0].hangClose = true
        advance(30_000) // the ping blocks
        assertEquals(1, conn.times.size)
        advance(5_000) // send timeout
        advance(2_000) // close timeout
        advance(1_000) // backoff
        assertEquals(2, conn.times.size)
        assertEquals(ConnectionState.Live, hub.connection.value)
    }

    @Test
    fun theDeadConnectionFallsBackToPollingWhenTheSocketKeepsBlocking() = runTest {
        val fetcher = V1Fetcher { ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[{"id":"p1"}]}""") }
        // every socket says hello and then drops at once, and its close() hangs
        val conn = FakeConnector({ currentTime }) { FakeWs().also { it.hangClose = true; it.serverClose() } }
        val hub = hub(conn, fetcher)
        val sub = hub.open(routes)
        runCurrent()
        advance(60_000)
        assertEquals(ConnectionState.Polling, hub.connection.value)
        assertEquals(listOf("p1"), vehicleIds(sub.updates.first()))
    }

    // --- fix round: connection failures ---

    @Test
    fun sessionsThatDropRightAfterHelloCountAsFailuresAndFallBackToPolling() = runTest {
        val fetcher = V1Fetcher { ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[]}""") }
        val conn = FakeConnector({ currentTime }) { FakeWs().also { it.serverClose() } }
        val hub = hub(conn, fetcher)
        hub.open(routes)
        runCurrent()
        advance(1_000)
        advance(2_000)
        // not 1 s after every session: the waits grow like after failed attempts, then polling takes over
        assertEquals(listOf(0L, 1_000L, 3_000L), conn.times)
        assertEquals(ConnectionState.Polling, hub.connection.value)
    }

    @Test
    fun aSessionThatLivedLongEnoughResetsTheBackoff() = runTest {
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { sockets += it } }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        repeat(2) { // two short sessions
            sockets.last().serverClose()
            advance(if (it == 0) 1_000 else 2_000)
        }
        assertEquals(3, sockets.size)
        advance(40_000) // the third lives longer than minSessionMs
        sockets.last().serverClose()
        runCurrent()
        val at = currentTime
        advance(1_000)
        assertEquals(at + 1_000, conn.times.last(), "waited the base backoff again, not 4 s")
        assertEquals(4, sockets.size)
    }

    // --- fix round: auth ---

    @Test
    fun anAuthRejectedUpgradeStopsRetryingUntilRetryNow() = runTest {
        var rejected = 0
        val ws = FakeWs()
        val conn = FakeConnector({ currentTime }) { ws }
        conn.failWith = WsUpgradeRejectedException(401)
        val hub = hub(conn, onAuthRejected = { rejected++ })
        hub.open(routes)
        runCurrent()
        assertEquals(1, rejected)
        assertEquals(ConnectionState.Offline, hub.connection.value)
        advance(600_000)
        assertEquals(1, conn.times.size, "no retry while the login is missing")
        assertEquals(1, rejected)

        conn.failWith = null
        hub.retryNow()
        runCurrent()
        assertEquals(2, conn.times.size)
        assertEquals(ConnectionState.Live, hub.connection.value)
        assertEquals(1, ws.sentOfType("sub").size)
    }

    @Test
    fun aRedirectOnTheUpgradeIsAnAuthRejectionButAServerErrorIsNot() = runTest {
        var rejected = 0
        val conn = FakeConnector({ currentTime }) { null }
        conn.failWith = WsUpgradeRejectedException(302)
        val hub = hub(conn, onAuthRejected = { rejected++ })
        hub.open(routes)
        runCurrent()
        assertEquals(1, rejected)

        rejected = 0
        val conn2 = FakeConnector({ currentTime }) { null }
        conn2.failWith = WsUpgradeRejectedException(502)
        val hub2 = hub(conn2, onAuthRejected = { rejected++ })
        hub2.open(routes)
        runCurrent()
        advance(1_000)
        assertEquals(0, rejected)
        assertEquals(2, conn2.times.size, "a 502 is an ordinary failure with backoff")
    }

    @Test
    fun retryNowCutsTheBackoffShort() = runTest {
        val conn = FakeConnector({ currentTime }) { null }
        val hub = hub(conn)
        hub.open(routes)
        runCurrent()
        assertEquals(1, conn.times.size)
        hub.retryNow()
        runCurrent()
        assertEquals(2, conn.times.size)
        assertEquals(0L, conn.times[1])
    }

    @Test
    fun anUnauthorizedPollPausesUntilRetryNow() = runTest {
        var rejected = 0
        var calls = 0
        val fetcher = V1Fetcher {
            calls++
            throw DgbusHttpException(401, null, "unauthorized")
        }
        val hub = hub(FakeConnector({ currentTime }) { null }, fetcher, onAuthRejected = { rejected++ })
        hub.open(routes)
        runCurrent()
        advance(3_000)
        assertEquals(1, calls, "polling started and asked once")
        advance(120_000)
        assertEquals(1, calls, "no hammering while unauthorized")
        assertEquals(1, rejected)
        assertEquals(ConnectionState.Offline, hub.connection.value)
        hub.retryNow()
        runCurrent()
        assertEquals(2, calls)
    }

    // --- fix round: errors reach the subscribers ---

    @Test
    fun aRefusedFirstSubShowsAnErrorObjectInsteadOfStayingBlank() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(LiveTarget.Nearby(10.0, 10.0, 500.0))
        runCurrent()
        ws.push("""{"type":"error","code":"bad_target","message":"target outside the service area","id":"s1","gen":1,"fatal":false}""")
        runCurrent()
        val v = sub.updates.first()
        assertEquals("error", (v["mode"] as JsonPrimitive).content)
        assertEquals("target outside the service area", (v["message"] as JsonPrimitive).content)
        assertEquals(0, v["vehicles"]!!.jsonArray.size)
    }

    @Test
    fun aRefusedStopSubGetsAStopShapedError() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(LiveTarget.Stop("7001012300"))
        runCurrent()
        ws.push("""{"type":"error","code":"bad_target","message":"unknown stop","id":"s1","gen":1,"fatal":false}""")
        runCurrent()
        val v = sub.updates.first()
        assertEquals("7001012300", (v["bsId"] as JsonPrimitive).content)
        assertEquals("error", (v["mode"] as JsonPrimitive).content)
        assertEquals(0, v["arrivals"]!!.jsonArray.size)
    }

    @Test
    fun noNinthSubIsSentAndItOpensWhenASlotFrees() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val subs = (1..9).map { hub.open(LiveTarget.Area(35.8 + it / 100.0, 128.6, 500.0)) }
        runCurrent()
        assertEquals(8, ws.sentOfType("sub").size, "maxSubs is 8")
        assertEquals("error", (subs[8].updates.first()["mode"] as JsonPrimitive).content)

        subs[0].close()
        runCurrent()
        assertEquals(9, ws.sentOfType("sub").size)
        assertEquals("s9", (ws.sentOfType("sub").last()["id"] as JsonPrimitive).content)
    }

    @Test
    fun aRefusedResyncIsRetriedAndFinallyShownAsAnError() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(routes)
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":7,"updatedAt":2.0,"del":["a"]}""")
        runCurrent()
        assertEquals(2, ws.sentOfType("sub").size)

        // refuse every resync: it is asked again with a fresh gen, a bounded number of times
        var gen = 2
        repeat(3) {
            ws.push("""{"type":"error","code":"capacity","message":"busy","id":"s1","gen":$gen,"fatal":false}""")
            runCurrent()
            advance(5_000)
            gen++
            assertEquals(gen, (ws.sentOfType("sub").last()["gen"] as JsonPrimitive).content.toInt())
        }
        assertEquals(0, ws.sentOfType("unsub").size)
        ws.push("""{"type":"error","code":"capacity","message":"busy","id":"s1","gen":$gen,"fatal":false}""")
        runCurrent()
        assertEquals("s1", (ws.sentOfType("unsub").single()["id"] as JsonPrimitive).content)
        assertEquals("error", (sub.updates.first()["mode"] as JsonPrimitive).content)
    }

    @Test
    fun aRetriedResyncThatIsAnsweredRestoresTheView() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val sub = hub.open(routes)
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":7,"updatedAt":2.0,"del":["a"]}""")
        runCurrent()
        ws.push("""{"type":"error","code":"internal","message":"x","id":"s1","gen":2,"fatal":false}""")
        runCurrent()
        advance(5_000)
        assertEquals(3, ws.sentOfType("sub").size)
        ws.push(snapJson("s1", 3, 0, "z"))
        runCurrent()
        assertEquals(listOf("z"), vehicleIds(sub.updates.first()))
        // and the subscription follows pushes again
        ws.push("""{"type":"delta","id":"s1","gen":3,"seq":1,"updatedAt":3.0,"add":[{"id":"y"}]}""")
        runCurrent()
        assertEquals(listOf("z", "y"), vehicleIds(sub.updates.first()))
    }

    @Test
    fun aDroppedSocketTellsTheSubscribersAndAReconnectRestoresThem() = runTest {
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { sockets += it } }
        val hub = hub(conn)
        val route = hub.open(routes)
        val stop = hub.open(LiveTarget.Stop("7001012300"))
        runCurrent()
        sockets[0].push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        assertEquals(listOf("a"), vehicleIds(route.updates.first()))

        sockets[0].serverClose()
        runCurrent()
        val v = route.updates.first()
        assertEquals("error", (v["mode"] as JsonPrimitive).content)
        assertEquals("reconnecting", (v["message"] as JsonPrimitive).content)
        assertEquals(0, v["vehicles"]!!.jsonArray.size)
        val sv = stop.updates.first()
        assertEquals("7001012300", (sv["bsId"] as JsonPrimitive).content)
        assertEquals("error", (sv["mode"] as JsonPrimitive).content)

        advance(1_000)
        assertEquals(2, sockets.size)
        sockets[1].push(snapJson("s1", 3, 0, "b"))
        runCurrent()
        assertEquals(listOf("b"), vehicleIds(route.updates.first()))
    }

    // --- fix round: malformed frames, unknown ids ---

    @Test
    fun aSnapThatDoesNotDecodeTriggersAResyncAndIsReported() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        val seen = mutableListOf<Pair<String?, String?>>()
        hub.onDecodeError = { type, id -> seen += type to id }
        val sub = hub.open(routes)
        runCurrent()
        ws.push("""{"type":"snap","id":"s1","gen":1,"seq":"zero","reason":"sub","kind":"routes","data":{}}""")
        runCurrent()
        assertEquals(listOf<Pair<String?, String?>>("snap" to "s1"), seen)
        val subs = ws.sentOfType("sub")
        assertEquals(2, subs.size)
        assertEquals(2, (subs.last()["gen"] as JsonPrimitive).content.toInt())
        ws.push(snapJson("s1", 2, 0, "a"))
        runCurrent()
        assertEquals(listOf("a"), vehicleIds(sub.updates.first()))
    }

    @Test
    fun aDeltaThatDoesNotDecodeTriggersAResync() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        hub.open(routes)
        runCurrent()
        ws.push(snapJson("s1", 1, 0, "a"))
        runCurrent()
        ws.push("""{"type":"delta","id":"s1","gen":1,"seq":1,"updatedAt":2.0,"add":"not a list"}""")
        runCurrent()
        assertEquals(2, ws.sentOfType("sub").size)
        assertEquals(2, (ws.sentOfType("sub").last()["gen"] as JsonPrimitive).content.toInt())
    }

    @Test
    fun anUnknownIdThatKeepsPushingGetsOneUnsubPerConnection() = runTest {
        val ws = FakeWs()
        val hub = hub(FakeConnector({ currentTime }) { ws })
        hub.open(routes)
        runCurrent()
        repeat(3) {
            ws.push("""{"type":"delta","id":"ghost","gen":1,"seq":$it,"updatedAt":2.0,"del":[]}""")
            runCurrent()
        }
        val unsubs = ws.sentOfType("unsub")
        assertEquals(1, unsubs.size)
        assertEquals("ghost", (unsubs.single()["id"] as JsonPrimitive).content)
    }

    // --- fix round: lifecycle ---

    @Test
    fun foregroundAfterALongSleepDropsASocketThatLooksAliveToTheMonotonicClock() = runTest {
        var wallSkew = 0L
        val sockets = mutableListOf<FakeWs>()
        val conn = FakeConnector({ currentTime }) { FakeWs().also { sockets += it } }
        val hub = hub(conn, wallClock = { currentTime + wallSkew })
        hub.open(routes)
        runCurrent()
        advance(10_000)
        hub.onForeground()
        runCurrent()
        assertEquals(1, sockets.size, "10 s of silence is fine")

        wallSkew = 3_600_000 // the device slept; the monotonic mark did not count it
        hub.onForeground()
        runCurrent()
        assertTrue(sockets[0].closed)
        advance(1_000)
        assertEquals(2, sockets.size)
    }

    // --- fix round: v1 poller ---

    @Test
    fun aFailingPollerBacksOffAndRecovers() = runTest {
        val at = mutableListOf<Long>()
        var failing = true
        val fetcher = V1Fetcher {
            at += currentTime
            if (failing) throw IOException("down")
            ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[]}""")
        }
        val hub = hub(FakeConnector({ currentTime }) { null }, fetcher)
        hub.open(routes)
        runCurrent()
        advance(3_000) // polling starts
        advance(60_000)
        val gaps = at.zipWithNext { a, b -> b - a }
        assertTrue(gaps.size >= 4)
        assertTrue(gaps.zipWithNext().all { (a, b) -> b >= a }, "gaps never shrink: $gaps")
        assertTrue(gaps.last() >= 8_000, "backed off: $gaps")
        assertEquals(ConnectionState.Offline, hub.connection.value)
        failing = false
        advance(40_000)
        assertEquals(ConnectionState.Polling, hub.connection.value)
    }

    @Test
    fun oneHealthyPolledSubscriptionKeepsTheStateAtPolling() = runTest {
        val fetcher = V1Fetcher { target ->
            if (target is LiveTarget.Stop) throw IOException("stop down")
            ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[]}""")
        }
        val hub = hub(FakeConnector({ currentTime }) { null }, fetcher)
        hub.open(routes)
        hub.open(LiveTarget.Stop("7001012300"))
        runCurrent()
        advance(3_000)
        advance(20_000)
        assertEquals(ConnectionState.Polling, hub.connection.value)
    }

    @Test
    fun aPollAnswerThatArrivesAfterAReplaceIsNotDelivered() = runTest {
        val fetcher = V1Fetcher { target ->
            val lat = (target as LiveTarget.Area).lat
            if (lat < 36.0) delay(2_500)
            ContractFiles.parseObject("""{"mode":"precise","message":"","vehicles":[{"id":"lat$lat"}]}""")
        }
        val hub = hub(FakeConnector({ currentTime }) { null }, fetcher)
        val sub = hub.open(LiveTarget.Area(35.8, 128.6, 500.0))
        val got = mutableListOf<List<String>>()
        backgroundScope.launch { sub.updates.collect { got += vehicleIds(it) } }
        runCurrent()
        advance(3_000) // polling starts, the old target's request is in flight
        sub.replace(LiveTarget.Area(36.2, 128.6, 500.0))
        advance(5_000)
        assertTrue(got.isNotEmpty())
        assertTrue(got.all { it == listOf("lat36.2") }, "only the new target's answers: $got")
    }

    // --- server change ---

    private val original = DgbusConfig(baseUrl = "https://bus.hanggok.net", liveSocket = false)

    @Test
    fun aServerWithoutASocketIsPolledFromTheStartAndCountsAsLive() = runTest {
        val conn = FakeConnector({ currentTime }) { FakeWs() }
        var ok = true
        val hub = hub(conn, fetcher = { if (ok) ContractFiles.parseObject("""{"vehicles":[]}""") else error("down") }, current = { original })
        val sub = hub.open(routes)
        runCurrent()
        sub.updates.first()
        assertEquals(ConnectionState.Live, hub.connection.value)
        ok = false
        advance(1_000)
        assertEquals(ConnectionState.Offline, hub.connection.value)
        ok = true
        advance(5_000)
        assertEquals(ConnectionState.Live, hub.connection.value)
        advance(20 * 60_000)
        assertEquals(0, conn.times.size)
    }

    @Test
    fun aServerChangeMovesTheOpenSubscriptionsBothWays() = runTest {
        var active = config
        var polls = 0
        val conn = FakeConnector({ currentTime }) { FakeWs() }
        val hub = hub(
            conn, current = { active },
            fetcher = { polls++; ContractFiles.parseObject("""{"vehicles":[{"id":"polled"}]}""") },
        )
        val sub = hub.open(routes)
        runCurrent()
        assertEquals(1, conn.sockets.single().sentOfType("sub").size)

        active = original
        hub.onServerChanged()
        runCurrent()
        assertTrue(conn.sockets[0].closed)
        assertEquals(listOf("polled"), vehicleIds(sub.updates.first()))
        assertEquals(ConnectionState.Live, hub.connection.value)

        active = config
        hub.onServerChanged()
        runCurrent()
        assertEquals(1, conn.sockets[1].sentOfType("sub").size)
        val before = polls
        advance(10_000)
        assertEquals(before, polls)

        sub.close()
        runCurrent()
        assertEquals(1, conn.sockets[1].sentOfType("unsub").size)
    }

    @Test
    fun aServerChangeRevivesAHubThatWasToldToUpdate() = runTest {
        var active = config
        val conn = FakeConnector({ currentTime }) { FakeWs(sendHello = false).also { it.serverClose(4426) } }
        val hub = hub(conn, current = { active }, fetcher = { ContractFiles.parseObject("""{"vehicles":[]}""") })
        hub.open(routes)
        runCurrent()
        assertEquals(ConnectionState.UpdateRequired, hub.connection.value)
        active = original
        hub.onServerChanged()
        runCurrent()
        assertEquals(ConnectionState.Live, hub.connection.value)
    }
}
