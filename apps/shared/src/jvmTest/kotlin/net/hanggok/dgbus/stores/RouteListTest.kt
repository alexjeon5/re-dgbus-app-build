package net.hanggok.dgbus.stores

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.RouteInfo
import net.hanggok.dgbus.model.RouteStop
import net.hanggok.dgbus.model.ServiceSection
import net.hanggok.dgbus.model.TripsToday
import net.hanggok.dgbus.model.RoundTrip
import net.hanggok.dgbus.store.BranchInfo
import net.hanggok.dgbus.store.Freshness
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.NearStop
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RepChoice
import net.hanggok.dgbus.store.RouteListInput
import net.hanggok.dgbus.store.RouteListRowUi
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.SeqKind
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.buildLineIndex
import net.hanggok.dgbus.store.buildRouteList
import net.hanggok.dgbus.store.busIndex
import net.hanggok.dgbus.store.busRowPassed
import net.hanggok.dgbus.store.fmtDistText
import net.hanggok.dgbus.store.gpsAgeSec
import net.hanggok.dgbus.store.orderBySegment
import net.hanggok.dgbus.store.routeClosedText
import net.hanggok.dgbus.store.routeFreshness
import net.hanggok.dgbus.store.routeStatus
import net.hanggok.dgbus.store.routeSubtitle
import net.hanggok.dgbus.store.routeTypeLabel
import net.hanggok.dgbus.store.serviceLineText
import net.hanggok.dgbus.store.shortStop
import net.hanggok.dgbus.store.toMeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val NOW = 1_800_000_000_000L // any fixed instant

internal fun vehicle(
    id: String, seq: Int?, kind: SeqKind? = SeqKind.Next, routeId: String? = "r", lat: Double? = null, lng: Double? = 128.6,
    gpsTm: String? = null, basis: PositionBasis = PositionBasis.Precise, dir: String = "0", speed: Double? = 0.0,
) = VehicleUi(
    id = id, plate = id, routeId = routeId, routeNo = "101", routeTCd = null, dirLabel = null, region = Region.Daegu,
    express = false, lowFloor = false, model = null, modelYear = null, lat = lat, lng = if (lat == null) null else lng,
    heading = null, basis = basis, speedKmh = speed, distM = null, approaching = null, inRadius = null,
    moveDir = dir, seq = seq, seqKind = kind, gpsTm = gpsTm,
)

/** `gpsTm` "HHMMSS" KST of a fix [sec] seconds before [NOW]. */
private fun gpsAgo(sec: Int): String {
    val t = (((NOW / 1000 + 9 * 3600) % 86400).toInt() - sec + 86400) % 86400
    return "%02d%02d%02d".format(t / 3600, t / 60 % 60, t % 60)
}

private fun stops(prefix: String, n: Int, lat0: Double = 35.8, step: Double = 0.1) =
    (0 until n).map { RouteStopUi("$prefix$it", "Stop $it", it + 1, lat0 + it * step, 128.6) }

private fun ids(ids: List<String>, from: Int = 1) = ids.mapIndexed { k, id -> RouteStopUi(id, id, k + from, 35.0, 128.0) }

private fun input(
    infos: List<BranchInfo>, vehicles: List<VehicleUi>, followed: String? = null, branchAll: Boolean = true, listBranchId: String? = null,
    forkOpen: Set<String> = emptySet(), me: LatLng? = null, trips: Map<String, Int> = emptyMap(), rep: RepChoice? = null,
    labels: Map<String, String> = infos.associate { it.routeId to it.routeId.uppercase() + "가지" },
) = RouteListInput(
    dir = "0", circular = false, infos = infos, labels = labels, branchCount = infos.size, vehicles = vehicles, branchAll = branchAll,
    listBranchId = listBranchId, forkOpen = forkOpen, followedId = followed, me = me, tripCounts = trips, rep = rep, nowMs = NOW,
)

