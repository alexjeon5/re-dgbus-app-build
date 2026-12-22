package net.hanggok.dgbus.live

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveSubscription
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.V1Fetcher
import net.hanggok.dgbus.api.DgbusHttpException
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Timing knobs of [LiveHub]; the defaults are the values of protocol.md. Tests shrink or zero some of them. */
data class HubTuning(
    val backoffBaseMs: Long = 1_000,
    val backoffMaxMs: Long = 30_000,
    /** Backoff is multiplied by a random factor in `1 ± jitter`. */
    val jitter: Double = 0.2,
    /** This many consecutive failed connections (attempts, or sessions shorter than [minSessionMs]) switch to v1 polling. */
    val failMax: Int = 3,
    /** Not used any more: failures are counted consecutively, a slow attempt can no longer age them out. */
    val failWindowMs: Long = 60_000,
    /** A session that ended sooner than this counts as a failed connection (no backoff reset). */
    val minSessionMs: Long = 30_000,
    val pollMs: Long = 1_000,
    val stopPollMs: Long = 5_000,
    /** How long polling runs before the WebSocket is tried again. */
    val wsRetryMs: Long = 5 * 60_000,
    val connectTimeoutMs: Long = 15_000,
    val helloTimeoutMs: Long = 10_000,
    /** Re-delivery of the merged object while connected. */
    val redeliverMs: Long = 1_000,
    /** At most one resync `sub` per subscription in this time. */
    val resyncGapMs: Long = 1_000,
    /** Writing to the socket (and closing it) is given up after this long; the session is dropped. */
    val sendTimeoutMs: Long = 5_000,
    val closeTimeoutMs: Long = 2_000,
    /** A stale subscription whose resync is refused or never answered by a good snap is retried this often. */
    val resyncRetryMax: Int = 3,
)

/**
 * The v2 live layer: one WebSocket (`GET /ws?v=N`) shared by every [LiveSubscription], reduced into v1
 * response objects by [ReducerSet]; falls back to v1 polling through [V1Fetcher] when the socket keeps failing.
 *
 * Everything runs in one coroutine (an event loop over a command channel and the socket), so the state needs
 * no locks. Connecting starts with the first [open]. The hub lives as long as [scope].
 *
 * Connection states: [ConnectionState.Connecting] until `hello`, [ConnectionState.Live] while the socket is up,
 * [ConnectionState.Polling] on the v1 fallback, [ConnectionState.Offline] when polling fails too,
 * [ConnectionState.UpdateRequired] when the server refuses this protocol version (no reconnect).
 *
 * An auth rejection (401/403 or a redirect on the upgrade, 401/403 from the v1 fetcher) calls [onAuthRejected],
 * shows [ConnectionState.Offline] and pauses retrying until [retryNow] is called (after a login).
 *
 * When the hub cannot serve a subscription (refused `sub`, too many subscriptions, socket lost) it emits a
 * synthetic v1-shaped object on that subscription: `{"mode":"error","message":...,"vehicles":[]}`; stop
 * subscriptions get `{"bsId":...,"mode":"error","message":...,"arrivals":[],"arrivalError":...}`.
 */
