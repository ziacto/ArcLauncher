package dev.arc.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class Pt(val x: Float, val y: Float)

/**
 * $1 Unistroke recognizer (Wobbrock et al.): resample to [N] points, rotate to the indicative
 * angle, scale to a box, translate to the origin, then compare with a golden-section search over
 * ±45°. Near-1D strokes (a straight "I") are scaled uniformly so they don't blow up into noise.
 */
object Unistroke {
    const val N = 64
    private const val SIZE = 250f
    private val HALF_DIAGONAL = 0.5f * sqrt(2f * SIZE * SIZE)
    private const val ANGLE_RANGE = (PI / 4).toFloat()
    private const val ANGLE_PRECISION = (PI / 90).toFloat()
    private val PHI = (0.5 * (-1.0 + sqrt(5.0))).toFloat()
    private const val ONE_D_RATIO = 0.3f

    fun normalize(points: List<Pt>): List<Pt> {
        require(points.size >= 2) { "need at least two points" }
        var p = resample(points, N)
        p = rotateBy(p, -indicativeAngle(p))
        p = scaleTo(p, SIZE)
        return translateTo(p, Pt(0f, 0f))
    }

    /** Similarity in 0..1 between a raw stroke's normalized form and a normalized template. */
    fun score(candidate: List<Pt>, template: List<Pt>): Float {
        val d = distanceAtBestAngle(candidate, template, -ANGLE_RANGE, ANGLE_RANGE, ANGLE_PRECISION)
        return (1f - d / HALF_DIAGONAL).coerceIn(0f, 1f)
    }

    fun pathLength(points: List<Pt>): Float {
        var d = 0f
        for (i in 1 until points.size) d += dist(points[i - 1], points[i])
        return d
    }

    private fun resample(points: List<Pt>, n: Int): List<Pt> {
        val interval = pathLength(points) / (n - 1)
        if (interval <= 0f) return List(n) { points.first() }
        val src = points.toMutableList()
        val out = mutableListOf(src[0])
        var acc = 0f
        var i = 1
        while (i < src.size) {
            val d = dist(src[i - 1], src[i])
            if (acc + d >= interval && d > 0f) {
                val t = (interval - acc) / d
                val q = Pt(src[i - 1].x + t * (src[i].x - src[i - 1].x), src[i - 1].y + t * (src[i].y - src[i - 1].y))
                out += q
                src.add(i, q)
                acc = 0f
            } else {
                acc += d
            }
            i++
        }
        while (out.size < n) out += src.last()
        return out.take(n)
    }

    private fun centroid(p: List<Pt>) = Pt(p.sumOf { it.x.toDouble() }.toFloat() / p.size, p.sumOf { it.y.toDouble() }.toFloat() / p.size)

    private fun indicativeAngle(p: List<Pt>): Float {
        val c = centroid(p)
        return atan2(c.y - p[0].y, c.x - p[0].x)
    }

    private fun rotateBy(p: List<Pt>, angle: Float): List<Pt> {
        val c = centroid(p)
        val cos = cos(angle)
        val sin = sin(angle)
        return p.map { Pt((it.x - c.x) * cos - (it.y - c.y) * sin + c.x, (it.x - c.x) * sin + (it.y - c.y) * cos + c.y) }
    }

    private fun scaleTo(p: List<Pt>, size: Float): List<Pt> {
        val minX = p.minOf { it.x }
        val maxX = p.maxOf { it.x }
        val minY = p.minOf { it.y }
        val maxY = p.maxOf { it.y }
        val w = max(maxX - minX, 1e-3f)
        val h = max(maxY - minY, 1e-3f)
        return if (min(w, h) / max(w, h) < ONE_D_RATIO) {
            val s = size / max(w, h)
            p.map { Pt(it.x * s, it.y * s) }
        } else {
            p.map { Pt(it.x * (size / w), it.y * (size / h)) }
        }
    }

    private fun translateTo(p: List<Pt>, to: Pt): List<Pt> {
        val c = centroid(p)
        return p.map { Pt(it.x + to.x - c.x, it.y + to.y - c.y) }
    }

