package dev.arc.launcher.unit

import androidx.compose.ui.geometry.Offset
import dev.arc.launcher.data.ArcStyleIds
import dev.arc.launcher.ui.home.ArcGeometry
import dev.arc.launcher.ui.home.ArcStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ARC STYLE options: defaults keep today's geometry, left hand is an exact mirror, sweep/density/dial move things the right way. */
class ArcStyleGeometryTest {
    private val d = 2.625f
    private fun g(style: ArcStyle = ArcStyle(), compact: Boolean = false, labels: Boolean = true, wDp: Float = 411f, hDp: Float = 914f) =
        ArcGeometry(wDp * d, hDp * d, d, 24 * d, 48 * d, compact, labels, style = style)

    @Test
    fun defaultStyleIsTodaysGeometry() {
        val old = ArcGeometry(411 * d, 914 * d, d, 24 * d, 48 * d)
        val now = g()
        listOf(
            old.cx to now.cx, old.radius to now.radius, old.step to now.step, old.iconSize to now.iconSize,
            old.xEnd to now.xEnd, old.dialCenter.x to now.dialCenter.x, old.dialOuter to now.dialOuter, old.railLeft to now.railLeft,
        ).forEach { (a, b) -> assertEquals(a, b, 0f) }
        assertFalse(now.mirrored)
        assertEquals(123f, now.mx(123f), 0f)
    }

    @Test
    fun leftHandMirrorsRailArcAndDial() {
        for ((w, h) in listOf(411f to 914f, 360f to 640f, 915f to 412f, 800f to 1280f)) {
            val r = g(wDp = w, hDp = h)
            val l = g(ArcStyle(leftHanded = true), wDp = w, hDp = h)
            val tag = "${w}x$h"
            // Right hand: rail right of the arc's centre; left hand: rail left of it.
            assertTrue("$tag right: rail x > arc centre x", r.mx(r.railLeft) > r.mx(r.cx))
            assertTrue("$tag left: rail x < arc centre x", l.mx(l.railRight) < l.mx(l.cx))
            assertTrue("$tag left: dial right of rail", l.mx(l.dialCenter.x) > l.mx(l.railLeft))
            // Every on-screen point is the right-handed one reflected about the vertical centre line.
            for (theta in listOf(-0.5f, 0f, 0.3f)) {
                val pr = r.screenPointAt(theta)
                val pl = l.screenPointAt(theta)
                assertEquals("$tag theta=$theta x", r.width - pr.x, pl.x, 0.01f)
                assertEquals("$tag theta=$theta y", pr.y, pl.y, 0.01f)
            }
        }
    }

    @Test
    fun leftHandHitTestsMirror() {
        val r = g()
        val l = g(ArcStyle(leftHanded = true))
        val dialOnScreen = l.screen(l.dialCenter)
        assertTrue("dial hit at its mirrored spot", l.inDial(dialOnScreen))
        assertFalse("nothing at the right-handed dial spot", l.inDial(r.dialCenter))
        assertFalse("mirrored dial is not rail", l.inRail(dialOnScreen))
        val y = (l.railTop + l.railBottom) / 2f
        assertTrue("rail hit near the left edge", l.inRail(Offset(l.width - (l.railLeft + 4f), y)))
        assertFalse("right edge is no longer rail", l.inRail(Offset(r.railLeft + 4f, y)))
        // Arc band: a point on the arc tests the same in both hands once mirrored.
        val onArc = r.pointAt(0.2f)
        assertTrue(r.inArcBand(onArc))
        assertTrue(l.inArcBand(Offset(l.width - onArc.x, onArc.y)))
    }

    @Test
    fun sweepChangesCurvature() {
        val tight = g(ArcStyle(sweep = ArcStyleIds.SWEEP_TIGHT))
        val classic = g()
        val wide = g(ArcStyle(sweep = ArcStyleIds.SWEEP_WIDE))
        assertTrue("tight curves harder", tight.radius < classic.radius)
        assertTrue("wide is gentler", wide.radius > classic.radius)
        listOf(tight, wide).forEach { assertTrue(it.slots >= 1 && it.thetaSafe > 0f) }
    }

    @Test
    fun densityScalesIconsAndSlots() {
        val comfy = g(ArcStyle(density = ArcStyleIds.DENSITY_COMFORTABLE))
        val classic = g()
        val compact = g(ArcStyle(density = ArcStyleIds.DENSITY_COMPACT))
        assertTrue(comfy.iconSize > classic.iconSize && classic.iconSize > compact.iconSize)
        assertTrue("compact fits more", compact.slots > classic.slots)
        assertTrue("comfortable fits fewer", comfy.slots < classic.slots)
        // The shared compact switch means compact whatever the stored density.
        assertEquals(compact.iconSize, g(ArcStyle(density = ArcStyleIds.DENSITY_COMFORTABLE), compact = true).iconSize, 0f)
    }

    @Test
    fun compactDialPullsTheArcIn() {
        val normal = g()
        val small = g(ArcStyle(dialCompact = true))
        assertTrue(small.dialOuter < normal.dialOuter)
        assertTrue("arc's widest point moves toward the dial", small.cx + small.radius < normal.cx + normal.radius)
        val p = small.dialCenter + Offset(small.dialOuter + small.dp(12f), 0f)
        assertFalse("outside the smaller dial", small.inDial(p))
    }
}
