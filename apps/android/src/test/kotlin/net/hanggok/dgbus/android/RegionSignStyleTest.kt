package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.SIGN_LIGHT_TEXT_ARGB
import net.hanggok.dgbus.android.ui.SIGN_ON_BRIGHT_TEXT_ARGB
import net.hanggok.dgbus.android.ui.SignFillToken
import net.hanggok.dgbus.android.ui.regionSignStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionSignStyleTest {
    @Test
    fun daeguUsesDarkSignFillAndWhiteText() {
        val style = regionSignStyle(region = Region.Daegu, express = false)
        assertEquals(SignFillToken.Sign, style.fill)
        assertEquals(SIGN_LIGHT_TEXT_ARGB, style.textArgb)
        assertFalse(style.expressBar)
        assertFalse(style.hairlineBorder)
    }

    @Test
    fun gyeongsanUsesGreenFillAndDarkTextMatchingWeb() {
        val style = regionSignStyle(region = Region.Gyeongsan, express = false)
        assertEquals(SignFillToken.Gyeongsan, style.fill)
        assertEquals(0xFF1D1E20L, style.textArgb)
        assertEquals(SIGN_ON_BRIGHT_TEXT_ARGB, style.textArgb)
        assertFalse(style.expressBar)
        assertFalse(style.hairlineBorder)
    }

    @Test
    fun yeongcheonUsesAmberFillAndDarkText() {
        val style = regionSignStyle(region = Region.Yeongcheon, express = false)
        assertEquals(SignFillToken.Yeongcheon, style.fill)
        assertEquals(0xFF1D1E20L, style.textArgb)
        assertEquals(SIGN_ON_BRIGHT_TEXT_ARGB, style.textArgb)
        assertFalse(style.expressBar)
        assertFalse(style.hairlineBorder)
    }

    @Test
    fun expressFlagEnablesLeftBarWithoutChangingRegionFill() {
        val daeguExp = regionSignStyle(region = Region.Daegu, express = true)
        assertEquals(SignFillToken.Sign, daeguExp.fill)
        assertEquals(SIGN_LIGHT_TEXT_ARGB, daeguExp.textArgb)
        assertTrue(daeguExp.expressBar)

        val gsExp = regionSignStyle(region = Region.Gyeongsan, express = true)
        assertEquals(SignFillToken.Gyeongsan, gsExp.fill)
        assertEquals(SIGN_ON_BRIGHT_TEXT_ARGB, gsExp.textArgb)
        assertTrue(gsExp.expressBar)

        val ycExp = regionSignStyle(region = Region.Yeongcheon, express = true)
        assertEquals(SignFillToken.Yeongcheon, ycExp.fill)
        assertEquals(SIGN_ON_BRIGHT_TEXT_ARGB, ycExp.textArgb)
        assertTrue(ycExp.expressBar)
    }

    @Test
    fun nullRegionRendersNeutralSignInsteadOfDefaultingToDaegu() {
        val neutral = regionSignStyle(region = null, express = false)
        assertEquals(SignFillToken.Neutral, neutral.fill)
        assertNotEquals(SignFillToken.Sign, neutral.fill)
        assertNull(neutral.textArgb)
        assertFalse(neutral.expressBar)
        assertTrue(neutral.hairlineBorder)

        val neutralExpress = regionSignStyle(region = null, express = true)
        assertEquals(SignFillToken.Neutral, neutralExpress.fill)
        assertNull(neutralExpress.textArgb)
        assertTrue(neutralExpress.expressBar)
        assertTrue(neutralExpress.hairlineBorder)
    }

    @Test
    fun unknownRegionIsNeutralLikeNull() {
        assertEquals(regionSignStyle(null, false), regionSignStyle(Region.Unknown, false))
        assertEquals(regionSignStyle(null, true), regionSignStyle(Region.Unknown, true))
    }
}