    private fun distanceAtBestAngle(p: List<Pt>, t: List<Pt>, from: Float, to: Float, precision: Float): Float {
        var a = from
        var b = to
        var x1 = PHI * a + (1 - PHI) * b
        var f1 = distanceAtAngle(p, t, x1)
        var x2 = (1 - PHI) * a + PHI * b
        var f2 = distanceAtAngle(p, t, x2)
        while (abs(b - a) > precision) {
            if (f1 < f2) {
                b = x2; x2 = x1; f2 = f1
                x1 = PHI * a + (1 - PHI) * b
                f1 = distanceAtAngle(p, t, x1)
            } else {
                a = x1; x1 = x2; f1 = f2
                x2 = (1 - PHI) * a + PHI * b
                f2 = distanceAtAngle(p, t, x2)
            }
        }
        return min(f1, f2)
    }

    private fun distanceAtAngle(p: List<Pt>, t: List<Pt>, angle: Float): Float {
        val r = rotateBy(p, angle)
        var d = 0f
        for (i in r.indices) d += dist(r[i], t[i])
        return d / r.size
    }

    private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
}

/** Single-stroke letter shapes in a unit box (y down). Only used once a letter is assigned to an app. */
object LetterTemplates {
    private fun arc(cx: Float, cy: Float, r: Float, fromDeg: Float, toDeg: Float, steps: Int = 24): List<Pt> =
        List(steps + 1) { i ->
            val a = Math.toRadians((fromDeg + (toDeg - fromDeg) * i / steps).toDouble())
            Pt(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
        }

    private fun pts(vararg xy: Float): List<Pt> = xy.toList().chunked(2) { Pt(it[0], it[1]) }

    val raw: Map<Char, List<Pt>> = mapOf(
        'A' to pts(0f, 1f, .5f, 0f, 1f, 1f),
        'B' to pts(0f, 1f, 0f, 0f, .6f, .05f, .65f, .45f, 0f, .5f, .7f, .55f, .7f, .95f, 0f, 1f),
        'C' to arc(.5f, .5f, .5f, -45f, -315f),
        'D' to pts(0f, 1f, 0f, 0f, .6f, .1f, .9f, .5f, .6f, .9f, 0f, 1f),
        'E' to pts(1f, 0f, 0f, 0f, 0f, .5f, .7f, .5f, 0f, .5f, 0f, 1f, 1f, 1f),
        'F' to pts(1f, 0f, 0f, 0f, 0f, .5f, .7f, .5f, 0f, .5f, 0f, 1f),
        'G' to arc(.5f, .5f, .5f, -45f, -360f) + pts(1f, .5f, .55f, .5f),
        'H' to pts(0f, 0f, 0f, 1f, 0f, .5f, 1f, .5f, 1f, 0f, 1f, 1f),
        'I' to pts(.5f, 0f, .5f, 1f),
        'J' to pts(1f, 0f, 1f, .8f, .5f, 1f, 0f, .8f),
        'K' to pts(0f, 0f, 0f, 1f, 0f, .5f, 1f, 0f, 0f, .5f, 1f, 1f),
        'L' to pts(0f, 0f, 0f, 1f, 1f, 1f),
        'M' to pts(0f, 1f, 0f, 0f, .5f, .6f, 1f, 0f, 1f, 1f),
        'N' to pts(0f, 1f, 0f, 0f, 1f, 1f, 1f, 0f),
        'O' to arc(.5f, .5f, .5f, -90f, -450f),
        'P' to pts(0f, 1f, 0f, 0f, .7f, .05f, .75f, .45f, 0f, .5f),
        'Q' to arc(.5f, .5f, .5f, -90f, -450f) + pts(.65f, .65f, 1f, 1f),
        'R' to pts(0f, 1f, 0f, 0f, .7f, .05f, .75f, .45f, 0f, .5f, 1f, 1f),
        'S' to pts(1f, .1f, .5f, 0f, 0f, .2f, .5f, .5f, 1f, .8f, .5f, 1f, 0f, .9f),
        'T' to pts(0f, 0f, 1f, 0f, .5f, 0f, .5f, 1f),
        'U' to pts(0f, 0f, 0f, .8f, .5f, 1f, 1f, .8f, 1f, 0f),
        'V' to pts(0f, 0f, .5f, 1f, 1f, 0f),
        'W' to pts(0f, 0f, .25f, 1f, .5f, .4f, .75f, 1f, 1f, 0f),
        'X' to pts(0f, 0f, 1f, 1f, 1f, 0f, 0f, 1f),
        'Y' to pts(0f, 0f, .5f, .5f, 1f, 0f, .5f, .5f, .5f, 1f),
        'Z' to pts(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f),
    )

    private val normalized = HashMap<Char, List<Pt>>()

    fun normalized(c: Char): List<Pt>? = raw[c]?.let { r -> normalized.getOrPut(c) { Unistroke.normalize(r.map { Pt(it.x * 100f, it.y * 100f) }) } }
}

/** A gesture bound to an app: either a built-in letter or up to three user-drawn templates. */
data class GestureAssignment(
    val id: String,
    val appKey: String,
    val letter: Char? = null,
    /** Normalized ($1) templates for custom gestures. */
    val templates: List<List<Pt>> = emptyList(),
) {
    fun allTemplates(): List<List<Pt>> = letter?.let { listOfNotNull(LetterTemplates.normalized(it)) } ?: templates
}

data class GestureMatch(val assignment: GestureAssignment, val score: Float)

object Gestures {
    const val MIN_SCORE = 0.8f

