package dev.arc.launcher.unit

import dev.arc.launcher.ui.home.ArcGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Pure-JVM checks of the arc layout maths across screen sizes and density variants. */
class ArcGeometryTest {

    private data class Screen(val name: String, val wDp: Float, val hDp: Float, val density: Float)

    private val screens = listOf(
        Screen("tiny split-screen", 320f, 300f, 2f),
        Screen("small phone", 360f, 640f, 2f),
        Screen("TECNO KM9", 411f, 914f, 2.625f),
        Screen("tall phone", 412f, 915f, 3.5f),
        Screen("tablet", 800f, 1280f, 2f),
        Screen("landscape phone", 915f, 412f, 2.625f),
        Screen("huge", 2000f, 3000f, 4f),
    )

    private fun geos() = screens.flatMap { s ->
        listOf(true to true, true to false, false to true, false to false).map { (compact, labels) ->
            "${s.name} compact=$compact labels=$labels" to ArcGeometry(
                s.wDp * s.density, s.hDp * s.density, s.density,
                topInset = 24 * s.density, bottomInset = 48 * s.density,
                compact = compact, labels = labels,
            )
        }
    }

    private fun Float.finite() = !isNaN() && !isInfinite()

    @Test
    fun geometryIsFiniteEverywhere() = geos().forEach { (name, g) ->
        listOf(g.cx, g.cy, g.radius, g.thetaMax, g.thetaSafe, g.step, g.iconSize).forEach {
            assertTrue("$name: non-finite value $it", it.finite())
        }
        assertTrue("$name: radius must be positive", g.radius > 0f)
        assertTrue("$name: step must be positive", g.step > 0f)
        assertTrue("$name: slots >= 1", g.slots >= 1)
    }

    @Test
    fun safeAngleIsWithinArc() = geos().forEach { (name, g) ->
        assertTrue("$name: thetaSafe >= 0", g.thetaSafe >= 0f)
        assertTrue("$name: thetaSafe <= thetaMax", g.thetaSafe <= g.thetaMax)
    }

    @Test
    fun firstAndLastItemRestFullyVisible() = geos().forEach { (name, g) ->
        for (count in listOf(1, 2, g.slots, g.slots + 1, 69, 200)) {
            val max = g.maxScroll(count)
            val first = g.thetaOf(0, count, 0f)
            val last = g.thetaOf(count - 1, count, max)
            val eps = 1e-4f
            assertTrue("$name count=$count: first item outside safe zone ($first)", abs(first) <= g.thetaSafe + eps || count <= g.slots)
            assertTrue("$name count=$count: last item outside safe zone ($last)", abs(last) <= g.thetaSafe + eps || count <= g.slots)
            assertEquals("$name count=$count: first item faded", 1f, g.edgeFade(first), 1e-3f)
            assertEquals("$name count=$count: last item faded", 1f, g.edgeFade(last), 1e-3f)
        }
    }

    @Test
    fun shortListsAreCentredAndNeverScroll() = geos().forEach { (name, g) ->
        for (count in 1..g.slots) {
            assertEquals("$name count=$count", 0f, g.maxScroll(count), 0f)
            val mid = (g.thetaOf(0, count, 0f) + g.thetaOf(count - 1, count, 0f)) / 2f
            assertEquals("$name count=$count not centred", 0f, mid, 1e-4f)
        }
    }

    @Test
    fun visibleRangeStaysInBounds() = geos().forEach { (name, g) ->
        assertTrue("$name: empty list", g.visibleRange(0, 0f).isEmpty())
        assertEquals("$name: single item", 0..0, g.visibleRange(1, 0f))
        for (count in listOf(g.slots, 200)) {
            val max = g.maxScroll(count)
            for (scroll in listOf(0f, max / 2f, max, max + 1f, -1f)) {
                val r = g.visibleRange(count, scroll)
                if (!r.isEmpty()) {
                    assertTrue("$name count=$count scroll=$scroll first<0", r.first >= 0)
                    assertTrue("$name count=$count scroll=$scroll last>=count", r.last <= count - 1)
                }
            }
            // Every item that would be drawn opaque must be inside the composed range.
            val r = g.visibleRange(count, max / 2f)
            for (i in 0 until count) {
                if (g.edgeFade(g.thetaOf(i, count, max / 2f)) > 0f) assertTrue("$name: item $i visible but not composed", i in r)
            }
        }
    }

    @Test
    fun edgeFadeIsMonotonicAndBounded() = geos().forEach { (name, g) ->
        var prev = 1f
        var t = 0f
        while (t < g.thetaMax + g.step) {
            val f = g.edgeFade(t)
            assertTrue("$name: fade out of range $f", f in 0f..1f)
            assertTrue("$name: fade increased at $t", f <= prev + 1e-6f)
            assertEquals("$name: fade asymmetric", f, g.edgeFade(-t), 1e-6f)
            prev = f
            t += g.step / 10f
        }
        assertEquals("$name: fully faded past the end", 0f, g.edgeFade(g.thetaMax + g.step), 1e-6f)
    }

    @Test
    fun focusPeaksAtCentre() = geos().forEach { (name, g) ->
        assertEquals("$name", 1f, g.focus(0f), 1e-6f)
        assertEquals("$name", 0f, g.focus(g.step * 2f), 1e-6f)
        assertEquals("$name: no apps", -1, g.focusedIndex(0, 0f))
        val count = 200
        for (scroll in listOf(0f, g.maxScroll(count))) {
            val i = g.focusedIndex(count, scroll)
            assertTrue("$name: focused index in range", i in 0 until count)
        }
    }

    @Test
    fun compactFitsMoreAndIconsOnlyIsBigger() {
        val d = 2.625f
        fun g(compact: Boolean, labels: Boolean) = ArcGeometry(411 * d, 914 * d, d, 24 * d, 48 * d, compact, labels)
        assertTrue("compact shows more slots", g(true, true).slots > g(false, true).slots)
        assertTrue("icons-only icons are bigger", g(false, false).iconSize > g(false, true).iconSize)
    }

    @Test
    fun hitZonesDoNotOverlapRail() = geos().forEach { (name, g) ->
        val railPoint = androidx.compose.ui.geometry.Offset(g.railLeft + 4f, (g.railTop + g.railBottom) / 2f)
        assertTrue("$name", g.inRail(railPoint))
        assertFalse("$name: dial centre is not rail", g.inRail(g.dialCenter))
        assertTrue("$name: dial centre is dial", g.inDial(g.dialCenter))
    }
}
