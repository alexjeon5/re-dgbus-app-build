package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.TWO_PANE_MIN_WIDTH_DP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {
    @Test
    fun twoPaneThresholdAt1000dp() {
        assertEquals(1000f, TWO_PANE_MIN_WIDTH_DP, 0f)
        assertFalse(isTwoPane(0f))
        assertFalse(isTwoPane(600f))
        assertFalse(isTwoPane(999.9f))
        assertTrue(isTwoPane(1000f))
        assertTrue(isTwoPane(1000.1f))
        assertTrue(isTwoPane(1280f))
    }
}