    private var sp: SharedPreferences? = null
    private val _assignments = MutableStateFlow<List<GestureAssignment>>(emptyList())
    val assignments: StateFlow<List<GestureAssignment>> = _assignments

    fun init(context: Context) {
        if (sp != null) return
        val prefs = context.applicationContext.getSharedPreferences("arc_gestures", Context.MODE_PRIVATE)
        sp = prefs
        _assignments.value = prefs.getString("assignments", null)?.let(::decodeAll).orEmpty()
    }

    /** Best match across all assignments, or null when nothing reaches [MIN_SCORE]. */
    fun recognize(stroke: List<Pt>, among: List<GestureAssignment> = _assignments.value): GestureMatch? =
        bestMatch(stroke, among)?.takeIf { it.score >= MIN_SCORE }

    fun bestMatch(stroke: List<Pt>, among: List<GestureAssignment>): GestureMatch? {
        if (stroke.size < 2 || among.isEmpty()) return null
        val candidate = Unistroke.normalize(stroke)
        var best: GestureMatch? = null
        for (a in among) for (t in a.allTemplates()) {
            val s = Unistroke.score(candidate, t)
            if (best == null || s > best.score) best = GestureMatch(a, s)
        }
        return best
    }

    fun addLetter(appKey: String, letter: Char) =
        save(_assignments.value.filterNot { it.letter == letter } + GestureAssignment(newId(), appKey, letter = letter))

    fun addCustom(appKey: String, strokes: List<List<Pt>>) =
        save(_assignments.value + GestureAssignment(newId(), appKey, templates = strokes.map(Unistroke::normalize)))

    fun remove(id: String) = save(_assignments.value.filterNot { it.id == id })

    private fun save(list: List<GestureAssignment>) {
        _assignments.value = list
        sp?.edit { putString("assignments", encodeAll(list)) }
    }

    private fun newId() = java.lang.Long.toString(System.nanoTime(), 36)

    // Compact text form: one assignment per line, "id|appKey|letter|tmpl;tmpl" with points as "x,y" at 1 decimal.
    internal fun encodeAll(list: List<GestureAssignment>): String = list.joinToString("\n") { a ->
        val tmpl = a.templates.joinToString(";") { t -> t.joinToString(" ") { "%.1f,%.1f".format(java.util.Locale.ROOT, it.x, it.y) } }
        listOf(a.id, a.appKey.replace("|", "\\u007c"), a.letter?.toString().orEmpty(), tmpl).joinToString("|")
    }

    internal fun decodeAll(text: String): List<GestureAssignment> = text.lines().mapNotNull { line ->
        val parts = line.split("|")
        if (parts.size != 4) return@mapNotNull null
        runCatching {
            val templates = if (parts[3].isEmpty()) emptyList() else parts[3].split(";").map { t ->
                t.split(" ").map { xy -> xy.split(",").let { Pt(it[0].toFloat(), it[1].toFloat()) } }
            }
            GestureAssignment(parts[0], parts[1].replace("\\u007c", "|"), parts[2].firstOrNull(), templates)
        }.getOrNull()
    }
}
