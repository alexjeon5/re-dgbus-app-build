package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.map.MapDefaults
import net.hanggok.dgbus.map.MotionEngine
import net.hanggok.dgbus.map.planRouteStops
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.TrackChunk
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MapSceneLogicTest {
    private val noon = Instant.parse("2026-01-01T03:00:00Z").toEpochMilli() // 12:00:00 KST

    private fun vehicle(
        id: String = "v1",
        gpsTm: String? = null,
        basis: PositionBasis = PositionBasis.Precise,
        moveDir: String? = null,
        distM: Int? = null,
        routeNo: String = "401",
        withChunk: Boolean = true,
    ) = VehicleUi(
        id = id, plate = "1234", routeId = "r1", routeNo = routeNo, routeTCd = "3", dirLabel = null,
        region = Region.Daegu, express = false, lowFloor = null, model = null, modelYear = null,
        lat = 35.87, lng = 128.6, heading = 90.0, basis = basis, speedKmh = 20.0, distM = distM,
        approaching = null, inRadius = null, moveDir = moveDir, gpsTm = gpsTm,
        chunks = if (withChunk) listOf(TrackChunk(1, 20.0, listOf(LatLng(35.87, 128.6), LatLng(35.87001, 128.6)))) else emptyList(),
    )

    private fun stops(n: Int) = (0 until n).map { RouteStopUi("bs$it", "정류장 $it", it, 35.8 + it * 0.001, 128.6) }

    // --- layer flags ---

    @Test
    fun layerFlagsFollowTheWebLayers() {
        val f = mapFlags(MapLayers())
        assertTrue(f.catalog)
        assertFalse(f.names)
        assertTrue(f.tails)
        assertTrue(f.clusters)
        assertFalse(f.stoppedRings)
        assertTrue(f.expressHi)
        val g = mapFlags(MapLayers(stops = false, names = true, tail = false, cluster = false, stopHi = true, expressHi = false))
        assertFalse(g.catalog)
        assertTrue(g.names)
        assertFalse(g.tails)
        assertFalse(g.clusters)
        assertTrue(g.stoppedRings)
        assertFalse(g.expressHi)
    }

    @Test
    fun screenCanSwitchTheCatalogOffEvenWhenTheLayerIsOn() {
        assertFalse(mapFlags(MapLayers(), showCatalog = false).catalog)
    }

    @Test
    fun zoomGatesOfNamesTailsAndCatalog() {
        assertEquals(17, labelZoomOf(false))
        assertEquals(15, labelZoomOf(true))
        val on = mapFlags(MapLayers())
        assertFalse(tailsActive(on, routeOpen = true, zoom = 13))
        assertTrue(tailsActive(on, routeOpen = true, zoom = 14))
        assertFalse(tailsActive(on, routeOpen = false, zoom = 16))
        assertFalse(tailsActive(mapFlags(MapLayers(tail = false)), routeOpen = true, zoom = 16))
        assertFalse(catalogActive(on, 14))
        assertTrue(catalogActive(on, 15))
        assertFalse(catalogActive(mapFlags(MapLayers(stops = false)), 17))
    }

    // --- vehicle look ---

    @Test
    fun freshFixIsOpaqueAndStaleFixesDimOrHide() {
        val live = vehicleLook(vehicle(gpsTm = "115955"), noon, null, routeOpen = false, activeDir = null)
        assertTrue(live.visible)
        assertTrue(live.live)
        assertEquals(1f, live.alpha)
        val delayed = vehicleLook(vehicle(gpsTm = "115940"), noon, null, false, null)
        assertTrue(delayed.visible)
        assertEquals(0.45f, delayed.alpha)
        val lost = vehicleLook(vehicle(gpsTm = "115900"), noon, null, false, null)
        assertFalse(lost.visible)
    }

    @Test
    fun followedLostBusStaysDimmedAndNeverFades() {
        val lost = vehicleLook(vehicle(gpsTm = "115900"), noon, followedId = "v1", routeOpen = true, activeDir = "0")
        assertTrue(lost.visible)
        assertEquals(0.45f, lost.alpha)
        val delayed = vehicleLook(vehicle(gpsTm = "115940", moveDir = "1"), noon, followedId = "v1", routeOpen = true, activeDir = "0")
        assertEquals(1f, delayed.alpha)
        assertTrue(delayed.highlighted)
    }

    @Test
    fun otherDirectionDimsOnlyOnAnOpenRoute() {
        assertEquals(0.35f, vehicleLook(vehicle(moveDir = "1"), noon, null, routeOpen = true, activeDir = "0").alpha)
        assertEquals(1f, vehicleLook(vehicle(moveDir = "1"), noon, null, routeOpen = false, activeDir = "0").alpha)
        assertEquals(1f, vehicleLook(vehicle(moveDir = "0"), noon, null, true, "0").alpha)
        assertEquals(1f, vehicleLook(vehicle(moveDir = null), noon, null, true, "0").alpha)
    }

    @Test
    fun stopLevelFixIsDrawnDashed() {
        val look = vehicleLook(vehicle(basis = PositionBasis.StopLevel, withChunk = false), noon, null, true, "0")
        assertTrue(look.stopLevel)
        assertTrue(look.visible)
    }

    // --- retention ---

    @Test
    fun rosterKeepsAnUnlistedBusUntilTheGraceEnds() {
        val roster = VehicleRoster(MotionEngine())
        roster.ingest(listOf(vehicle()), 1_000, routeOpen = false, followedId = null)
        assertTrue(roster.contains("v1"))
        assertTrue(roster.ingest(emptyList(), 1_000 + 3_000, routeOpen = false, followedId = null).isEmpty())
        assertTrue(roster.contains("v1"))
        assertEquals(listOf("v1"), roster.ingest(emptyList(), 1_000 + MotionEngine.GRACE_AROUND_MS + 1_000, routeOpen = false, followedId = null))
        assertFalse(roster.contains("v1"))
    }

    @Test
    fun routeGraceIsLongerThanAroundGrace() {
        assertTrue(MotionEngine.GRACE_ROUTE_MS > MotionEngine.GRACE_AROUND_MS)
        val roster = VehicleRoster(MotionEngine())
        roster.ingest(listOf(vehicle()), 0, routeOpen = true, followedId = null)
        roster.ingest(emptyList(), MotionEngine.GRACE_AROUND_MS + 1_000, routeOpen = true, followedId = null)
        assertTrue(roster.contains("v1"))
        roster.ingest(emptyList(), MotionEngine.GRACE_ROUTE_MS + 1_000, routeOpen = true, followedId = null)
        assertFalse(roster.contains("v1"))
    }

    @Test
    fun followedBusIsKeptUntilTheFollowLostLimit() {
        val roster = VehicleRoster(MotionEngine())
        roster.ingest(listOf(vehicle()), 0, routeOpen = true, followedId = "v1")
        var t = 0L
        while (t < MotionEngine.FOLLOW_LOST_MS - 5_000) {
            t += 5_000
            roster.ingest(emptyList(), t, routeOpen = true, followedId = "v1")
            assertTrue("kept at $t", roster.contains("v1"))
        }
        repeat(4) {
            t += 5_000
            roster.ingest(emptyList(), t, routeOpen = true, followedId = "v1")
        }
        assertFalse(roster.contains("v1"))
    }

    @Test
    fun rosterKeepsTheLatestVehicleAndClears() {
        val roster = VehicleRoster(MotionEngine())
        roster.ingest(listOf(vehicle(distM = 100)), 0, false, null)
        roster.ingest(listOf(vehicle(distM = 50)), 1_000, false, null)
        assertEquals(50, roster["v1"]?.distM)
        assertEquals(listOf("v1"), roster.clear())
        assertNull(roster["v1"])
    }

    // --- camera maths ---

    @Test
    fun cameraShiftIsHalfTheInsetDifference() {
        assertEquals(0.0 to 200.0, cameraShiftPx(MapInsetsPx(bottom = 400), 1080, 1600))
        assertEquals(-200.0 to 0.0, cameraShiftPx(MapInsetsPx(left = 400), 1080, 1600))
        assertEquals(0.0 to 0.0, cameraShiftPx(MapInsetsPx(bottom = 250), 1080, 300))
    }

    @Test
    fun visibleAreaShrinksWhenTheSheetRises() {
        val full = visibleAreaOf(35.87, 128.6, 1000, 1000, MapInsetsPx.Zero, 1.0)
        val half = visibleAreaOf(35.87, 128.6, 1000, 1000, MapInsetsPx(bottom = 500), 1.0)
        assertTrue(half.radiusM < full.radiusM)
        assertTrue("visible part is the upper half", half.lat > 35.87)
        assertEquals(35.87, full.lat, 1e-9)
    }

    @Test
    fun sceneInsetsWidenTheLeftByTheSidePanels() {
        assertEquals(MapInsetsPx(left = 400, top = 10, right = 0, bottom = 20), sceneInsets(MapInsetsPx(0, 10, 0, 20), 400))
        assertEquals(MapInsetsPx(left = 500, top = 0, right = 0, bottom = 0), sceneInsets(MapInsetsPx(left = 500), 400))
    }

    @Test
    fun fitCoversTheStopsAndOnlyTheActiveLine() {
        val layer = SceneLayer(
            routeStops = stops(2),
            lines = mapOf(
                "0" to listOf(listOf(LatLng(35.0, 128.0), LatLng(35.1, 128.1))),
                "1" to listOf(listOf(LatLng(36.0, 129.0))),
            ),
            activeDir = "0",
        )
        val pts = fitPointsOf(layer)
        assertEquals(4, pts.size)
        assertFalse(pts.any { it.lat == 36.0 })
        assertEquals(5, fitPointsOf(layer.copy(activeDir = null)).size)
    }

    @Test
    fun extraFitStepOnlyWhenTheRouteFillsLessThanHalf() {
        assertTrue(needsExtraFitStep(200.0, 300.0, 500.0, 700.0))
        assertFalse(needsExtraFitStep(300.0, 300.0, 500.0, 700.0))
        assertFalse(needsExtraFitStep(10.0, 10.0, 0.0, 0.0))
    }

    @Test
    fun followPanWaitsForTheIntervalAndForTheFinger() {
        assertTrue(followDue(1_700, 1_000, touching = false))
        assertFalse(followDue(1_699, 1_000, touching = false))
        assertFalse(followDue(5_000, 1_000, touching = true))
        assertEquals(MapDefaults.FOLLOW_MS, 700L)
        assertTrue(FOLLOW_PAN_MS < MapDefaults.FOLLOW_MS)
    }

    @Test
    fun geoBoxGrowsByTheFractionOfItsSpan() {
        val box = GeoBox.grown(35.0, 128.0, 36.0, 129.0, 0.25)
        assertTrue(box.contains(36.2, 128.5))
        assertFalse(box.contains(36.3, 128.5))
        assertTrue(box.contains(35.5, 127.8))
        assertFalse(box.contains(35.5, 127.7))
    }

    // --- plans ---

    @Test
    fun planRouteShellThinsStopsLikeTheWeb() {
        val layer = SceneLayer(routeStops = stops(10), activeDir = "0", routeNo = "401")
        val plan = planRouteStops(planRouteOf(layer), "0", 12.0, MapLayers(), null, null)
        assertEquals(listOf(0, 4, 8, 9), plan.filter { it.visible }.map { it.index })
        val selected = planRouteStops(planRouteOf(layer), "0", 12.0, MapLayers(), "bs5", "bs6")
        assertEquals(listOf(0, 4, 5, 6, 8, 9), selected.filter { it.visible }.map { it.index })
    }

    @Test
    fun expressRouteTurnsTheHighlightOn() {
        val layer = SceneLayer(routeStops = stops(4), routeNo = "급행1", express = true)
        val route = planRouteOf(layer)
        assertEquals("1", route.routeTCd)
        val plan = planRouteStops(route, "0", 14.0, MapLayers(), null, null)
        assertTrue(plan.all { it.express })
        val off = planRouteStops(route, "0", 14.0, MapLayers(expressHi = false), null, null)
        assertTrue(off.none { it.express })
    }

    @Test
    fun catalogSkipsRouteStopsAndThePickedOne() {
        val layer = SceneLayer(routeStops = stops(3), selectedBsId = "pick", rideTargetBsId = "ride")
        assertEquals(setOf("bs0", "bs1", "bs2", "pick", "ride"), catalogExclusions(layer))
        assertTrue(catalogExclusions(SceneLayer()).isEmpty())
    }

    @Test
    fun routeCoordinatesWinOverTheCatalogForTheSameStop() {
        val catalog = listOf(CatalogStopUi("bs1", "카탈로그", 1.0, 1.0), CatalogStopUi("x", "다른", 2.0, 2.0))
        val merged = stoppedCandidates(catalog, listOf(RouteStopUi("bs1", "노선", 1, 35.0, 128.0)))
        assertEquals(2, merged.size)
        assertEquals("노선", merged.first { it.bsId == "bs1" }.name)
        assertTrue(stoppedCandidates(catalog, emptyList()) === catalog)
    }

    // --- clusters ---

    @Test
    fun closePillsFoldIntoTheNearestLeader() {
        val pts = listOf(
            PillPoint("a", 100.0, 100.0, 50.0, pinned = false),
            PillPoint("b", 120.0, 110.0, 80.0, pinned = false),
            PillPoint("c", 300.0, 300.0, 90.0, pinned = false),
        )
        val groups = clusterPlan(pts, enabled = true)
        assertEquals(2, groups.size)
        val g = groups.first { it.leader.id == "a" }
        assertEquals(listOf("b"), g.members.map { it.id })
        assertTrue(groups.first { it.leader.id == "c" }.members.isEmpty())
    }

    @Test
    fun pinnedPillsAreNeverAbsorbedAndDisabledClustersFoldNothing() {
        val pinned = listOf(
            PillPoint("f", 100.0, 100.0, 500.0, pinned = true),
            PillPoint("g", 110.0, 105.0, 900.0, pinned = true),
        )
        val groups = clusterPlan(pinned, enabled = true)
        assertEquals(2, groups.size)
        assertTrue(groups.all { it.members.isEmpty() })
        // A pinned pill leads even when it is farther than the others, and absorbs the close ones.
        val mixed = clusterPlan(listOf(pinned[0], PillPoint("a", 110.0, 105.0, 50.0, pinned = false)), enabled = true)
        assertEquals(1, mixed.size)
        assertEquals("f", mixed[0].leader.id)
        val off = clusterPlan(listOf(PillPoint("a", 1.0, 1.0, 1.0, false), PillPoint("b", 2.0, 2.0, 2.0, false)), enabled = false)
        assertEquals(2, off.size)
        assertTrue(off.all { it.members.isEmpty() })
    }

    @Test
    fun badgeFlipsLeftNearTheScreenEdge() {
        assertFalse(badgeOnLeft(300f, 40f, 100f, 12f, 1080))
        assertTrue(badgeOnLeft(1000f, 40f, 100f, 12f, 1080))
    }

    @Test
    fun popoverListsNearestFirstAndUnknownDistanceLast() {
        val list = popoverOrder(listOf(vehicle("a", distM = null), vehicle("b", distM = 300), vehicle("c", distM = 40)))
        assertEquals(listOf("c", "b", "a"), list.map { it.id })
    }

    @Test
    fun popoverStaysInsideTheWindow() {
        val above = popoverOffset(0, 0, 500f, 800f, 300, 200, 1080, 1920, gapPx = 24, edgePx = 16)
        assertEquals(350, above.x)
        assertEquals(576, above.y)
        val edge = popoverOffset(0, 0, 20f, 60f, 300, 200, 1080, 1920, gapPx = 24, edgePx = 16)
        assertEquals(16, edge.x)
        assertEquals(84, edge.y)
        val right = popoverOffset(0, 0, 1070f, 800f, 300, 200, 1080, 1920, gapPx = 24, edgePx = 16)
        assertEquals(764, right.x)
    }

    // --- bitmap cache ---

    @Test
    fun lruDropsTheLeastRecentlyUsedEntry() {
        val lru = LruMap<String, Int>(2)
        lru["a"] = 1
        lru["b"] = 2
        assertNotNull(lru["a"])
        lru["c"] = 3
        assertEquals(setOf("a", "c"), lru.keys)
    }

    // --- route refit on viewport change (web `S.refit`) ---

    private val portrait = ViewportKey(1080, 2200, 0, 0, 0, 900)

    @Test
    fun viewportChangeIgnoresTheFirstMeasurementAndEqualKeys() {
        assertFalse(viewportChanged(null, portrait))
        assertFalse(viewportChanged(ViewportKey(0, 0, 0, 0, 0, 0), portrait))
        assertFalse(viewportChanged(portrait, portrait.copy()))
    }

    @Test
    fun viewportChangeSeesRotationAndSheetHeight() {
        assertTrue(viewportChanged(portrait, ViewportKey(2200, 1080, 0, 0, 0, 400)))
        assertTrue(viewportChanged(portrait, portrait.copy(bottom = 1200)))
        assertTrue(viewportChanged(portrait, portrait.copy(viewH = 1500)))
    }

    @Test
    fun refitOnlyInsideTheWindowOfAnOpenUnfollowedRoute() {
        val until = refitUntil(10_000L)
        assertEquals(10_000L + REFIT_WINDOW_MS, until)
        assertTrue(refitWanted(until, 10_000L + REFIT_WINDOW_MS, routeOpen = true, followedId = null))
        assertFalse(refitWanted(until, 10_000L + REFIT_WINDOW_MS + 1, routeOpen = true, followedId = null))
        assertFalse(refitWanted(until, 10_500L, routeOpen = false, followedId = null))
        assertFalse(refitWanted(until, 10_500L, routeOpen = true, followedId = "v1"))
    }

    @Test
    fun theRefitWindowIsOneFixedSpanFromTheRouteFit() {
        // The window is armed once by the route fit; viewport refits inside it re-use the same deadline (no re-arm).
        val until = refitUntil(10_000L)
        assertTrue(refitWanted(until, 10_000L + 150L, routeOpen = true, followedId = null))
        assertTrue(refitWanted(until, 10_000L + 1_000L, routeOpen = true, followedId = null))
        assertFalse(refitWanted(until, 10_000L + REFIT_WINDOW_MS + 1, routeOpen = true, followedId = null))
    }

    @Test
    fun aDragClearsTheRefitWindow() {
        assertFalse(refitWanted(0L, 0L, routeOpen = true, followedId = null))
        assertFalse(refitWanted(0L, 10_500L, routeOpen = true, followedId = null))
    }
}
