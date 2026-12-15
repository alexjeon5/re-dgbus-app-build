package net.hanggok.dgbus.android

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutTierTest {
    @Test
    fun boundaries() {
        assertEquals(LayoutTier.Phone, layoutTier(360f))
        assertEquals(LayoutTier.Phone, layoutTier(599.9f))
        assertEquals(LayoutTier.TabletPanel, layoutTier(600f))
        assertEquals(LayoutTier.TabletPanel, layoutTier(800f))
        assertEquals(LayoutTier.TabletPanel, layoutTier(999.9f))
        assertEquals(LayoutTier.TwoPane, layoutTier(1000f))
        assertEquals(LayoutTier.TwoPane, layoutTier(1280f))
    }

    @Test
    fun panelCoversPanelPlusMargins() {
        assertEquals(404.dp, tabletPanelCoveredDp())
    }
}
