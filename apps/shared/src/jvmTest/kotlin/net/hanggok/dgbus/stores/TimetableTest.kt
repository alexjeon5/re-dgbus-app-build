package net.hanggok.dgbus.stores

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.store.DepartureState
import net.hanggok.dgbus.store.TimetableRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/** Ports of `tests/js/timetable-regression.mjs` (cache, service day, states, closed texts, last bus). */
class TimetableTest {
    private class FakeClock(var millis: Long) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
    }

    private fun repo(clock: FakeClock, vararg bodies: String): Pair<TimetableRepository, Api> {
        var n = 0
        val api = mockApi { json(bodies[minOf(n++, bodies.size - 1)]) }
        return TimetableRepository(api.api, clock) to api
    }

    private fun failing(clock: FakeClock, ok: String): Triple<TimetableRepository, Api, IntArray> {
        val calls = intArrayOf(0)
        val api = mockApi { if (calls[0]++ == 0) respond("boom", HttpStatusCode.InternalServerError) else json(ok) }
        return Triple(TimetableRepository(api.api, clock), api, calls)
    }

    @Test
    fun serviceDayCacheKeepsCalendarMidnightAndExpiresAt0300() = runTest {
        val clock = FakeClock(kst("2026-10-18T23:59:00"))
        val (tt, api) = repo(
            clock,
            """{"date":"20261018","service":true,"times":["24:10","02:59"]}""",
            """{"date":"20261019","service":true,"times":["05:30"]}""",
        )
        assertNull(tt.peek("326", "R", "0", clock.millis), "peek before a load has nothing and starts nothing without a scope")
        assertEquals(DepartureState.Upcoming("24:10"), tt.state("326", "R", "0"))
        assertEquals("24:10", tt.peek("326", "R", "0", clock.millis))
        clock.millis = kst("2026-10-19T00:01:00")
        assertEquals("24:10", tt.peek("326", "R", "0", clock.millis))
        clock.millis = kst("2026-10-19T02:59:00")
        assertNull(tt.peek("326", "R", "0", clock.millis), "02:59 itself is within the 60 s margin")
        assertEquals(1, api.requests.size, "calendar midnight does not change the cache key")
        clock.millis = kst("2026-10-19T03:00:00")
        assertNull(tt.peek("326", "R", "0", clock.millis), "03:00 starts a new service day")
        assertEquals(DepartureState.Upcoming("05:30"), tt.state("326", "R", "0"))
        assertEquals(2, api.requests.size)
        assertEquals("05:30", tt.peek("326", "R", "0", kst("2026-10-19T03:01:00") - 120_000))
        assertEquals(null, tt.peek("326", "R", "0", kst("2026-10-19T05:30:00") - 59_000), "cutoff is strictly +60 s")
        assertTrue(api.requests.all { "date" !in it.url.parameters.names() })
    }

    @Test
    fun bothLateNightNotationsBelongToThePreviousServiceDay() = runTest {
        for (time in listOf("00:10", "24:10")) {
            val clock = FakeClock(kst("2026-12-31T23:58:00"))
            val (tt, api) = repo(clock, """{"service":true,"times":["$time","24:20"]}""")
            assertEquals(DepartureState.Upcoming(time), tt.state("326", "r", "0"))
            clock.millis = kst("2027-01-01T00:08:00")
            assertEquals(time, tt.peek("326", "r", "0", clock.millis - 61_000))
            assertEquals("24:20", tt.peek("326", "r", "0", kst("2027-01-01T00:09:00")))
            assertEquals(1, api.requests.size, "year rollover keeps the service date")
            tt.state("326", "r", "1")
            assertEquals(2, api.requests.size, "directions have separate entries")
        }
    }

    @Test
    fun concurrentStateCallsShareOneRequest() = runTest {
        val clock = FakeClock(kst("2026-10-19T12:00:00"))
        val (tt, api) = repo(clock, """{"date":"20261019","service":true,"times":["13:00"]}""")
        val a = async { tt.state("326", "r", "0") }
        val b = async { tt.state("326", "r", "0") }
        assertEquals(DepartureState.Upcoming("13:00"), a.await())
        assertEquals(DepartureState.Upcoming("13:00"), b.await())
        assertEquals(1, api.requests.size)
    }

    @Test
    fun failuresAndTransientAnswersAreRetriedAfterFiveMinutes() = runTest {
        val start = kst("2026-10-19T12:00:00")
        val clock = FakeClock(start)
        val (tt, api, _) = failing(clock, """{"date":"20261019","service":true,"times":["13:00"]}""")
        assertEquals(DepartureState.None, tt.state("326", "r", "0"))
        clock.millis = start + 5 * 60_000 - 1
        assertEquals(DepartureState.None, tt.state("326", "r", "0"))
        assertEquals(1, api.requests.size, "a failure is cached for five minutes")
        clock.millis = start + 5 * 60_000
        assertEquals(DepartureState.Upcoming("13:00"), tt.state("326", "r", "0"))
        assertEquals(2, api.requests.size)

        for (transient in listOf(
            """{"times":[],"service":false,"reason":"unknown"}""",
            """{"times":[],"service":true,"reason":"retrying"}""",
        )) {
            val c = FakeClock(start)
            val (t, a) = repo(c, transient, """{"date":"20261019","service":true,"times":["13:00"]}""")
            assertEquals(DepartureState.None, t.state("326", "r", "0"))
            c.millis = start + 299_999
            assertEquals(DepartureState.None, t.state("326", "r", "0"))
            assertEquals(1, a.requests.size)
            c.millis = start + 300_000
            assertEquals(DepartureState.Upcoming("13:00"), t.state("326", "r", "0"))
            assertEquals(2, a.requests.size)
        }
        // a known no-service day stays cached for the whole service day
        val c = FakeClock(start)
        val (t, a) = repo(c, """{"times":[],"service":false,"reason":"no-service"}""")
        t.state("326", "r", "0")
        c.millis = start + 6 * 60_000
        assertEquals(DepartureState.None, t.state("326", "r", "0"))
        assertEquals(1, a.requests.size)
    }

    @Test
    fun stateIsUpcomingEndedOrNoneWithoutAMargin() = runTest {
        val now = kst("2026-10-19T00:30:00")
        val (past, _) = repo(FakeClock(now), """{"date":"20261018","service":true,"times":["00:10","23:50"]}""")
        assertEquals(DepartureState.Ended("00:10", "마지막 출발 00:10"), past.state("326", "s", "0"), "00:10 is the last departure of the previous service day")
        val (ended, _) = repo(FakeClock(now), """{"date":"20261018","service":true,"times":["00:10"]}""")
        assertEquals(DepartureState.Ended("00:10", "마지막 출발 00:10"), ended.state("326", "s", "0"))
        val (future, _) = repo(FakeClock(now), """{"date":"20261018","service":true,"times":["00:31","00:40"]}""")
        assertEquals(DepartureState.Upcoming("00:31"), future.state("326", "s", "0"), "state has no +60 s margin")
        assertEquals("00:40", future.peek("326", "s", "0", now), "peek keeps its margin")
        for (body in listOf(
            """{"service":false,"times":["08:00"]}""", """{"service":true,"times":[]}""", """{"times":["08:00"]}""",
        )) {
            val (t, _) = repo(FakeClock(now), body)
            assertEquals(DepartureState.None, t.state("326", "r", "0"), body)
        }
    }

    private suspend fun stateOf(body: String): DepartureState =
        repo(FakeClock(kst("2026-10-19T12:00:00")), body).first.state("326", "c", "0")

    @Test
    fun closedOnlyWithOfficialProof() = runTest {
        val miss = """{"date":"20261019","service":false,"reason":"no-day-type","dayTypeName":"평일","wantedDTCd":"1","offered":["2"],"offeredNames":["일요일·공휴일"],"times":[]"""
        assertEquals(DepartureState.Closed("휴일에만 운행"), stateOf("$miss}"))
        assertEquals(DepartureState.Closed("토요일·공휴일에만 운행"), stateOf("$miss,\"operatesNote\":\"토요일·공휴일\"}"))
        assertEquals(DepartureState.Closed("휴일에만 운행"), stateOf("$miss,\"operatesNote\":\"  \"}"), "a blank note falls back to offered")
        assertEquals(DepartureState.Closed("토·휴일·공휴일에만 운행"), stateOf(miss.replace("[\"2\"]", "[]") + ",\"operatesNote\":\"토·휴일·공휴일\"}"))
        // no-table, unknown and failures claim nothing
        assertEquals(DepartureState.None, stateOf("""{"date":"20261019","service":false,"reason":"no-table","operatesNote":"토요일","offered":[],"times":[]}"""))
        assertEquals(DepartureState.None, stateOf("""{"date":"20261019","service":false,"reason":"unknown","operatesNote":"토요일","times":[]}"""))
        assertEquals(DepartureState.None, stateOf("""{"service":false,"reason":"not-cached","times":[]}"""))
        assertEquals(DepartureState.None, stateOf(miss.replace("[\"2\"]", "[]") + "}"))
        assertEquals(DepartureState.None, stateOf(miss.replace(",\"reason\":\"no-day-type\"", "") + "}"))
        // a confirmed service day keeps its ended/upcoming logic, including the 03:00 service date
        assertEquals(DepartureState.Ended("08:00", "마지막 출발 08:00"), stateOf("""{"date":"20261019","service":true,"times":["08:00"]}"""))
        assertEquals(DepartureState.Upcoming("24:10"), stateOf("""{"date":"20261019","service":true,"times":["24:10"]}"""))
        // the wanted day type names a Sunday miss "휴일" and the offered weekday
        assertEquals(DepartureState.Closed("평일에만 운행"), stateOf(miss.replace("\"평일\"", "\"일요일·공휴일\"").replace("[\"2\"]", "[\"1\"]") + "}"))
    }

    @Test
    fun operatesTextAndClosedMessage() {
        val t = TimetableRepository.Companion
        for ((offered, expected) in listOf(
            listOf("1") to "평일에만 운행", listOf("2") to "휴일에만 운행", listOf("4") to "토요일에만 운행",
            listOf("2", "4") to "토·일·공휴일에만 운행", listOf("4", "2") to "토·일·공휴일에만 운행",
            listOf("1", "2") to "평일·일·공휴일에만 운행", listOf("1", "4") to "평일·토요일에만 운행",
            listOf("1", "4", "2") to "평일·토·일·공휴일에만 운행", listOf("0") to "", listOf("0", "1") to "",
            emptyList<String>() to "", listOf("9") to "",
        )) assertEquals(expected, t.operatesText(offered, null), offered.toString())
        assertEquals("토요일·공휴일에만 운행", t.operatesText(listOf("2"), "토요일·공휴일"))
        assertEquals("토요일에만 운행", t.operatesText(listOf("0"), "토요일"))
        assertEquals("", t.operatesText(emptyList(), "  "))
        assertEquals("오늘(평일)은 운행하지 않아요 · 토요일·공휴일에만 운행", t.closedMessage("평일", listOf("2"), "토요일·공휴일"))
        assertEquals("오늘(휴일)은 운행하지 않아요 · 평일에만 운행", t.closedMessage("일요일·공휴일", listOf("1"), null))
        assertEquals("오늘(평일)은 운행하지 않아요", t.closedMessage("평일", emptyList(), null))
        assertEquals("오늘은 운행하지 않아요 · 평일에만 운행", t.closedMessage("", listOf("1"), null))
    }

    @Test
    fun lastBusTagAndShortTrip() = runTest {
        val clock = FakeClock(kst("2026-10-19T22:00:00"))
        val body = """{"date":"20261019","service":true,"times":["21:00","23:10","00:10"],
            "last":{"time":"00:10","endAt":"서부정류장","endTime":"00:55","short":true},
            "shortTrips":[{"time":"23:10","endAt":"북부정류장"},{"time":"00:10","endAt":"서부정류장"},{"time":"??","endAt":"x"},{"time":"22:30","endAt":" "}]}"""
        val (tt, _) = repo(clock, body)
        assertEquals("", tt.lastBusTag("326", "l", "0"), "pending: no claim")
        assertNull(tt.shortTripAt("326", "l", "0", "00:10"))
        assertEquals(DepartureState.Upcoming("23:10"), tt.state("326", "l", "0"))
        assertEquals("북부정류장", tt.shortTripAt("326", "l", "0", "23:10"))
        assertEquals("서부정류장", tt.shortTripAt("326", "l", "0", "00:10"))
        assertEquals("서부정류장", tt.shortTripAt("326", "l", "0", "24:10"), "00:10 and 24:10 are the same service-day minute")
        assertNull(tt.shortTripAt("326", "l", "0", "00:11"))
        assertNull(tt.shortTripAt("326", "l", "0", "22:30"), "blank endAt entries are dropped")
        assertEquals("서부정류장까지 운행", tt.lastBusTag("326", "l", "0"))
        assertEquals("서부정류장까지 운행", tt.lastBusTag("326", "l", "0", "00:10"))
        assertEquals("", tt.lastBusTag("326", "l", "0", "00:11"), "exact by default")
        assertEquals("서부정류장까지 운행", tt.lastBusTag("326", "l", "0", "00:11", 1))
        assertEquals("", tt.lastBusTag("326", "l", "0", "23:10", 1), "another short trip is not the last bus")
        clock.millis = kst("2026-10-20T00:30:00")
        assertEquals(DepartureState.Ended("00:10", "마지막 출발 00:10 · 막차 서부정류장까지 운행"), tt.state("326", "l", "0"))

        // a last bus that reaches the terminus, old responses and malformed ones claim nothing
        for (last in listOf(
            """"last":{"time":"23:10","endAt":null,"endTime":null,"short":false}""", "", """"last":null""",
            """"last":{"time":"23:10","short":true}""", """"last":{"time":"bad","short":true,"endAt":"x"}""",
        )) {
            val (p, _) = repo(FakeClock(kst("2026-10-19T22:00:00")), """{"date":"20261019","service":true,"times":["23:10"]${if (last.isEmpty()) "" else ",$last"}}""")
            p.state("326", "p", "0")
            assertEquals("", p.lastBusTag("326", "p", "0", "23:10", 1), last)
            assertNull(p.shortTripAt("326", "p", "0", "23:10"))
        }
        val (closed, _) = repo(FakeClock(kst("2026-10-19T22:00:00")), """{"date":"20261019","service":false,"reason":"no-day-type","times":[],"last":{"time":"23:10","short":true,"endAt":"x"}}""")
        closed.state("326", "c", "0")
        assertEquals("", closed.lastBusTag("326", "c", "0", "23:10"), "no service, no claim")
    }

    @Test
    fun routeTodayFromTrips() = runTest {
        val noon = kst("2026-10-19T12:00:00")
        val clock = FakeClock(noon)
        val body = """{"service":[],"today":{"date":"20261019","dayType":"1","dayTypeName":"평일","service":false,"reason":"no-day-type","offered":["2"],"operatesNote":"토요일·공휴일"}}"""
        val (tt, api) = repo(clock, body)
        assertNull(tt.today("팔공2"))
        val today = tt.loadToday("팔공2")
        assertEquals(false, today?.service)
        assertEquals("no-day-type", today?.reason)
        assertEquals("오늘(평일)은 운행하지 않아요 · 토요일·공휴일에만 운행", today?.text)
        assertEquals("/api/routes/trips", api.requests.single().url.encodedPath)
        assertEquals("팔공2", api.requests.single().url.parameters["routeNo"])
        tt.loadToday("팔공2")
        assertEquals(1, api.requests.size, "cached for the service day")
        clock.millis = kst("2026-10-20T02:59:00")
        assertEquals(false, tt.today("팔공2")?.service, "same service day")
        clock.millis = kst("2026-10-20T03:00:00")
        assertNull(tt.today("팔공2"), "the next service day asks again")
        tt.loadToday("팔공2")
        assertEquals(2, api.requests.size)
        // today missing or unknown service: nothing is claimed; a service day gives an empty text
        for (b in listOf("""{"service":[]}""", """{"today":null}""", """{"today":{"service":null}}""")) {
            val (t, _) = repo(FakeClock(noon), b)
            assertNull(t.loadToday("504"), b)
        }
        val (open, _) = repo(FakeClock(noon), """{"today":{"service":true,"dayTypeName":"평일"}}""")
        assertEquals("", open.loadToday("504")?.text)
        // failure: null, not asked again for five minutes
        val c = FakeClock(noon)
        val (f, fa, _) = failing(c, body)
        assertNull(f.loadToday("팔공2"))
        assertNull(f.loadToday("팔공2"))
        assertEquals(1, fa.requests.size)
        c.millis = noon + 6 * 60_000
        assertEquals(false, f.loadToday("팔공2")?.service)
        assertEquals(2, fa.requests.size)
        // a response the caller already has fills the cache without a request
        val (m, ma) = repo(FakeClock(noon), body)
        m.rememberToday("팔공3", net.hanggok.dgbus.model.TripsToday(service = false, reason = "no-day-type", dayTypeName = "평일", offered = listOf("2"), operatesNote = "토요일"))
        assertEquals("오늘(평일)은 운행하지 않아요 · 토요일에만 운행", m.today("팔공3")?.text)
        assertEquals(0, ma.requests.size)
    }
}