private fun branch(id: String, list: List<RouteStopUi>, lines: List<List<LatLng>> = emptyList()) =
    BranchInfo(id, mapOf("0" to list), if (lines.isEmpty()) emptyMap() else mapOf("0" to lines))

private fun List<RouteListRowUi>.busIds() = filterIsInstance<RouteListRowUi.Bus>().map { it.vehicle.id }
private fun List<RouteListRowUi>.stopNames() = filterIsInstance<RouteListRowUi.Stop>().map { it.stop.name }

class RouteListTest {
    private val prev = RouteStopUi("p", "p", 1, 35.80, 128.6)
    private val next = RouteStopUi("n", "n", 2, 35.90, 128.6)
    private fun at(id: String, lat: Double) = vehicle(id, 2, lat = lat, lng = 128.6)

    @Test
    fun sameSegmentBusesRunPreviousStopSideFirst() {
        val a = at("near-next", 35.88)
        val b = at("near-prev", 35.82)
        val c = at("mid", 35.85)
        assertEquals(listOf("near-prev", "mid", "near-next"), orderBySegment(listOf(a, b, c), prev, next).map { it.id })
        val unknown = vehicle("stop-level", 2, lat = null)
        val t1 = at("t1", 35.85)
        val t2 = at("t2", 35.85)
        assertEquals(listOf("stop-level", "t1", "t2", "near-next"), orderBySegment(listOf(a, t1, unknown, t2), prev, next).map { it.id })
        assertEquals(listOf("near-prev", "near-next"), orderBySegment(listOf(a, b), null, next).map { it.id })
        val single = listOf(a)
        assertTrue(orderBySegment(single, prev, next) === single)
        assertEquals("near-next", orderBySegment(listOf(a, b), prev, null)[0].id)
        val input = listOf(a, b)
        orderBySegment(input, prev, next)
        assertEquals(listOf("near-next", "near-prev"), input.map { it.id })
    }

    @Test
    fun sameSegmentOrderFollowsTheLineWhenItBends() {
        val b = 35.8 to 128.6
        fun p(dy: Double, dx: Double) = LatLng(b.first + dy, b.second + dx)
        val line = listOf(listOf(p(0.0, 0.0), p(0.05, 0.0), p(0.1, 0.0), p(0.1, 0.002), p(0.1, 0.004), p(0.05, 0.004), p(0.01, 0.004)))
        val pv = RouteStopUi("p", "p", 1, b.first, b.second)
        val nx = RouteStopUi("n", "n", 2, b.first + 0.01, b.second + 0.004)
        fun v(id: String, q: LatLng) = vehicle(id, 2, lat = q.lat, lng = q.lng)
        val ascending = v("ascending", p(0.03, 0.0))
        val tip = v("tip", p(0.1, 0.002))
        val returning = v("returning", p(0.05, 0.004))
        val input = listOf(tip, returning, ascending)
        assertEquals(listOf("ascending", "tip", "returning"), orderBySegment(input, pv, nx, line).map { it.id })
        assertEquals(listOf("tip", "returning", "ascending"), orderBySegment(input, pv, nx, null).map { it.id })
        assertEquals(listOf("tip", "returning", "ascending"), orderBySegment(input, pv, nx, listOf(listOf(p(0.0, 0.0)))).map { it.id })
        assertEquals(7, buildLineIndex(line)!!.lat.size)
        assertNull(buildLineIndex(null))
    }

    @Test
    fun passedHelperCoversBucketsBoundaryAndFollowedOrder() {
        fun passed(nextIdx: Int? = 2, passedBefore: Int = 2, isFollowed: Boolean = false, above: Boolean = true) =
            busRowPassed(nextIdx, passedBefore, isFollowed, above)
        assertTrue(passed(nextIdx = 1))
        assertTrue(passed(nextIdx = 2))
        assertFalse(passed(nextIdx = 3))
        assertFalse(passed(isFollowed = true))
        assertFalse(passed(above = false))
        assertFalse(passed(nextIdx = null))
        assertFalse(passed(passedBefore = -1))
    }