class LiveHub(
    private val config: DgbusConfig,
    client: HttpClient,
    private val fetcher: V1Fetcher,
    private val scope: CoroutineScope,
    extraHeaders: () -> Map<String, String> = { emptyMap() },
    private val connector: WsConnector = KtorWsConnector(client, extraHeaders),
    private val tuning: HubTuning = HubTuning(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val random: Random = Random.Default,
    private val onAuthRejected: () -> Unit = {},
    private val wallClock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Read for every connection, so the server can change ([onServerChanged]). */
    private val current: () -> DgbusConfig = { config },
) : LiveFeed {

    /** Called for a snap / delta / status that failed to decode: `(type, subscription id)`. Logging hook. */
    internal var onDecodeError: ((String?, String?) -> Unit)? = null

    /** Bumped by [retryNow]; waits that end on a change of it wake up at once. */
    private val retryEpoch = MutableStateFlow(0)

    /** Bumped by [onServerChanged]: the running loop is cancelled and starts over on the new server. */
    private val restarts = MutableStateFlow(0)

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    override val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val commands = Channel<Cmd>(Channel.UNLIMITED)
    private val runner: Lazy<Job> = lazy { scope.launch { restarts.collectLatest { run() } } }

    // --- state owned by the event loop ---
    private val subs = ArrayList<Handle>()
    private var nextId = 1

    /** Generations keep counting up across reconnects. */
    private var genFloor = 0L
    private var transport: Transport = Transport.None
    private val epoch: TimeMark = timeSource.markNow()

    /** Starts connecting without waiting for the first subscription. */
    fun start() {
        runner.value
    }

    /** Wakes the hub from an auth pause, a reconnect backoff or the polling wait and reconnects at once. */
    override fun retryNow() {
        retryEpoch.update { it + 1 }
    }

    /** The configured server changed: drops the connection, whatever its state, and connects to the new one at once. */
    fun onServerChanged() {
        restarts.update { it + 1 }
    }

    /**
     * The app came to the foreground: when nothing was received for longer than the dead-connection limit by the
     * wall clock (a monotonic mark does not count while the device sleeps), the socket is dropped and rebuilt.
     */
    override fun onForeground() {
        commands.trySend(Cmd.Foreground)
    }

    /** The app went to the background. The hub keeps its socket; stores are expected to `stop()` their subscriptions. */
    override fun onBackground() {}

    override fun open(target: LiveTarget): LiveSubscription {
        val handle = Handle(target)
        commands.trySend(Cmd.Open(handle))
        start()
        return handle
    }

    // ------------------------------------------------------------------------------------------
    // subscription handle
    // ------------------------------------------------------------------------------------------

    private inner class Handle(var target: LiveTarget) : LiveSubscription {
        var id: String = ""
        var closed = false

        /** The wanted target differs from what the server was told: send a fresh `sub`. */
        var dirty = false
        var queuedResync: SubMsg? = null
        var lastSubSent: TimeMark? = null
        var lastResync: TimeMark? = null
        var flushScheduled = false

        /** Not sent because the server's `maxSubs` is used up; opened when a slot frees (or on replace). */
        var waitingSlot = false

        /** Resyncs that did not end in a good update; reset by every update. */
        var resyncFailures = 0

        // null is the "closed" marker
        val shared = MutableSharedFlow<JsonObject?>(
            replay = 1,
            extraBufferCapacity = 0,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        override val updates: Flow<JsonObject> =
            shared.transformWhile { value -> if (value == null) false else { emit(value); true } }.filterNotNull()

        override fun replace(target: LiveTarget) {
            commands.trySend(Cmd.Replace(this, target))
        }

        override fun close() {
            commands.trySend(Cmd.Close(this))
        }
    }

    private sealed interface Cmd {
        class Open(val h: Any) : Cmd
        class Replace(val h: Any, val target: LiveTarget) : Cmd
        class Close(val h: Any) : Cmd
        data object Foreground : Cmd
    }

    /** What the active transport does with subscription changes. */
    private interface Transport {
        suspend fun opened(h: Any)
        suspend fun replaced(h: Any)
        suspend fun closed(h: Any)
        suspend fun foreground() {}

        object None : Transport {
            override suspend fun opened(h: Any) {}
            override suspend fun replaced(h: Any) {}
            override suspend fun closed(h: Any) {}
        }
    }

    private suspend fun handleCommand(cmd: Cmd) {
        when (cmd) {
            is Cmd.Open -> {
                val h = cmd.h as Handle
                if (h.closed) return
                h.id = "s${nextId++}"
                subs.add(h)
                transport.opened(h)
            }
            is Cmd.Replace -> {
                val h = cmd.h as Handle
                if (h.closed) return
                h.target = cmd.target
                transport.replaced(h)
            }
            is Cmd.Close -> {
                val h = cmd.h as Handle
                if (h.closed) return
                h.closed = true
                subs.remove(h)
                h.shared.tryEmit(null)
                transport.closed(h)
            }
            Cmd.Foreground -> transport.foreground()
        }
    }

    // ------------------------------------------------------------------------------------------
    // top-level loop: connect, run a session, back off, fall back to polling
    // ------------------------------------------------------------------------------------------

    private sealed interface Attempt {
        class Ok(val ws: WsSession, val hello: Hello) : Attempt
        data object Failed : Attempt
        data object UpdateRequired : Attempt
        data object AuthRejected : Attempt
    }

    private enum class Outcome { Dropped, UpdateRequired }

    private suspend fun run() {
        val poll = PollTransport()
        try {
            if (current().liveSocket) {
                runSocket(poll)
            } else {
                poll.begin(ConnectionState.Live)
                awaitWithCommands { awaitCancellation() }
            }
        } finally {
            poll.end()
        }
    }

    private suspend fun runSocket(poll: PollTransport) {
        var failStreak = 0
        var polling = false
        var immediate = false
        while (true) {
            if (!polling) {
                _connection.value = ConnectionState.Connecting
            } else if (!immediate) {
                poll.begin()
                awaitWithCommands { waitOrRetry(tuning.wsRetryMs) }
            }
            immediate = false
            val retryMark = retryEpoch.value
            when (val attempt = awaitWithCommands { connectAndHello() }) {
                is Attempt.Ok -> {
                    poll.end()
                    polling = false
                    val started = timeSource.markNow()
                    val outcome = Session(attempt.ws, attempt.hello).run()
                    if (outcome == Outcome.UpdateRequired) {
                        _connection.value = ConnectionState.UpdateRequired
                        return
                    }
                    _connection.value = ConnectionState.Connecting
                    // a session that dropped quickly is a failure, however well it started
                    if (started.elapsedNow() >= tuning.minSessionMs.milliseconds) failStreak = 0 else failStreak++
                    if (failStreak >= tuning.failMax) {
                        polling = true
                        failStreak = 0
                    } else {
                        awaitWithCommands { waitOrRetry(backoffMillis(failStreak.coerceAtLeast(1))) }
                    }
                }
                Attempt.UpdateRequired -> {
                    poll.end()
                    _connection.value = ConnectionState.UpdateRequired
                    return
                }
                Attempt.AuthRejected -> {
                    onAuthRejected()
                    if (!polling) _connection.value = ConnectionState.Offline
                    // pause until retryNow(); a retry that already happened during the attempt does not pause
                    awaitWithCommands { retryEpoch.first { it != retryMark } }
                    failStreak = 0
                    immediate = true
                }
                Attempt.Failed -> {
                    if (polling) continue // stay on polling, try again after the next wait
                    failStreak++
                    if (failStreak >= tuning.failMax) {
                        polling = true
                        failStreak = 0
                    } else {
                        awaitWithCommands { waitOrRetry(backoffMillis(failStreak)) }
                    }
                }
            }
        }
    }

    /** Sleeps [ms], or less when [retryNow] is called. */
    private suspend fun waitOrRetry(ms: Long) {
        val seen = retryEpoch.value
        withTimeoutOrNull(ms) { retryEpoch.first { it != seen } }
    }

    /** Closes [ws] without ever blocking the loop: a dead TCP connection can hold the close frame forever. */
    private suspend fun closeQuietly(ws: WsSession) {
        withContext(NonCancellable) { runCatching { withTimeoutOrNull(tuning.closeTimeoutMs) { ws.close() } } }
    }

    /** 1 s doubling to 30 s, with jitter. [failStreak] is 1 for the first wait. */
    internal fun backoffMillis(failStreak: Int): Long {
        var ms = tuning.backoffBaseMs
        repeat((failStreak - 1).coerceAtLeast(0)) {
            if (ms < tuning.backoffMaxMs) ms *= 2
        }
        ms = ms.coerceAtMost(tuning.backoffMaxMs)
        val factor = 1.0 + (random.nextDouble() * 2 - 1) * tuning.jitter
        return (ms * factor).toLong().coerceAtLeast(0)
    }

    /** Runs [block] in a child coroutine and keeps serving commands until it finishes. */
    private suspend fun <T> awaitWithCommands(block: suspend () -> T): T = supervisorScope {
        val job = async { block() }
        while (!job.isCompleted) {
            select<Unit> {
                commands.onReceive { handleCommand(it) }
                job.onJoin { }
            }
        }
        job.await()
    }

    private fun wsUrl(): String {
        val base = current().baseUrl.trim().trimEnd('/')
        val ws = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> base
        }
        return "$ws/ws?v=${current().protocolVersion}"
    }

    private suspend fun connectAndHello(): Attempt {
        val ws = try {
            withTimeout(tuning.connectTimeoutMs) { connector.connect(wsUrl()) }
        } catch (e: TimeoutCancellationException) {
            return Attempt.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (e: WsUpgradeRejectedException) {
            return if (e.status in AUTH_STATUSES) Attempt.AuthRejected else Attempt.Failed
        } catch (e: Throwable) {
            return Attempt.Failed
        }
        var result: Attempt = Attempt.Failed
        try {
            val first = withTimeoutOrNull(tuning.helloTimeoutMs) { readHello(ws) }
            result = when {
                first is Hello && first.minProtocol > current().protocolVersion -> Attempt.UpdateRequired
                first is Hello -> Attempt.Ok(ws, first)
                first is ErrorMsg -> Attempt.UpdateRequired
                ws.closeCode() == CLOSE_UNSUPPORTED_VERSION -> Attempt.UpdateRequired
                else -> Attempt.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            result = Attempt.Failed
        } finally {
            if (result !is Attempt.Ok) closeQuietly(ws)
        }
        return result
    }

    /** The first `hello`, or a fatal `unsupported_version` error; null when the socket closed first. */
    private suspend fun readHello(ws: WsSession): ServerMessage? {
        while (true) {
            val text = ws.receive() ?: return null
            when (val m = LiveCodec.decodeServer(text)) {
                is Hello -> return m
                is ErrorMsg -> if (m.fatal && m.code == ErrorCodes.UNSUPPORTED_VERSION) return m
                else -> {}
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // v1 polling fallback
    // ------------------------------------------------------------------------------------------

    private inner class PollTransport : Transport {
        private val jobs = HashMap<Handle, Job>()
        private val active = MutableStateFlow(false)

        /** Result of the last fetch per handle (true = ok); written by the poll jobs, so a flow does the CAS. */
        private val status = MutableStateFlow<Map<Handle, Boolean>>(emptyMap())
        private var watcher: Job? = null

        /** [okState] is shown while polling works; [ConnectionState.Live] when the server offers nothing better. */
        fun begin(okState: ConnectionState = ConnectionState.Polling) {
            if (active.value) return
            active.value = true
            status.value = emptyMap()
            transport = this
            _connection.value = okState
            // one writer derives the state from all handles: Offline only when every handle fails
            watcher = scope.launch {
                status.collect { st ->
                    val now = _connection.value
                    if (active.value && (now == okState || now is ConnectionState.Offline)) {
                        _connection.value =
                            if (st.isEmpty() || st.values.any { it }) okState else ConnectionState.Offline
                    }
                }
            }
            for (h in subs) start(h)
        }

        fun end() {
            if (!active.value) return
            active.value = false
            watcher?.cancel()
            watcher = null
            for (job in jobs.values) job.cancel()
            jobs.clear()
            if (transport === this) transport = Transport.None
        }

        private fun start(h: Handle) {
            jobs.remove(h)?.cancel()
            val target = h.target
            val every = if (target is LiveTarget.Stop) tuning.stopPollMs else tuning.pollMs
            jobs[h] = scope.launch {
                var errors = 0
                while (true) {
                    val seen = retryEpoch.value
                    var wait = every
                    try {
                        val result = fetcher.fetch(target)
                        ensureActive() // replaced or closed while the request was in flight: drop the old answer
                        h.shared.tryEmit(result)
                        errors = 0
                        status.update { it + (h to true) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        status.update { it + (h to false) }
                        if (e is DgbusHttpException && e.isAuthRejection) {
                            onAuthRejected()
                            retryEpoch.first { it != seen } // paused until retryNow()
                            errors = 0
                            continue
                        }
                        errors++
                        wait = maxOf(every, backoffMillis(errors))
                    }
                    delay(wait)
                }
            }
        }

        override suspend fun opened(h: Any) = start(h as Handle)
        override suspend fun replaced(h: Any) = start(h as Handle)
        override suspend fun closed(h: Any) {
            h as Handle
            jobs.remove(h)?.cancel()
            status.update { it - h }
        }
    }

    // ------------------------------------------------------------------------------------------
    // one connected WebSocket session
    // ------------------------------------------------------------------------------------------

    private sealed interface Ev {
        class Frame(val text: String) : Ev
        class Closed(val code: Int?) : Ev
        data object Tick : Ev
        class Flush(val h: Any) : Ev
    }

    private class SendTimeoutException : Exception("send timed out")

    private inner class Session(private val ws: WsSession, private val hello: Hello) : Transport {
        private val reducers = ReducerSet(genFloor)

        // bounded: when the loop falls behind, reading the socket waits (nothing is dropped, a delta must not be)
        private val events = Channel<Ev>(EVENT_BUFFER)
        private val byId = HashMap<String, Handle>()
        private val unsubbedUnknown = HashSet<String>()
        private lateinit var sessionScope: CoroutineScope

        private val heartbeat = hello.heartbeat.coerceAtLeast(1).seconds
        private val deadAfter = heartbeat * 2 + 5.seconds
        private val replaceGapMs = (1000.0 / hello.limits.subPerSec.coerceAtLeast(0.1)).toLong()
        private var lastRx: TimeMark = timeSource.markNow()
        private var lastRxWall: Long = wallClock()
        private var lastPing: TimeMark = lastRx
        private var outcome: Outcome? = null

        suspend fun run(): Outcome {
            try {
                supervisorScope {
                    sessionScope = this
                    _connection.value = ConnectionState.Live
                    for (h in subs) {
                        h.flushScheduled = false
                        h.queuedResync = null
                        h.lastResync = null
                        h.waitingSlot = false
                        h.resyncFailures = 0
                    }
                    for (h in subs.toList()) sendSub(h)
                    transport = this@Session
                    launch { readFrames() }
                    launch {
                        while (true) {
                            delay(tuning.redeliverMs)
                            events.send(Ev.Tick)
                        }
                    }
                    while (outcome == null) {
                        select<Unit> {
                            commands.onReceive { handleCommand(it) }
                            events.onReceive { handleEvent(it) }
                        }
                    }
                    coroutineContext.cancelChildren()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                outcome = outcome ?: Outcome.Dropped
            } finally {
                genFloor = maxOf(genFloor, reducers.lastGen())
                if (transport === this) transport = Transport.None
                // the reducers die with this session: tell the subscribers instead of showing frozen vehicles
                val why = if (outcome == Outcome.UpdateRequired) "update_required" else "reconnecting"
                for (h in byId.values) h.emitError(why)
                closeQuietly(ws)
            }
            return outcome ?: Outcome.Dropped
        }

        private suspend fun readFrames() {
            try {
                while (true) {
                    val text = ws.receive() ?: break
                    events.send(Ev.Frame(text))
                }
                events.send(Ev.Closed(ws.closeCode()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                events.send(Ev.Closed(null))
            }
        }

        /** A blocked write must not stall the loop: after [HubTuning.sendTimeoutMs] the session is dropped. */
        private suspend fun send(msg: ClientMessage) {
            val text = LiveCodec.encodeClient(msg)
            withTimeoutOrNull(tuning.sendTimeoutMs) { ws.send(text) } ?: throw SendTimeoutException()
        }

        // --- transport (subscription changes) ---

        override suspend fun opened(h: Any) = sendSub(h as Handle)

        override suspend fun replaced(h: Any) {
            h as Handle
            h.dirty = true
            flush(h)
        }

        override suspend fun closed(h: Any) {
            h as Handle
            if (byId.remove(h.id) != null) {
                reducers.onUnsub(h.id)
                send(UnsubMsg(h.id))
                fillSlots()
            }
        }

        override suspend fun foreground() {
            // the monotonic mark may not have counted the time the device slept; the wall clock did
            if ((wallClock() - lastRxWall).milliseconds >= deadAfter) outcome = Outcome.Dropped
        }

        private suspend fun sendSub(h: Handle) {
            if (h.id !in byId && byId.size >= hello.limits.maxSubs) {
                h.waitingSlot = true
                h.dirty = false
                h.queuedResync = null
                h.emitError(ErrorCodes.TOO_MANY_SUBS)
                return
            }
            h.waitingSlot = false
            val msg = SubMsg(h.id, reducers.nextGen(), h.target.toWire())
            reducers.onSend(msg)
            byId[h.id] = h
            h.lastSubSent = timeSource.markNow()
            h.dirty = false
            h.queuedResync = null
            send(msg)
        }

        /** A slot of the server's subscription limit is free: open the handles that had to wait. */
        private suspend fun fillSlots() {
            for (w in subs.toList()) {
                if (byId.size >= hello.limits.maxSubs) return
                if (w.waitingSlot && !w.closed) sendSub(w)
            }
        }

        /** Sends what is due for [h] (a replace, or a queued resync) and schedules the trailing edge. */
        private suspend fun flush(h: Handle) {
            if (h.closed) return
            if (h.dirty) {
                val wait = replaceGapMs - (h.lastSubSent?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE)
                if (wait <= 0) sendSub(h) else schedule(h, wait)
                return
            }
            val queued = h.queuedResync ?: return
            if (reducers.pendingGen(h.id) != queued.gen) {
                h.queuedResync = null
                return
            }
            val wait = tuning.resyncGapMs - (h.lastResync?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE)
            if (wait > 0) {
                schedule(h, wait)
                return
            }
            h.queuedResync = null
            h.lastResync = timeSource.markNow()
            h.lastSubSent = h.lastResync
            send(queued)
        }

        private fun schedule(h: Handle, waitMs: Long) {
            if (h.flushScheduled) return
            h.flushScheduled = true
            sessionScope.launch {
                delay(waitMs)
                events.send(Ev.Flush(h))
            }
        }

        // --- events ---

        private suspend fun handleEvent(ev: Ev) {
            when (ev) {
                is Ev.Frame -> {
                    lastRx = timeSource.markNow()
                    lastRxWall = wallClock()
                    handleMessage(LiveCodec.decodeServer(ev.text))
                }
                is Ev.Closed -> outcome =
                    if (ev.code == CLOSE_UNSUPPORTED_VERSION) Outcome.UpdateRequired else Outcome.Dropped
                Ev.Tick -> tick()
                is Ev.Flush -> {
                    val h = ev.h as Handle
                    h.flushScheduled = false
                    flush(h)
                }
            }
        }

        private suspend fun tick() {
            // age of the last received message from a monotonic mark, never by counting ticks
            if (lastRx.elapsedNow() >= deadAfter) {
                outcome = Outcome.Dropped
                return
            }
            if (lastPing.elapsedNow() >= heartbeat) {
                lastPing = timeSource.markNow()
                send(PingMsg(epoch.elapsedNow().inWholeMilliseconds))
            }
            // re-delivery once per second keeps lastSeen / grace logic of the consumers correct
            for ((id, h) in byId) {
                if (h.target is LiveTarget.Stop) continue
                reducers.view(id)?.let { h.shared.tryEmit(it) }
            }
        }

        private suspend fun handleMessage(m: ServerMessage) {
            when (m) {
                is ErrorMsg -> handleError(m)
                is Hello, is Pong -> {}
                is UnknownMessage -> if (m.malformed) handleMalformed(m)
                is Snap, is Delta, is Status -> {
                    val id = when (m) {
                        is Snap -> m.id
                        is Delta -> m.id
                        else -> (m as Status).id
                    }
                    if (!reducers.contains(id)) {
                        // spec rule 8: a push for an id we do not know may be answered with one more unsub
                        if (unsubbedUnknown.add(id)) send(UnsubMsg(id))
                        return
                    }
                    val result = reducers.onReceive(m) { byId[it]?.target?.toWire() }
                    for (changed in result.changedIds) publish(changed)
                    result.resubscribe?.let { queueResync(it) }
                }
            }
        }

        private suspend fun handleError(m: ErrorMsg) {
            if (m.fatal) {
                outcome = if (m.code == ErrorCodes.UNSUPPORTED_VERSION) Outcome.UpdateRequired else Outcome.Dropped
                return
            }
            val id = m.id
            val h = id?.let { byId[it] }
            val wasPending = id != null && m.gen != null && reducers.pendingGen(id) == m.gen
            val result = reducers.onReceive(m)
            if (id != null && !reducers.contains(id)) {
                // the first `sub` of this handle was refused
                byId.remove(id)
                if (h != null && wasPending) {
                    if (m.code == ErrorCodes.RATE_LIMITED) {
                        // refused for the token bucket: try again later
                        h.dirty = true
                        flush(h)
                    } else {
                        h.emitError(m.message.ifBlank { m.code })
                        fillSlots()
                    }
                }
                return
            }
            if (h != null && result.resyncRefused) {
                resyncOrGiveUp(h, delayed = true)
                return
            }
            if (h != null && wasPending && m.code == ErrorCodes.RATE_LIMITED) {
                // refused for the token bucket: try again later with the newest target
                h.dirty = true
                flush(h)
            }
        }

        /** A snap / delta / status of a known id did not decode: its state cannot be trusted, ask for a fresh snap. */
        private suspend fun handleMalformed(m: UnknownMessage) {
            onDecodeError?.invoke(m.type, m.id)
            val id = m.id ?: return
            val h = byId[id] ?: return
            if (!reducers.contains(id) || reducers.isStale(id) || h.dirty) return // a resync is on its way already
            resyncOrGiveUp(h, delayed = false)
        }

        /**
         * Asks again for a snap of [h] (the refused or undecodable one was lost). After
         * [HubTuning.resyncRetryMax] failures without a good update the subscription is dropped and the error shown.
         */
        private suspend fun resyncOrGiveUp(h: Handle, delayed: Boolean) {
            h.resyncFailures++
            val msg = if (h.resyncFailures > tuning.resyncRetryMax) null else reducers.resync(h.id, h.target.toWire())
            if (msg == null) {
                reducers.onUnsub(h.id)
                byId.remove(h.id)
                h.queuedResync = null
                h.resyncFailures = 0
                send(UnsubMsg(h.id))
                h.emitError("resync_failed")
                fillSlots()
                return
            }
            if (delayed) {
                h.queuedResync = msg
                schedule(h, backoffMillis(h.resyncFailures))
            } else {
                queueResync(msg)
            }
        }

        private fun publish(id: String) {
            val h = byId[id] ?: return
            h.resyncFailures = 0
            reducers.view(id)?.let { h.shared.tryEmit(it) }
        }

        private suspend fun queueResync(msg: SubMsg) {
            val h = byId[msg.id] ?: return
            if (h.dirty) return // a newer target is waiting to be sent; it carries a fresh gen anyway
            h.queuedResync = msg
            flush(h)
        }
    }

    private fun Handle.emitError(message: String) {
        shared.tryEmit(syntheticError(target, message))
    }
}

private const val EVENT_BUFFER = 256

/** Status codes of a rejected upgrade that mean "the access gateway does not accept the credentials". */
private val AUTH_STATUSES = setOf(301, 302, 303, 307, 308, 401, 403)

/** The object a subscription gets when the hub cannot serve it: what a v1 error response looks like for [target]. */
internal fun syntheticError(target: LiveTarget, message: String): JsonObject = buildJsonObject {
    if (target is LiveTarget.Stop) {
        put("bsId", JsonPrimitive(target.bsId))
        put("mode", JsonPrimitive("error"))
        put("message", JsonPrimitive(message))
        put("arrivals", JsonArray(emptyList()))
        put("arrivalError", JsonPrimitive(message))
    } else {
        put("mode", JsonPrimitive("error"))
        put("message", JsonPrimitive(message))
        put("vehicles", JsonArray(emptyList()))
    }
}

internal fun LiveTarget.toWire(): SubTarget = when (this) {
    is LiveTarget.Routes -> SubTarget.Routes(routes.map { WireRoute(it.routeId, it.routeTCd) })
    is LiveTarget.Area -> SubTarget.Area(lat, lng, r)
    is LiveTarget.Nearby -> SubTarget.Nearby(lat, lng, r)
    is LiveTarget.Stop -> SubTarget.Stop(bsId)
}
