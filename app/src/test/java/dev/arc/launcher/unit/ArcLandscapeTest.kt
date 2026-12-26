package dev.arc.launcher.unit

import dev.arc.launcher.ui.home.ArcGeometry
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arc must stay clear of the radial dial so neither swallows the other's taps. */
class ArcLandscapeTest {

    /** Usable arc: at least 5 resting slots, and the guide track (drawn inside the icons) clears the dial. */
    private fun clearsDial(wDp: Float, hDp: Float, d: Float): Boolean {
        val g = ArcGeometry(wDp * d, hDp * d, d, 24 * d, 48 * d)
        val trackRadius = g.trackRadius
        val trackInnerX = g.cx + trackRadius * kotlin.math.cos(g.thetaMax)
        val trackClearsDial = minOf(g.cx + trackRadius, trackInnerX) > g.dialCenter.x + g.dialOuter ||
            (g.dialCenter - androidx.compose.ui.geometry.Offset(g.cx, g.cy)).getDistance() + g.dialOuter < trackRadius
        return g.slots >= 5 && trackClearsDial
    }

    @Test
    fun portraitPhonesAndTabletsClearTheDial() {
        assertTrue("small phone", clearsDial(360f, 640f, 2f))
        assertTrue("TECNO KM9", clearsDial(411f, 914f, 2.625f))
        assertTrue("tablet portrait", clearsDial(800f, 1280f, 2f))
    }

    @Test
    fun landscapeTabletClearsTheDial() {
        // Phones (smallest width < 600dp) keep the portrait lock even on Android 16, so only
        // large screens reach landscape; split-screen windows are covered by the geometry tests.
        assertTrue("landscape tablet", clearsDial(1280f, 800f, 2f))
        assertTrue("landscape small tablet", clearsDial(1024f, 600f, 2f))
        assertTrue("unfolded foldable landscape", clearsDial(841f, 701f, 2.625f))
    }
}