    @Test
    fun renderedRowsOrderOverlappingBusesInsideTheSegment() {
        val list = stops("s", 4)
        // between stop 1 (35.9) and stop 2 (36.0), listed in the wrong order
        val early = vehicle("early", 3, lat = 35.911)
        val mid = vehicle("mid", 3, lat = 35.95)
        val late = vehicle("late", 3, lat = 35.985)
        val res = buildRouteList(input(listOf(branch("r", list)), listOf(late, early, mid)))
        assertEquals(listOf("early", "mid", "late"), res.rows.busIds())
        // the three buses sit before the third stop row
        val kinds = res.rows.map { it::class.simpleName }
        assertEquals(listOf("Stop", "Stop", "Bus", "Bus", "Bus", "Stop", "Stop"), kinds)
    }

    @Test
    fun followedBusDimsEverythingBehindIt() {
        val list = ids(listOf("s0", "s1", "s2", "s3")).map { it.copy(lat = 35.87, lng = 128.6) }
        val buses = listOf(
            vehicle("before", 2), vehicle("at-previous", 2, SeqKind.At), vehicle("same-before", 3), vehicle("followed", 3),
            vehicle("same-after", 3), vehicle("below", 3, SeqKind.At), vehicle("last", 4, SeqKind.At),
        )
        val res = buildRouteList(input(listOf(branch("r", list)), buses, followed = "followed"))
        val rows = res.rows.filterIsInstance<RouteListRowUi.Bus>().associateBy { it.vehicle.id }
        for (id in listOf("before", "at-previous", "same-before")) assertTrue(rows.getValue(id).passedBehind, id)
        for (id in listOf("followed", "same-after", "below", "last")) assertFalse(rows.getValue(id).passedBehind, id)
        assertTrue(rows.getValue("followed").followed)
        // the stops behind the followed bus are dim: it runs toward stop 3 (index 2), so stops 0 and 1 are passed
        val passed = res.rows.filterIsInstance<RouteListRowUi.Stop>().map { it.passed }
        assertEquals(listOf(true, true, false, false), passed)
        assertEquals(2, res.passedBefore)
        val clear = buildRouteList(input(listOf(branch("r", list)), buses, followed = null))
        assertTrue(clear.rows.filterIsInstance<RouteListRowUi.Bus>().none { it.passedBehind })
        assertTrue(clear.rows.filterIsInstance<RouteListRowUi.Stop>().none { it.passed })
    }

    @Test
    fun lostOrOtherDirectionFollowedBusNeverDimsRows() {
        val list = ids(listOf("s0", "s1", "s2", "s3"))
        val base = listOf(vehicle("behind", 2, SeqKind.At))
        fun dimmed(f: VehicleUi): Boolean {
            val res = buildRouteList(input(listOf(branch("r", list)), base + f, followed = "followed"))
            return res.rows.filterIsInstance<RouteListRowUi.Bus>().any { it.passedBehind }
        }
        assertTrue(dimmed(vehicle("followed", 4)))
        assertFalse(dimmed(vehicle("followed", 4, dir = "1")))
        assertFalse(dimmed(vehicle("followed", null, null)))
        assertFalse(dimmed(vehicle("followed", 4, gpsTm = gpsAgo(60)))) // older than 30 s: lost
    }

    @Test
    fun nearMeRowGetsTheDistanceAndBusesTheStopsToGo() {
        val list = stops("s", 4)
        val me = LatLng(35.9 + 0.0003, 128.6)
        val res = buildRouteList(input(listOf(branch("r", list)), listOf(vehicle("a", 1, SeqKind.At, lat = 35.8), vehicle("b", 2, SeqKind.Next, lat = 35.85)), me = me))
        assertEquals(1, res.near!!.i)
        val near = res.rows.filterIsInstance<RouteListRowUi.Stop>().single { it.nearMe }
        assertEquals("Stop 1", near.stop.name)
        assertEquals("30m", near.distText)
        val tome = res.rows.filterIsInstance<RouteListRowUi.Bus>().associate { it.vehicle.id to it.toMeText }
        assertEquals("내 근처 정류장까지 1정거장", tome["a"])
        assertEquals("다음은 내 근처 정류장", tome["b"])
    }

