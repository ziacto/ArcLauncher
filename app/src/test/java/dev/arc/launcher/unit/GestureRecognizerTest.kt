package dev.arc.launcher.unit

import dev.arc.launcher.data.GestureAssignment
import dev.arc.launcher.data.Gestures
import dev.arc.launcher.data.LetterTemplates
import dev.arc.launcher.data.Pt
import dev.arc.launcher.data.Unistroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class GestureRecognizerTest {
    /** A "hand-drawn" version of a letter: scaled, rotated, offset, densified and jittered. */
    private fun drawn(c: Char, scale: Float = 300f, rotDeg: Float = 0f, seed: Int = 1, jitter: Float = 4f): List<Pt> {
        val rnd = Random(seed)
        val a = Math.toRadians(rotDeg.toDouble())
        val raw = LetterTemplates.raw.getValue(c)
        val dense = raw.zipWithNext().flatMap { (p, q) -> List(12) { i -> Pt(p.x + (q.x - p.x) * i / 12f, p.y + (q.y - p.y) * i / 12f) } } + raw.last()
        return dense.map {
            val x = it.x * scale
            val y = it.y * scale
            Pt(
                (x * cos(a) - y * sin(a)).toFloat() + 500f + rnd.nextFloat() * jitter,
                (x * sin(a) + y * cos(a)).toFloat() + 800f + rnd.nextFloat() * jitter,
            )
        }
    }

    private val assigned = listOf('L', 'Z', 'O', 'V', 'C', 'S').map { GestureAssignment("id$it", "app$it", letter = it) }

    @Test
    fun recognizesAssignedLetters() {
        for (c in assigned.mapNotNull { it.letter }) {
            val m = Gestures.recognize(drawn(c), assigned)
            assertNotNull("no match for $c", m)
            assertEquals("wrong match for $c", "app$c", m!!.assignment.appKey)
        }
    }

    @Test
    fun scaleAndSmallRotationInvariant() {
        for ((scale, rot) in listOf(60f to 0f, 900f to 0f, 300f to 15f, 300f to -20f)) {
            val m = Gestures.recognize(drawn('L', scale, rot, seed = 7), assigned)
            assertEquals("L at scale=$scale rot=$rot", "appL", m?.assignment?.appKey)
        }
    }

    @Test
    fun rejectsScribbles() {
        val rnd = Random(42)
        var accepted = 0
        repeat(20) {
            val scribble = List(80) { Pt(rnd.nextFloat() * 600f, rnd.nextFloat() * 600f) }
            if (Gestures.recognize(scribble, assigned) != null) accepted++
        }
        assertTrue("scribbles accepted: $accepted/20", accepted <= 1)
    }

    @Test
    fun unassignedLettersNeverMatch() {
        assertNull(Gestures.recognize(drawn('M'), emptyList()))
    }

    @Test
    fun customTemplatesAndEncodingRoundTrip() {
        val samples = List(3) { drawn('W', seed = it) }
        val a = GestureAssignment("x1", "com.app/.Main#0", templates = samples.map(Unistroke::normalize))
        val m = Gestures.recognize(drawn('W', seed = 9), listOf(a))
        assertEquals("com.app/.Main#0", m?.assignment?.appKey)
        val decoded = Gestures.decodeAll(Gestures.encodeAll(listOf(a, assigned[0])))
        assertEquals(2, decoded.size)
        assertEquals(a.appKey, decoded[0].appKey)
        assertEquals(3, decoded[0].templates.size)
        assertEquals(Unistroke.N, decoded[0].templates[0].size)
        assertEquals('L', decoded[1].letter)
        // Decoded templates still recognize the gesture.
        assertEquals(a.appKey, Gestures.recognize(drawn('W', seed = 11), decoded.take(1))?.assignment?.appKey)
    }

    @Test
    fun straightLineIsStable() {
        val i = GestureAssignment("i", "appI", letter = 'I')
        assertEquals("appI", Gestures.recognize(drawn('I'), listOf(i))?.assignment?.appKey)
    }
}
