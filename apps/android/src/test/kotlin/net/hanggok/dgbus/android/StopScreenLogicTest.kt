package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.screens.stop.StopItem
import net.hanggok.dgbus.android.screens.stop.busLineText
import net.hanggok.dgbus.android.screens.stop.cellView
import net.hanggok.dgbus.android.screens.stop.crumbLabel
import net.hanggok.dgbus.android.screens.stop.emptyMessage
import net.hanggok.dgbus.android.screens.stop.footerLines
import net.hanggok.dgbus.android.screens.stop.isStopFavorite
import net.hanggok.dgbus.android.screens.stop.signRegion
import net.hanggok.dgbus.android.screens.stop.starStopsOf
import net.hanggok.dgbus.android.screens.stop.stopItems
import net.hanggok.dgbus.android.screens.stop.stopNumberLine
import net.hanggok.dgbus.android.screens.stop.trackBus
import net.hanggok.dgbus.store.ArrivalGroupUi
import net.hanggok.dgbus.store.ArrivalRowUi
import net.hanggok.dgbus.store.BusLineUi
import net.hanggok.dgbus.store.CurRouteBlockUi
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.StopUiState
import net.hanggok.dgbus.store.TimeCellUi
import net.hanggok.dgbus.android.screens.stop.BlockAction
import net.hanggok.dgbus.android.screens.stop.BlockButton
import net.hanggok.dgbus.android.screens.stop.blockButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StopScreenLogicTest {
    private val noCell = TimeCellUi("", "—", false, false)

    private fun row(
        label: String = "범물동 방면",
        t1: TimeCellUi = TimeCellUi("3정거장 전", "5분", false, false),
        routeId: String? = "r1",
        ended: Boolean = false,
    ) = ArrivalRowUi(routeId, "0", label, BusLineUi("3정거장 전", "반월당", true, "1234"), null, t1, noCell, ended, false)

    private fun group(no: String, children: List<ArrivalRowUi> = emptyList(), open: Boolean = false, head: ArrivalRowUi = row()) =
        ArrivalGroupUi(no, "3", false, head, children, open)

    @Test
    fun loadingUntilFirstResponse() {
        val items = stopItems(StopUiState(bsId = "1"), showLiveTime = false)
        assertEquals(listOf(StopItem.Note("불러오는 중…", loading = true)), items)
    }

    @Test
    fun failedLookupWithoutDataShowsTheErrorOnce() {
        val err = "정류장 정보 불러오기 실패: timeout"
        val state = StopUiState(bsId = "1", loaded = true, footer = listOf(err))
        val items = stopItems(state, showLiveTime = false)
        assertEquals(listOf<StopItem>(StopItem.Note(err)), items)
    }

    @Test
    fun emptyListMessages() {
        assertEquals("정차 노선 없음", emptyMessage(StopUiState(bsId = "1", loaded = true)))
        assertEquals("노선 정보 준비 중", emptyMessage(StopUiState(bsId = "1", loaded = true, footer = listOf("12:00:00 기준", "노선 정보 준비 중"))))
    }

    @Test
    fun clockFooterOnlyWithLiveTimeSetting() {
        val footer = listOf("12:00:00 기준", "도착 정보 일시 오류")
        assertEquals(listOf("도착 정보 일시 오류"), footerLines(footer, showLiveTime = false))
        assertEquals(footer, footerLines(footer, showLiveTime = true))
    }

    @Test
    fun groupsOpenOnlyWhenTheyHaveChildren() {
        val one = group("401")
        val many = group("410", children = listOf(row("A 방면"), row("B 방면")), open = true)
        val closed = group("5", children = listOf(row("A 방면")), open = false)
        val state = StopUiState(bsId = "1", loaded = true, groups = listOf(one, many, closed), listLabel = "빠른 순 · 3개 노선", footer = listOf("12:00:00 기준"))
        val items = stopItems(state, showLiveTime = true)
        assertEquals(
            listOf("list-head", "g:401", "g:410", "c:410:0:r1:0", "c:410:1:r1:0", "g:5", "foot"),
            items.map { it.key },
        )
        assertNull((items[1] as StopItem.Group).open)
        assertEquals(true, (items[2] as StopItem.Group).open)
        assertEquals(false, (items[5] as StopItem.Group).open)
        assertEquals(items.map { it.key }.size, items.map { it.key }.toSet().size)
    }

    @Test
    fun onlyTheFirstRunningArrivalIsAccented() {
        val pre = TimeCellUi("", "5분 후 출발", false, true)
        val estimated = TimeCellUi("", "7분", true, false)
        val state = StopUiState(
            bsId = "1", loaded = true, listLabel = "빠른 순 · 4개 노선",
            groups = listOf(
                group("A", head = row(t1 = pre)),
                group("B", head = row(t1 = estimated)),
                group("C"),
                group("D"),
            ),
        )
        val soon = stopItems(state, false).filterIsInstance<StopItem.Group>().map { it.soon }
        assertEquals(listOf(false, false, true, false), soon)
    }

    @Test
    fun currentRouteBlockComesFirstAndLabelsTheListAsStopping() {
        val block = CurRouteBlockUi("401 · 범물동 방면", listOf(BusLineUi("2정거장 전", "반월당", null, null)), 3, 5)
        val state = StopUiState(bsId = "1", loaded = true, currentBlock = block, groups = listOf(group("401")), listLabel = "정차 노선")
        val items = stopItems(state, false)
        assertTrue(items.first() is StopItem.Block)
        assertEquals("정차 노선", (items[1] as StopItem.ListHead).label)
        assertEquals("401", crumbLabel(null, block))
        assertEquals("검색", crumbLabel("검색", block))
        assertNull(crumbLabel(" ", null))
    }

    @Test
    fun timeCellKeepsDepartureClockAndMarksMissingValues() {
        val pre = cellView(TimeCellUi("", "3분 후 출발", false, true, "14:34"))
        assertEquals("14:34", pre.clock)
        assertTrue(pre.pre)
        assertTrue(cellView(noCell).none)
        assertNull(cellView(TimeCellUi("1정거장 전", "곧 도착", false, false)).clock)
    }

    @Test
    fun busLineAddsVehicleNumberOnlyWhenEnabled() {
        val line = BusLineUi("2정거장 전", "반월당 · 저상", true, "1234")
        assertEquals("반월당 · 저상 · 1234", busLineText(line, showVno = true))
        assertEquals("반월당 · 저상", busLineText(line, showVno = false))
        assertEquals("", busLineText(BusLineUi("", "", null, null), showVno = true))
    }

    @Test
    fun trackBusPositionAndFarState() {
        assertNull(trackBus(null, 5))
        val near = trackBus(3, 5)!!
        assertEquals(0.6f, near.fraction, 0.0001f)
        assertEquals(3, near.passedDots)
        assertFalse(near.far)
        val far = trackBus(-1, 5)!!
        assertTrue(far.far)
        assertEquals(0f, far.fraction, 0.0001f)
        assertEquals(1f, trackBus(9, 5)!!.fraction, 0.0001f)
    }

    @Test
    fun signRegionFollowsOfficialRouteType() {
        assertEquals(Region.Gyeongsan, signRegion("G"))
        assertEquals(Region.Yeongcheon, signRegion("93"))
        assertEquals(Region.Daegu, signRegion("3"))
        assertEquals(Region.Unknown, signRegion(null))
    }

    @Test
    fun stopNumberLineNeedsSettingAndId() {
        assertEquals("정류장 · 7001", stopNumberLine("7001", true))
        assertNull(stopNumberLine("7001", false))
        assertNull(stopNumberLine(" ", true))
    }

    @Test
    fun favoritesHelpers() {
        val items = listOf(
            Favorite(id = "7001", kind = FavoriteKind.Stop, title = "반월당", bsId = "7001", lat = 35.8, lng = 128.5),
            Favorite(id = "stop:7002", kind = FavoriteKind.Stop, title = "범어", lat = null, lng = null),
            Favorite(id = "route:401", kind = FavoriteKind.Route, title = "401", routeNo = "401"),
        )
        assertTrue(isStopFavorite(items, "7001"))
        assertFalse(isStopFavorite(items, "401"))
        val stars = starStopsOf(items)
        assertEquals(listOf("7001"), stars.map { it.bsId })
    }

    @Test
    fun blockButtonsFollowPrimaryThenReverse() {
        val base = CurRouteBlockUi("401 · 범물동 방면", emptyList(), null, 5)
        assertEquals(
            listOf(
                BlockButton(BlockAction.Follow, "이 버스 따라가기", primary = true),
                BlockButton(BlockAction.Reverse, "반대 방향", primary = false),
            ),
            blockButtons(base.copy(followVehicleId = "v1", reverseDir = "1")),
        )
    }

    @Test
    fun noBusOnTheMapMeansNoFollowButtonAndCircularMeansNoReverse() {
        val base = CurRouteBlockUi("401 · 범물동 방면", emptyList(), null, 5)
        assertEquals(listOf(BlockAction.Reverse), blockButtons(base.copy(reverseDir = "0")).map { it.action })
        assertEquals(listOf(BlockAction.Follow), blockButtons(base.copy(followVehicleId = "v1")).map { it.action })
        assertTrue(blockButtons(base).isEmpty())
        assertTrue(blockButtons(base.copy(followVehicleId = "", reverseDir = "")).isEmpty())
    }
}