    @Test
    fun busTextsMatchTheWeb() {
        val s = listOf(RouteStopUi("a", "a", 1, 35.0, 128.0), RouteStopUi("b", "b", 2, 35.0, 128.0), RouteStopUi("c", "c", 3, 35.0, 128.0))
        val near = NearStop(2, 10.0)
        assertEquals("내 근처 정류장까지 2정거장", toMeText(vehicle("x", 1, SeqKind.At), s, near))
        assertEquals("내 근처 정류장 정차 중", toMeText(vehicle("x", 3, SeqKind.At), s, near))
        assertEquals(null, toMeText(vehicle("x", 3), s, NearStop(1, 1.0)))
        assertEquals(1.0, busIndex(vehicle("x", 2, SeqKind.At), s))
        assertEquals(0.5, busIndex(vehicle("x", 2, SeqKind.Next), s))
        assertNull(busIndex(vehicle("x", 9), s))
        // stale fix: "위치 지연" with the speed and age left out for stop-level only
        val live = buildRouteList(input(listOf(branch("r", s)), listOf(vehicle("l", 2, SeqKind.At, lat = 35.0, gpsTm = null, speed = 30.0)))).rows.filterIsInstance<RouteListRowUi.Bus>().single()
        assertEquals(listOf("실시간", "30km/h"), live.meta)
        val stopLevel = buildRouteList(input(listOf(branch("r", s)), listOf(vehicle("l", 2, SeqKind.At, basis = PositionBasis.StopLevel)))).rows.filterIsInstance<RouteListRowUi.Bus>().single()
        assertEquals(listOf("정류장 단위"), stopLevel.meta)
        assertEquals(Freshness.StopLevel, routeFreshness(vehicle("l", 2, basis = PositionBasis.StopLevel), NOW))
    }

    @Test
    fun otherBranchBusesShowOnSharedStopsOnly() {
        // merged: s1 and s3 are core, s2 / x1 fold into a fork
        val a = branch("a", ids(listOf("s1", "s2", "s3")))
        val b = branch("b", ids(listOf("s1", "x1", "s3")))
        val merged = buildRouteList(input(listOf(a, b), listOf(vehicle("v3", 3, SeqKind.At, routeId = "b"), vehicle("v2", 2, SeqKind.At, routeId = "b"))))
        assertEquals(listOf("v3"), merged.rows.busIds())

        // not merged: the representative branch a lists b's bus while it stands on a stop a also passes
        val a2 = branch("a", ids(listOf("s1", "a1", "a2", "a3", "s9")))
        val b2 = branch("b", ids(listOf("s1", "b1", "b2", "b3", "s9")))
        val trips = mapOf("a" to 9)
        val shared = buildRouteList(input(listOf(a2, b2), listOf(vehicle("on-s9", 5, SeqKind.At, routeId = "b")), trips = trips))
        assertEquals(listOf("on-s9"), shared.rows.busIds())
        val own = buildRouteList(input(listOf(a2, b2), listOf(vehicle("on-b1", 2, SeqKind.At, routeId = "b")), trips = trips))
        assertTrue(own.rows.busIds().isEmpty())
    }

    private val forkA = branch("a", ids(listOf("s1", "s2", "a1", "s3", "s4")))
    private val forkB = branch("b", ids(listOf("s1", "s2", "b1", "s3", "s4")))

