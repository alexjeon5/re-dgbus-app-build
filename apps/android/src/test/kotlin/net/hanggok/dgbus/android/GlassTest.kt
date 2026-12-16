package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.glassAlpha
import net.hanggok.dgbus.android.ui.glassEdge
import net.hanggok.dgbus.android.ui.glassTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTest {
    private val testedSdks = listOf(26, 28, 30, 31, 34, 36)

    @Test
    fun alphaStaysInsideTheTranslucentToOpaqueRange() {
        for (sdk in testedSdks) {
            for (dark in listOf(false, true)) {
                for (strong in listOf(false, true)) {
                    val alpha = glassAlpha(dark = dark, strong = strong, sdkInt = sdk)
                    assertTrue("alpha $alpha for dark=$dark strong=$strong sdk=$sdk", alpha in 0.7f..1.0f)
                }
            }
        }
    }

    @Test
    fun strongSurfaceIsAtLeastAsOpaqueAsNormal() {
        for (sdk in testedSdks) {
            for (dark in listOf(false, true)) {
                val normal = glassAlpha(dark = dark, strong = false, sdkInt = sdk)
                val strong = glassAlpha(dark = dark, strong = true, sdkInt = sdk)
                assertTrue(
                    "Expected strong ($strong) >= normal ($normal) for dark=$dark sdk=$sdk",
                    strong >= normal,
                )
            }
        }
    }

    @Test
    fun alphasMatchTokensMaterialGlass() {
        for (sdk in testedSdks) {
            assertEquals(0.72f, glassAlpha(dark = false, strong = false, sdkInt = sdk), 0.005f)
            assertEquals(0.84f, glassAlpha(dark = true, strong = false, sdkInt = sdk), 0.005f)
            assertEquals(0.96f, glassAlpha(dark = false, strong = true, sdkInt = sdk), 0.0001f)
            assertEquals(0.95f, glassAlpha(dark = true, strong = true, sdkInt = sdk), 0.0001f)
        }
    }

    @Test
    fun tintAndEdgeComeFromTheTokens() {
        assertEquals(androidx.compose.ui.graphics.Color(0xB8FFFFFF), glassTint(dark = false))
        assertEquals(androidx.compose.ui.graphics.Color(0xD61C1D21), glassTint(dark = true))
        assertEquals(androidx.compose.ui.graphics.Color(0xB3FFFFFF), glassEdge(dark = false))
        assertEquals(androidx.compose.ui.graphics.Color(0x1FFFFFFF), glassEdge(dark = true))
    }
}
