package net.hanggok.dgbus.android

import androidx.compose.ui.graphics.Color
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.regionColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DesignTokensTest {
    @Test
    fun lightTokenHexMatchesTokensJson() {
        val c = DgTokens.light
        assertEquals(Color(0xFFFFFFFF), c.bg)
        assertEquals(Color(0xFFF3F3F1), c.bg2)
        assertEquals(Color(0xFF1D1E20), c.fg)
        assertEquals(Color(0xFF6B6E73), c.muted)
        assertEquals(Color(0xFFE6E6E3), c.line)
        assertEquals(Color(0xFF34373C), c.sign)
        assertEquals(Color(0xFFFFFFFF), c.signFg)
        assertEquals(Color(0xFF7DBC2F), c.gs)
        assertEquals(Color(0xFFE9A23B), c.yc)
        assertEquals(Color(0xFFC8323A), c.exp)
        assertEquals(Color(0xFF2D64C8), c.accent)
        assertEquals(0.11f, c.accentSoft.alpha, 0.001f)
        assertEquals(Color(0xFFFFFFFF), c.onAccent)
        assertEquals(Color(0xFF9A6700), c.warn)
        assertEquals(Color(0xFFC8323A), c.err)
        assertEquals(Color(0xFFC3C5C9), c.passed)
    }

    @Test
    fun darkTokenHexMatchesTokensJson() {
        val c = DgTokens.dark
        assertEquals(Color(0xFF1C1D20), c.bg)
        assertEquals(Color(0xFF26272B), c.bg2)
        assertEquals(Color(0xFFECECEC), c.fg)
        assertEquals(Color(0xFF9A9CA1), c.muted)
        assertEquals(Color(0xFF2E2F34), c.line)
        assertEquals(Color(0xFF4A4E55), c.sign)
        assertEquals(Color(0xFFFFFFFF), c.signFg)
        assertEquals(Color(0xFF7DBC2F), c.gs)
        assertEquals(Color(0xFFE9A23B), c.yc)
        assertEquals(Color(0xFFE2575C), c.exp)
        assertEquals(Color(0xFF7AA7F0), c.accent)
        assertEquals(0.16f, c.accentSoft.alpha, 0.001f)
        assertEquals(Color(0xFF0D1626), c.onAccent)
        assertEquals(Color(0xFFD4A72C), c.warn)
        assertEquals(Color(0xFFE2575C), c.err)
        assertEquals(Color(0xFF4A4C52), c.passed)
    }

    @Test
    fun regionColorUsesExplicitRegionAndExpressFlagOnly() {
        for (palette in listOf(DgTokens.light, DgTokens.dark)) {
            assertEquals(palette.sign, regionColor(Region.Daegu, express = false, colors = palette))
            assertEquals(palette.gs, regionColor(Region.Gyeongsan, express = false, colors = palette))
            assertEquals(palette.yc, regionColor(Region.Yeongcheon, express = false, colors = palette))

            assertNotEquals(
                regionColor(Region.Daegu, express = false, colors = palette),
                regionColor(Region.Gyeongsan, express = false, colors = palette),
            )
            assertNotEquals(
                regionColor(Region.Gyeongsan, express = false, colors = palette),
                regionColor(Region.Yeongcheon, express = false, colors = palette),
            )

            for (region in Region.entries) {
                assertEquals(palette.exp, regionColor(region, express = true, colors = palette))
            }
        }
    }
}