    @Test
    fun forkRowsFoldBranchOnlyStopsAndCountTheirBuses() {
        val buses = listOf(vehicle("va", 3, SeqKind.At, routeId = "a"), vehicle("vb", 4, SeqKind.At, routeId = "b"))
        val closed = buildRouteList(input(listOf(forkA, forkB), buses)).rows
        val head = closed.filterIsInstance<RouteListRowUi.ForkHead>().single()
        assertEquals("갈래 2개 · 정류장 2개", head.label)
        assertEquals("0|2", head.key)
        assertEquals(1, head.busCount)
        assertFalse(head.open)
        assertEquals(listOf("vb"), closed.busIds()) // b's s3 is a core stop; a's bus hides in the fork
        assertEquals(listOf("s1", "s2", "s3", "s4"), closed.stopNames())

        val open = buildRouteList(input(listOf(forkA, forkB), buses, forkOpen = setOf("0|2"))).rows
        assertTrue(open.filterIsInstance<RouteListRowUi.ForkHead>().single().open)
        assertEquals(listOf("A가지", "B가지"), open.filterIsInstance<RouteListRowUi.ForkBranch>().map { it.label })
        assertEquals(listOf("s1", "s2", "a1", "b1", "s3", "s4"), open.stopNames())
        assertEquals(setOf("va", "vb"), open.busIds().toSet())
    }

    @Test
    fun aFollowedBusInsideAForkOpensIt() {
        val rows = buildRouteList(input(listOf(forkA, forkB), listOf(vehicle("va", 3, SeqKind.At, routeId = "a")), followed = "va")).rows
        assertTrue(rows.filterIsInstance<RouteListRowUi.ForkHead>().single().open)
    }

    @Test
    fun littleOverlapShowsTheBusiestBranchAndKeepsIt() {
        val a = branch("a", ids(listOf("s1", "a1", "a2", "a3", "s9")))
        val b = branch("b", ids(listOf("s1", "b1", "b2", "b3", "s9")))
        fun veh(id: String, r: String, seq: Int) = vehicle(id, seq, SeqKind.At, routeId = r)
        val first = buildRouteList(input(listOf(a, b), listOf(veh("1", "a", 2), veh("2", "b", 2), veh("3", "b", 3))))
        assertEquals("대표 가지노선 B가지 기준", first.repNote)
        assertEquals("b", first.listBranchId)
        assertTrue("b1" in first.rows.stopNames() && "a1" !in first.rows.stopNames())
        assertEquals(RepChoice("0", "b"), first.rep)
        // buses of the other branch now outnumber it, the choice stays
        val later = buildRouteList(input(listOf(a, b), listOf(veh("4", "a", 3), veh("5", "a", 4)), rep = first.rep))
        assertEquals("대표 가지노선 B가지 기준", later.repNote)
    }

    @Test
    fun officialTripCountsDecideTheRepresentative() {
        val a = branch("a", ids(listOf("s1", "a1", "a2", "a3", "s9")))
        val b = branch("b", ids(listOf("s1", "b1", "b2", "b3", "s9")))
        val res = buildRouteList(input(listOf(a, b), listOf(vehicle("2", 2, SeqKind.At, routeId = "b")), trips = mapOf("a" to 9, "b" to 2)))
        assertEquals("대표 가지노선 A가지 (하루 9회) 기준", res.repNote)
    }

    @Test
    fun aChosenBranchListsOnlyItsOwnBuses() {
        val a = branch("a", ids(listOf("s1", "a1", "a2", "s9")))
        val b = branch("b", ids(listOf("s1", "b1", "b2", "s9")))
        val buses = listOf(vehicle("va", 2, SeqKind.At, routeId = "a"), vehicle("vb", 2, SeqKind.At, routeId = "b"))
        val res = buildRouteList(input(listOf(a, b), buses, branchAll = false, listBranchId = "b"))
        assertEquals(listOf("vb"), res.rows.busIds())
        assertEquals("", res.repNote)
        assertEquals("b", res.listBranchId)
    }

