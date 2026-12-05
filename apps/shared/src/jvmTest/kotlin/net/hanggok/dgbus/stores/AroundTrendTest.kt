package net.hanggok.dgbus.stores

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.AroundTrendEngine
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.Trend
import net.hanggok.dgbus.store.TrendSample
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.aroundCardDir
import net.hanggok.dgbus.store.aroundCardSub
import net.hanggok.dgbus.store.classifyTrend
import net.hanggok.dgbus.store.orderByTrend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull

/** Port of tests/js/around-trend-regression.mjs (pure parts) and around-card-parity.mjs (card texts). */
class AroundTrendTest {
    private fun position(metres: Double) = LatLng(metres / 6371000 * 180 / Math.PI, 0.0)
    private fun position(metres: Int) = position(metres.toDouble())

    @Test
    fun pureClassificationAgeDirectionThresholdsAndHold() {
        val samples = listOf(TrendSample(0, position(8)))
        val ref = position(0)
        fun now(t: Long, d: Double) = TrendSample(t, position(d))
        assertNull(classifyTrend(samples, now(4999, 0.0), ref))
        assertEquals(Trend.Toward, classifyTrend(samples, now(5000, 0.0), ref))
        assertEquals(Trend.Away, classifyTrend(listOf(TrendSample(0, position(0))), now(5000, 8.0), ref))
        assertNull(classifyTrend(samples, now(5000, .01), ref))
        assertNull(classifyTrend(listOf(TrendSample(0, position(0))), now(5000, 7.99), ref))
        assertNull(classifyTrend(emptyList(), now(5000, 0.0), ref))
        val recent = listOf(TrendSample(20000, position(10)))
        assertEquals(Trend.Away, classifyTrend(recent, now(25000, 10.0), ref, Trend.Away, 5000))
        assertNull(classifyTrend(recent, now(25001, 10.0), ref, Trend.Away, 5000))
        assertNull(classifyTrend(samples, now(12001, 0.0), ref, Trend.Away, 5000), "samples beyond 12 seconds expire")
    }

    @Test
    fun orderGroupsAreStableAndInputIsKept() {
        val ids = listOf("away1", "null1", "toward1", "away2", "toward2", "null2")
        val order = orderByTrend(ids) { if (it.startsWith("toward")) Trend.Toward else if (it.startsWith("away")) Trend.Away else null }
        assertEquals(listOf("toward1", "toward2", "null1", "null2", "away1", "away2"), order)
        assertEquals("away1", ids[0])
        val unchanged = orderByTrend(ids) { null }
        assertEquals(ids, unchanged)
        assertNotSame(ids, unchanged)
        assertEquals(emptyList(), orderByTrend(emptyList<String>()) { error("empty") })
    }

    @Test
    fun samplingThrottleEightSecondGroupHysteresisAndReset() {
        val e = AroundTrendEngine()
        val ref = position(0)
        fun at(t: Long, d: Int) = e.trendFor("v", position(d), ref, true, 30.0, t)
        assertNull(at(0, 100))
        assertNull(at(999, 90))
        assertEquals(Trend.Toward, at(5000, 90))
        assertEquals(Trend.Toward, at(6000, 120))
        assertEquals(Trend.Toward, at(12999, 150))
        assertEquals(Trend.Away, at(14000, 160))
        e.reset()
        assertNull(at(15000, 170))
        e.reset()
        assertNull(at(0, 100))
        assertNull(at(999, 90))
        assertNull(at(5000, 100))
        assertNull(at(12001, 100), "the skipped sub-second position never enters the window")
    }

    @Test
    fun currentReferenceHandlesJitterAndReferenceJumps() {
        val e = AroundTrendEngine()
        assertNull(e.trendFor("v", position(100), position(0), true, 30.0, 0))
        // the reference moved 10 m toward the bus and the bus 20 m: closer than before
        assertEquals(Trend.Toward, e.trendFor("v", position(80), position(10), true, 30.0, 5000))
        e.reset()
        e.trendFor("v", position(100), position(0), true, 30.0, 0)
        // a query move past the bus means this movement is away from the new reference
        assertEquals(Trend.Away, e.trendFor("v", position(80), position(200), true, 30.0, 5000))
        e.reset()
        e.trendFor("v", position(100), position(0), true, 30.0, 0)
        assertNull(e.trendFor("v", position(100), position(40), true, 30.0, 5000), "reference movement alone is never vehicle movement")
    }

    @Test
    fun stoppedKeepsTheTrendAndInvalidVehiclesWarmUpAgain() {
        val e = AroundTrendEngine()
        val ref = position(0)
        e.trendFor("v", position(100), ref, true, 30.0, 0)
        assertEquals(Trend.Away, e.trendFor("v", position(120), ref, true, 30.0, 5000))
        assertEquals(Trend.Away, e.trendFor("v", position(120), ref, true, 0.0, 6000))
        assertEquals(Trend.Away, e.trendFor("v", position(120), ref, true, 0.0, 30000))
        for (bad in listOf("lost/stop-level", "no position", "no reference")) {
            e.reset()
            e.trendFor("v", position(100), ref, true, 30.0, 0)
            assertEquals(Trend.Away, e.trendFor("v", position(120), ref, true, 30.0, 5000))
            val r = when (bad) {
                "lost/stop-level" -> e.trendFor("v", position(120), ref, false, 30.0, 5001)
                "no position" -> e.trendFor("v", null, ref, true, 30.0, 5001)
                else -> e.trendFor("v", position(120), null, true, 30.0, 5001)
            }
            assertNull(r, bad)
            // the record was dropped: the next fix starts a new warm-up
            assertNull(e.trendFor("v", position(120), ref, true, 30.0, 5002), bad)
        }
    }

    private fun bus(plate: String, dir: String?, next: String?) = VehicleUi(
        id = plate, plate = plate, routeId = null, routeNo = "937", routeTCd = null, dirLabel = dir, region = Region.Daegu,
        express = false, lowFloor = null, model = null, modelYear = null, lat = null, lng = null, heading = null,
        basis = PositionBasis.Precise, speedKmh = null, distM = null, approaching = null, inRadius = null, dstBsNm = next,
    )

    @Test
    fun cardTextsMatchTheWeb() {
        assertEquals("다음 복현오거리 · ", aroundCardSub(bus("3953", null, "복현오거리")))
        assertEquals("3953 · ", aroundCardSub(bus("3953", null, null)))
        assertEquals(" · ", aroundCardSub(bus("", null, null)))
        assertEquals("복현오거리 방향", aroundCardDir(bus("1", null, "복현오거리")))
        assertEquals("하행", aroundCardDir(bus("1", "하행", "복현오거리")))
        assertEquals("", aroundCardDir(bus("1", null, null)))
    }
}
