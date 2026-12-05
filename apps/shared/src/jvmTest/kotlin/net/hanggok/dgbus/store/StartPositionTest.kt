package net.hanggok.dgbus.store

import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.model.GeoIpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StartPositionTest {
    private suspend fun ip(lat: Double?, lng: Double?, source: String) =
        resolveStartPosition(null, null) { GeoIpResponse(lat, lng, source) }

    @Test
    fun gpsWinsAndSkipsTheLookup() = runTest {
        var called = false
        val p = resolveStartPosition(35.8, 128.5) { called = true; null }
        assertEquals(StartPosition(35.8, 128.5, "gps"), p)
        assertEquals(false, called)
    }

    @Test
    fun ipNearTheCentreIsAccepted() = runTest {
        assertEquals(StartPosition(35.88, 128.62, "ip"), ip(35.88, 128.62, "cf"))
        assertEquals(StartPosition(35.88, 128.62, "ip"), ip(35.88, 128.62, "ipwho"))
    }

    @Test
    fun ipOutside60kmIsRejected() = runTest {
        assertNull(ip(37.5665, 126.9780, "cf"))
        assertNull(ip(35.8714, 129.4, "cf"))
    }

    @Test
    fun badSourceOrCoordinatesAreRejected() = runTest {
        assertNull(ip(35.88, 128.62, "none"))
        assertNull(ip(35.88, 128.62, "other"))
        assertNull(ip(null, 128.62, "cf"))
        assertNull(ip(95.0, 128.62, "cf"))
        assertNull(ip(Double.NaN, 128.62, "cf"))
    }

    @Test
    fun invalidGpsFallsBackAndFailureGivesNull() = runTest {
        assertEquals("ip", resolveStartPosition(Double.NaN, 128.0) { GeoIpResponse(35.87, 128.6, "cf") }?.source)
        assertNull(resolveStartPosition(null, 128.0) { throw RuntimeException("down") })
    }
}