    @Test
    fun textHelpers() {
        assertEquals("급행", routeTypeLabel("101", "1"))
        assertEquals("경산", routeTypeLabel("101", "G"))
        assertEquals("경산", routeTypeLabel("101", "91"))
        assertEquals("영천", routeTypeLabel("55", "Y"))
        assertEquals("영천", routeTypeLabel("55", "93"))
        assertEquals("칠곡", routeTypeLabel("칠곡3", "C"))
        assertEquals("칠곡", routeTypeLabel("3", "92"))
        assertEquals("급행", routeTypeLabel("급행1", null))
        assertEquals("지선", routeTypeLabel("수성3", null))
        assertEquals("간선", routeTypeLabel("401", null))
        assertEquals("직행", routeTypeLabel("직행2", null))
        assertEquals("A B", shortStop(" A (종점)  B "))
        assertEquals("10m", fmtDistText(3.0))
        assertEquals("120m", fmtDistText(118.0))
        assertEquals("1.2km", fmtDistText(1234.0))
    }

    @Test
    fun subtitleAndStatus() {
        fun info(vararg names: String, round: Boolean = false) = RouteInfo(
            "r", mapOf("0" to names.mapIndexed { i, n -> RouteStop("b$i", n, i + 1) }), emptyMap(), if (round) RoundTrip("0", 2) else null,
        )
        assertEquals("가 ↔ 나", routeSubtitle(listOf(info("가", "중", "나")), "101", "3"))
        assertEquals("가 왕복", routeSubtitle(listOf(info("가", "중", "나", round = true)), "101", "3"))
        assertEquals("가 순환", routeSubtitle(listOf(info("가", "중", "가 (종점)")), "101", "3"))
        assertEquals("간선", routeSubtitle(emptyList(), "101", "3"))
        assertEquals("실시간 · 3초 전" to false, routeStatus(LiveMode.Precise, 3))
        assertEquals("실시간 · 1초 전" to false, routeStatus(LiveMode.Precise, 0))
        assertEquals("실시간 · 12초 전" to true, routeStatus(LiveMode.Precise, 12))
        assertEquals("공식 대체 위치" to true, routeStatus(LiveMode.Fallback, 2))
        assertEquals("정류장 단위 위치" to true, routeStatus(LiveMode.Stop, null))
        assertEquals("연결 오류" to true, routeStatus(LiveMode.Error, null))
        assertEquals("조회 중" to true, routeStatus(LiveMode.Starting, null))
    }

    @Test
    fun gpsAgeIsMeasuredInKst() {
        // 2026-10-19 10:10:30 KST
        val now = Instant("2026-10-19T10:10:30+09:00")
        assertEquals(30, gpsAgeSec("101000", now))
        assertEquals(null, gpsAgeSec("", now))
        assertEquals(null, gpsAgeSec("210000", now)) // 13 h ago: too old to mean anything
        assertEquals(38430, gpsAgeSec("233000", now)) // last evening, 10 h 40 min ago
    }

    @Test
    fun serviceAndClosedLines() {
        val s = listOf(
            ServiceSection("A방면", "05:30", "가", "22:10", "나"),
            ServiceSection("B방면", "06:00", "다", "23:20", "라"),
        )
        assertEquals("첫차 05:30 (가) · 막차 23:20 (라)", serviceLineText(s))
        assertEquals("첫차 06:00 (다) · 막차 23:20 (라)", serviceLineText(s.drop(1)))
        assertEquals(listOf("A방면 · 첫차 05:30 · 막차 22:10", "B방면 · 첫차 06:00 · 막차 23:20"), net.hanggok.dgbus.store.serviceRowTexts(s))
        assertEquals("", serviceLineText(emptyList()))
        assertEquals("", routeClosedText(null))
        assertEquals("", routeClosedText(TripsToday(service = true)))
        assertEquals(
            "오늘(평일)은 운행하지 않아요 · 토요일에만 운행",
            routeClosedText(TripsToday(service = false, dayTypeName = "평일", offered = listOf("4"))),
        )
        assertEquals("오늘(휴일)은 운행하지 않아요", routeClosedText(TripsToday(service = false, dayTypeName = "일요일·공휴일")))
        assertEquals("오늘은 운행하지 않아요 · 주말에만 운행", routeClosedText(TripsToday(service = false, operatesNote = " 주말 ")))
    }
}

private fun Instant(iso: String): Long = java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
