package net.hanggok.dgbus.stores

import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.store.Arrivals
import net.hanggok.dgbus.store.DepCell
import net.hanggok.dgbus.store.DepartureTexts
import net.hanggok.dgbus.store.ServiceDay
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun kst(iso: String): Long = OffsetDateTime.parse("$iso+09:00").toInstant().toEpochMilli()

/** Ports of the `stop-card.js` / `dep-cell.js` helper cases of `tests/js/route-panel-regression.mjs`. */
class ArrivalsTest {
    private val noon = kst("2026-10-19T12:00:00")

    private val pre = StopArrival(
        routeId = "r", routeNo = "707", moveDir = "0", vhcNo2 = "a",
        arrState = "기점출발예정", bsGap = 0, arrTime = 120, bsNm = "14:34 기점출발예정",
    )
    private val run = StopArrival(
        routeId = "r", routeNo = "707", moveDir = "0", vhcNo2 = "b", lowFloor = true,
        arrState = "", bsGap = 4, arrTime = 360, bsNm = "중간정류장",
    )

    @Test
    fun preDepartureAndEtaTable() {
        assertTrue(Arrivals.isPreDeparture(pre, noon))
        assertFalse(Arrivals.isPreDeparture(run, noon))
        assertEquals("2분 후 출발", Arrivals.etaText(pre, noon))
        val express = pre.copy(arrState = "출발예정", bsNm = "14:52 출발예정", arrTime = 1800)
        assertTrue(Arrivals.isPreDeparture(express, noon))
        assertEquals("14:52 출발", Arrivals.etaText(express, noon))
        assertEquals("14:34 출발", Arrivals.etaText(pre.copy(arrTime = 1800), noon))
        assertEquals("30분 후 출발", Arrivals.etaText(pre.copy(arrTime = 1799), noon))
        assertEquals("50분 후 출발", Arrivals.etaText(pre.copy(arrTime = 3000, bsNm = "기점출발예정"), noon))
        assertEquals("곧 출발", Arrivals.etaText(pre.copy(arrTime = 30), noon))
    }

    @Test
    fun runningEtaTable() {
        assertEquals("6분", Arrivals.etaText(run, noon))
        assertEquals("곧 도착", Arrivals.etaText(run.copy(arrTime = 59), noon))
        assertEquals("곧 도착", Arrivals.etaText(run.copy(arrState = "전", arrTime = 400), noon))
        assertEquals("곧 도착", Arrivals.etaText(run.copy(arrState = "도착", arrTime = null), noon))
        assertEquals("2분", Arrivals.etaText(run.copy(arrTime = 61), noon))
        assertEquals("정보 없음", Arrivals.etaText(run.copy(arrTime = null, arrState = "정보 없음"), noon))
        assertEquals("—", Arrivals.etaText(run.copy(arrTime = null, arrState = null), noon))
    }

    @Test
    fun departClockOnlyForPreDepartureBuses() {
        assertEquals("14:34", Arrivals.departClock(pre, noon))
        assertEquals("", Arrivals.departClock(run, noon))
        assertEquals("", Arrivals.departClock(pre.copy(bsNm = "기점출발예정"), noon))
        assertEquals("9:05", Arrivals.departClock(pre.copy(bsNm = "9:05 기점출발예정"), noon))
        assertEquals("", Arrivals.departClock(pre.copy(bsGap = 2), noon))
    }

    @Test
    fun serviceEndedByTextOrByTheKstNightWindow() {
        val ended = run.copy(bsNm = "운행종료")
        assertTrue(Arrivals.isServiceEnded(ended, noon))
        assertTrue(Arrivals.isServiceEnded(run.copy(bsNm = "x", arrState = "운행종료"), noon))
        assertEquals("운행종료", Arrivals.etaText(ended, noon))
        assertFalse(Arrivals.isPreDeparture(ended.copy(arrState = "기점출발예정", bsGap = 0), noon))
        val first = run.copy(bsGap = 0, arrTime = 9000, bsNm = "기점")
        // 00:39 not yet, 00:40 and 05:19 inside, 05:20 outside; the device time zone does not matter
        assertFalse(Arrivals.isServiceEnded(first, kst("2026-10-19T00:39:59")))
        assertTrue(Arrivals.isServiceEnded(first, kst("2026-10-19T00:40:00")))
        assertTrue(Arrivals.isServiceEnded(first, kst("2026-10-19T05:19:59")))
        assertFalse(Arrivals.isServiceEnded(first, kst("2026-10-19T05:20:00")))
        // a real bus (stops left) or a first bus under two hours away keeps the row alive
        assertFalse(Arrivals.isServiceEnded(first.copy(bsGap = 3), kst("2026-10-19T01:00:00")))
        assertFalse(Arrivals.isServiceEnded(first.copy(arrTime = 7199), kst("2026-10-19T01:00:00")))
        assertTrue(Arrivals.isServiceEnded(first.copy(arrTime = 7200), kst("2026-10-19T01:00:00")))
        assertTrue(Arrivals.isServiceEnded(first.copy(arrTime = null), kst("2026-10-19T01:00:00")))
    }

