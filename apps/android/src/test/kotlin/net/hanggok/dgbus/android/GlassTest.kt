package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.glassAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTest {
    private val testedSdks = listOf(26, 28, 30, 31, 34, 36)

    @Test
    fun alphaIsNearOpaqueAcrossAllSdksAndThemes() {
        for (sdk in testedSdks) {
            for (dark in listOf(false, true)) {
                for (strong in listOf(false, true)) {
                    val alpha = glassAlpha(dark = dark, strong = strong, sdkInt = sdk)
                    assertTrue(
                        "Expected alpha >= 0.90 for dark=$dark strong=$strong sdk=$sdk, got $alpha",
                        alpha >= 0.90f,
                    )
                    assertTrue(
                        "Expected alpha <= 1.00 for dark=$dark strong=$strong sdk=$sdk, got $alpha",
                        alpha <= 1.0f,
                    )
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
    fun lightAndDarkAlphasMatchExpectedValues() {
        for (sdk in testedSdks) {
            assertEquals(0.92f, glassAlpha(dark = false, strong = false, sdkInt = sdk), 0.0001f)
            assertEquals(0.96f, glassAlpha(dark = false, strong = true, sdkInt = sdk), 0.0001f)
            assertEquals(0.90f, glassAlpha(dark = true, strong = false, sdkInt = sdk), 0.0001f)
            assertEquals(0.95f, glassAlpha(dark = true, strong = true, sdkInt = sdk), 0.0001f)
        }
    }
}
