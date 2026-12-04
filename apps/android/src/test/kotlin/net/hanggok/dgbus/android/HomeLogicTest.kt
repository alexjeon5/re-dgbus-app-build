package net.hanggok.dgbus.android

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {

    @Test
    fun settleSheetSnapsToNearestAnchorWhenSlow() {
        assertEquals(SheetState.Collapsed, settleSheet(0.0f, 0f, SheetState.Peek))
        assertEquals(SheetState.Collapsed, settleSheet(0.24f, 100f, SheetState.Peek))
        assertEquals(SheetState.Peek, settleSheet(0.25f, 0f, SheetState.Collapsed))
        assertEquals(SheetState.Peek, settleSheet(0.50f, -150f, SheetState.Peek))
        assertEquals(SheetState.Peek, settleSheet(0.74f, -350f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(0.75f, 0f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(1.0f, 200f, SheetState.Expanded))
    }

    @Test
    fun settleSheetClampsOutOfRangeFraction() {
        assertEquals(SheetState.Collapsed, settleSheet(-0.4f, 0f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(1.6f, 0f, SheetState.Peek))
    }

    @Test
    fun settleSheetFlingsUpOnNegativeVelocity() {
        assertEquals(SheetState.Peek, settleSheet(0.10f, -600f, SheetState.Collapsed))
        assertEquals(SheetState.Expanded, settleSheet(0.55f, -600f, SheetState.Collapsed))
        assertEquals(SheetState.Expanded, settleSheet(0.45f, -500f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(0.80f, -500f, SheetState.Expanded))
        assertEquals(SheetState.Peek, settleSheet(0.15f, -500f, SheetState.Expanded))
    }

    @Test
    fun settleSheetFlingsDownOnPositiveVelocity() {
        assertEquals(SheetState.Peek, settleSheet(0.90f, 600f, SheetState.Expanded))
        assertEquals(SheetState.Collapsed, settleSheet(0.45f, 600f, SheetState.Expanded))
        assertEquals(SheetState.Collapsed, settleSheet(0.55f, 500f, SheetState.Peek))
        assertEquals(SheetState.Collapsed, settleSheet(0.20f, 500f, SheetState.Collapsed))
        assertEquals(SheetState.Peek, settleSheet(0.85f, 500f, SheetState.Collapsed))
    }

    @Test
    fun sheetHeightToFractionMapsAnchorsPiecewiseLinearly() {
        val collapsed = 160f
        val peek = 320f
        val expanded = 600f

        assertEquals(0.0f, sheetHeightToFraction(collapsed, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.25f, sheetHeightToFraction(240f, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.5f, sheetHeightToFraction(peek, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.75f, sheetHeightToFraction(460f, collapsed, peek, expanded), 1e-4f)
        assertEquals(1.0f, sheetHeightToFraction(expanded, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.0f, sheetHeightToFraction(50f, collapsed, peek, expanded), 1e-4f)
        assertEquals(1.0f, sheetHeightToFraction(900f, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.0f, sheetHeightToFraction(200f, 200f, 200f, 200f), 1e-4f)
    }

    @Test
    fun shouldForwardCameraIdleIgnoresInitialAndProgrammaticCallbacks() {
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = false, programmatic = false))
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = false, programmatic = true))
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = true, programmatic = true))
        assertTrue(shouldForwardCameraIdle(firstIdleConsumed = true, programmatic = false))
    }

    @Test
    fun isLocationPermissionGrantedAcceptsFineOrCoarse() {
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to true,
                    Manifest.permission.ACCESS_COARSE_LOCATION to false,
                ),
            ),
        )
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                ),
            ),
        )
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to true,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                ),
            ),
        )
        assertFalse(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to false,
                ),
            ),
        )
        assertFalse(isLocationPermissionGranted(emptyMap()))
    }
}