    @Test
    fun departureTextsTable() {
        val now = kst("2026-10-19T10:10:00")
        fun texts(s: Double?, clock: String = "", at: Long = now) = DepCell.departureTexts(s, clock, at)
        assertEquals(DepartureTexts("18분 뒤", "10:28"), texts(1080.0))
        assertEquals(DepartureTexts("2분 뒤", "10:11"), texts(61.0))
        assertEquals(DepartureTexts("곧", "10:10"), texts(59.0))
        assertEquals(DepartureTexts("20분 뒤", "00:10"), texts(1200.0, "", kst("2026-10-19T23:50:00")))
        // a countdown more than a minute off the official clock follows the clock
        assertEquals(DepartureTexts("18분 뒤", "10:28"), texts(180.0, "10:28"))
        assertEquals(DepartureTexts("18분 뒤", "10:28"), texts(null, "10:28"))
        // within a minute the countdown stays, the clock is still the official one
        assertEquals(DepartureTexts("18분 뒤", "10:28"), texts(1080.0, "10:28"))
        assertEquals(DepartureTexts("", ""), texts(null, ""))
        // a clock already past counts as "곧"
        assertEquals(DepartureTexts("곧", "10:05"), texts(null, "10:05"))
    }

    @Test
    fun departureEpochUsesTheServiceDayWith0300Boundary() {
        // 00:10 right after midnight is still the previous service day's 24:10
        val after = kst("2026-10-19T00:30:00")
        assertEquals(kst("2026-10-19T00:10:00"), DepCell.departureEpoch("00:10", after))
        assertEquals(kst("2026-10-19T00:10:00"), DepCell.departureEpoch("24:10", after))
        // from 03:00 on, 00:10 is the next night
        val morning = kst("2026-10-19T03:00:00")
        assertEquals(kst("2026-10-20T00:10:00"), DepCell.departureEpoch("00:10", morning))
        assertEquals(kst("2026-10-19T02:30:00"), DepCell.departureEpoch("26:30", kst("2026-10-18T12:00:00")))
        assertNull(DepCell.departureEpoch("1:5", after))
        assertNull(DepCell.departureEpoch("10:60", after))
        assertNull(DepCell.departureEpoch(null, after))
    }

    @Test
    fun serviceDateRollsOverAt0300AndAcrossTheYear() {
        assertEquals("20261018", ServiceDay.dateString(kst("2026-10-19T02:59:59")))
        assertEquals("20261019", ServiceDay.dateString(kst("2026-10-19T03:00:00")))
        assertEquals("20261231", ServiceDay.dateString(kst("2027-01-01T00:08:00")))
        assertEquals("20270101", ServiceDay.dateString(kst("2027-01-01T03:00:00")))
        assertEquals("20280229", ServiceDay.dateString(kst("2028-02-29T12:00:00")))
        assertEquals(ServiceDay.epochDay(kst("2026-10-19T12:00:00")), ServiceDay.epochDay("20261019"))
        assertNull(ServiceDay.epochDay("2026-10-19"))
        assertEquals(24 * 60 + 10, ServiceDay.serviceMinutes("00:10"))
        assertEquals(24 * 60 + 10, ServiceDay.serviceMinutes("24:10"))
        assertEquals(3 * 60, ServiceDay.serviceMinutes("03:00"))
    }

    private fun running(minutes: Int, vehicle: String, gap: Int = 2) =
        StopArrival(routeId = "run", routeNo = "101", moveDir = "0", arrTime = minutes * 60, bsGap = gap, vhcNo2 = vehicle)

    @Test
    fun groupBusesRanksLiveBeforeDeparturesAndDeduplicates() {
        val now = kst("2026-10-11T09:00:00")
        val a = running(3, "a")
        val dup = a.copy(arrTime = 240)
        val a2 = running(9, "a2")
        val b = running(5, "b")
        assertEquals(listOf("a", "b", "a2"), Arrivals.groupBuses(listOf(a, dup, a2, b), now).map { it.arrival.vhcNo2 })
        assertEquals(listOf(0, 1, 2), Arrivals.groupBuses(listOf(a, dup, a2, b), now).map { it.rank })
        // a pre-departure bus ranks after every running bus even when it leaves sooner
        val early = StopArrival(routeId = "run", routeNo = "101", moveDir = "0", vhcNo2 = "p", arrState = "기점출발예정", bsGap = 0, arrTime = 60, bsNm = "09:01 기점출발예정")
        assertEquals(listOf("a", "a2", "p"), Arrivals.groupBuses(listOf(early, a2, a), now).map { it.arrival.vhcNo2 })
        // two live entries for the same route clock count once
        val twin = early.copy(vhcNo2 = "q")
        assertEquals(listOf("p"), Arrivals.groupBuses(listOf(early, twin), now).map { it.arrival.vhcNo2 })
        // ended and countdown-less entries are dropped
        assertEquals(emptyList(), Arrivals.groupBuses(listOf(a.copy(arrState = "운행종료"), a.copy(arrTime = null, vhcNo2 = "z")), now))
    }
}
