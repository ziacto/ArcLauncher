package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.contrast
import androidx.compose.ui.graphics.compositeOver
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val RailLetters = ('A'..'Z').toList() + '#'

/**
 * Neon A–Z scrubber. Letters with apps magnify around the finger and a hex bubble shows the current one; letters
 * with none stay as a quiet dimmed glyph that the finger, TalkBack and the bubble pass over.
 */
@Composable
fun AlphabetRail(
    geo: ArcGeometry,
    available: Set<Char>,
    selected: Char?,
    haptics: Boolean,
    onLetter: (Char) -> Unit,
) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val small = remember(measurer) {
        val style = TextStyle(fontFamily = Mono, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        RailLetters.map { measurer.measure(it.toString(), style) }
    }
    // Empty letters: same glyph at regular weight, so the rail keeps its full A–Z rhythm without implying a target.
    val quiet = remember(measurer) {
        val style = TextStyle(fontFamily = Mono, fontSize = 11.sp, fontWeight = FontWeight.Normal)
        RailLetters.map { measurer.measure(it.toString(), style) }
    }
    val big = remember(measurer) {
        val style = TextStyle(fontFamily = Mono, fontSize = 38.sp, fontWeight = FontWeight.Bold)
        RailLetters.map { measurer.measure(it.toString(), style) }
    }
    var touchY by remember { mutableFloatStateOf(Float.NaN) }
    var current by remember { mutableIntStateOf(-1) }
    // Letter the bubble shows: the last live letter under the finger (read only in draw).
    var bubble by remember { mutableIntStateOf(-1) }
    val touch = remember { Animatable(0f) }
    val hapticsState = rememberUpdatedState(haptics)
    val onLetterState = rememberUpdatedState(onLetter)
    val live = rememberUpdatedState { i: Int -> RailLetters[i].let { it in available || it == selected } }

    val n = RailLetters.size
    val rowH = (geo.railBottom - geo.railTop) / n
    fun yOf(i: Int) = geo.railTop + rowH * (i + 0.5f)
    fun indexAt(y: Float) = ((y - geo.railTop) / rowH).toInt().coerceIn(0, n - 1)

    // Paths live for the composable's lifetime; the cache block below only rebuilds their points.
    val framePath = remember { Path() }
    val innerPath = remember { Path() }
    val hexPath = remember { Path() }

    Spacer(
        Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            // Bracket paths, glass gradients and the 27 resting letter colours depend only on geometry, the theme and
            // the available/selected letters: built here once, replayed each frame. Only the touch state is read in
            // onDrawBehind, so scrubbing never rebuilds them.
            val left = geo.railLeft
            val right = geo.railRight
            val top = geo.railTop
            val bottom = geo.railBottom
            val cut = 10.dp.toPx()
            // Long neon bracket: slants in from near the status bar, runs down the rail, slants out to the nav bar.
            fun bracket(path: Path, inset: Float) = path.apply {
                reset()
                moveTo(right, geo.bracketTop)
                lineTo(left + inset + cut, top - 8.dp.toPx())
                lineTo(left + inset, top - 8.dp.toPx() + cut)
                lineTo(left + inset, bottom + 8.dp.toPx() - cut)
                lineTo(left + inset + cut, bottom + 8.dp.toPx())
                lineTo(right, geo.bracketBottom)
            }
            val frame = bracket(framePath, 0f)
            val inner = bracket(innerPath, -5.dp.toPx())
            val glassR = 19.dp.toPx()
            val glassTopLeft = Offset(left + 3.dp.toPx(), top - 4.dp.toPx())
            val glassSize = androidx.compose.ui.geometry.Size(right - left - 3.dp.toPx(), bottom - top + 8.dp.toPx())
            val glassCorner = androidx.compose.ui.geometry.CornerRadius(glassR, glassR)
            // The shared liquid-glass recipe (ui/Glass.kt): contrast-safe base, top sheen, top-left specular rim.
            val amoled = c.mode == PaletteMode.Amoled
            val glassBase = c.bg.copy(alpha = if (amoled) .9f else .42f)
            val sheenK = if (amoled) .25f else 1f
            val glassFill = if (!glass) null else androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to androidx.compose.ui.graphics.Color.White.copy(alpha = .11f * sheenK),
                .5f to androidx.compose.ui.graphics.Color.White.copy(alpha = .03f * sheenK),
                1f to androidx.compose.ui.graphics.Color.Transparent,
                startY = glassTopLeft.y, endY = glassTopLeft.y + minOf(glassSize.height, 120.dp.toPx()),
            )
            val glassRim = if (!glass) null else if (amoled) androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(c.accent.copy(alpha = .45f), c.secondary.copy(alpha = .35f)),
                startY = glassTopLeft.y, endY = glassTopLeft.y + glassSize.height,
            ) else androidx.compose.ui.graphics.Brush.linearGradient(
                0f to androidx.compose.ui.graphics.Color.White.copy(alpha = .55f),
                .32f to androidx.compose.ui.graphics.Color.White.copy(alpha = .14f),
                .62f to c.accent.copy(alpha = .16f),
                1f to androidx.compose.ui.graphics.Color.Black.copy(alpha = .38f),
                start = glassTopLeft, end = glassTopLeft + Offset(glassSize.width, glassSize.height),
            )
            val glow = Stroke(6.dp.toPx())
            val line = Stroke(1.2.dp.toPx())
            val fine = Stroke(.8.dp.toPx())
            val thin = Stroke(1.dp.toPx())
            // Two-tone: the bracket flows accent -> secondary from top to bottom (one colour when they match).
            fun tone(alpha: Float) = androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(c.accent.copy(alpha = alpha), c.secondary.copy(alpha = alpha)),
                startY = geo.bracketTop, endY = geo.bracketBottom,
            )
            val glowColor = tone(.14f)
            val lineColor = tone(.9f)
            val innerColor = tone(.35f)
            val tickColor = c.accent.copy(alpha = .3f)
            val light = c.mode == PaletteMode.Light
            // On pale glass the letters need more ink: live letters ≥ 4.5:1, dimmed ones ≥ 3:1 against the glass.
            val availableColor = c.text.copy(alpha = if (light) 1f else .85f)
            val missingColor = if (!light) c.textDim.copy(alpha = .28f) else {
                // Margin over 3:1 for the faint colour wash of the backdrop behind the glass.
                listOf(.5f, .58f, .66f, .74f, .82f, 1f).map { c.textDim.copy(alpha = it) }
                    .firstOrNull { contrast(it.compositeOver(c.bg), c.bg) >= 3.6f } ?: c.textDim
            }
            val bases = RailLetters.map { ch ->
                when {
                    ch == selected -> c.secondary
                    ch in available -> availableColor
                    else -> missingColor
                }
            }
            val midX = (left + right) / 2f + 2.dp.toPx()
            val magReach = 64.dp.toPx()
            val magSlide = 30.dp.toPx()
            val hexR = 34.dp.toPx()
            val hexGlow = Stroke(8.dp.toPx())
            val hexLine = Stroke(1.5.dp.toPx())

            // Left-handed: the bracket and glass are mirrored as shapes; letters are placed at mirrored x so they still read.
            val sx = if (geo.mirrored) -1f else 1f
            val letterX = geo.mx(midX)

            onDrawBehind {
                inArcFrame(geo) {
                    if (glassFill != null && glassRim != null) {
                        drawRoundRect(glassBase, topLeft = glassTopLeft, size = glassSize, cornerRadius = glassCorner)
                        drawRoundRect(glassFill, topLeft = glassTopLeft, size = glassSize, cornerRadius = glassCorner)
                        drawRoundRect(glassRim, topLeft = glassTopLeft, size = glassSize, cornerRadius = glassCorner, style = thin)
                    }
                    drawPath(frame, glowColor, style = glow)
                    drawPath(frame, lineColor, style = line)
                    drawPath(inner, innerColor, style = fine)
                }

                val t = touch.value
                val ty = touchY
                RailLetters.forEachIndexed { i, ch ->
                    val y = yOf(i)
                    val base = bases[i]
                    // Tiny tick dot between rows, like the reference rail.
                    if (i < n - 1) drawCircle(tickColor, .8.dp.toPx(), Offset(letterX, y + rowH / 2f))
                    // Letters with no apps: a still, dimmed glyph (no magnify, no accent) at the same mirrored x.
                    if (ch !in available && ch != selected) {
                        val q = quiet[i]
                        drawText(q, base, Offset(letterX - q.size.width / 2f, y - q.size.height / 2f))
                        return@forEachIndexed
                    }
                    val mag = if (ty.isNaN()) 0f else (1f - abs(y - ty) / magReach).coerceIn(0f, 1f) * t
                    val l = small[i]
                    val s = 1f + 0.9f * mag
                    // Magnified letters slide toward the arc.
                    translate(letterX - l.size.width / 2f - sx * magSlide * mag * mag, y - l.size.height / 2f) {
                        scale(s, Offset(l.size.width / 2f, l.size.height / 2f)) {
                            drawText(l, if (mag > 0f) lerp(base, c.accent, mag) else base)
                        }
                    }
                    if (ch == selected) {
                        val x = geo.mx(left + 3.dp.toPx())
                        drawLine(c.secondary, Offset(x, y - 5.dp.toPx()), Offset(x, y + 5.dp.toPx()), 2.dp.toPx())
                    }
                }

                val bi = bubble
                if (t > 0.01f && !ty.isNaN() && bi >= 0) {
                    val l = big[bi]
                    val bc = Offset(geo.mx(left - 80.dp.toPx()), ty.coerceIn(top + hexR, bottom - hexR))
                    val hex = hexPath.apply {
                        reset()
                        for (k in 0..5) {
                            val a = PI / 3 * k
                            val p = bc + Offset((hexR * cos(a)).toFloat(), (hexR * sin(a)).toFloat())
                            if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                        }
                        close()
                    }
                    drawPath(hex, c.bg.copy(alpha = .92f * t))
                    drawPath(hex, c.accent.copy(alpha = .25f * t), style = hexGlow)
                    drawPath(hex, c.accent.copy(alpha = t), style = hexLine)
                    drawLine(c.accent.copy(alpha = .6f * t), bc + Offset(sx * hexR, 0f), Offset(geo.mx(left - 4.dp.toPx()), ty), 1.dp.toPx())
                    drawText(l, c.accent, bc - Offset(l.size.width / 2f, l.size.height / 2f), alpha = t)
                }
            }
        }
    )

    val density = LocalDensity.current
    val inputLeft = geo.railLeft - geo.dp(10f)
    val inputTop = geo.railTop - geo.dp(30f)
    Box(
        Modifier
            // Left-handed, the same strip runs from the left edge (only y is read from touches).
            .offset { IntOffset(if (geo.mirrored) 0 else inputLeft.roundToInt(), inputTop.roundToInt()) }
            .size(
                with(density) { (geo.width - inputLeft).toDp() },
                with(density) { (geo.railBottom - geo.railTop + geo.dp(60f)).toDp() },
            )
            // TalkBack sees the rail as one adjustable slider (swipe up/down or volume keys to change letter).
            .semantics {
                val at = RailLetters.indexOf(selected)
                val liveIdx = RailLetters.indices.filter { live.value(it) }
                contentDescription = "Alphabet index"
                stateDescription = if (at >= 0) "Letter ${RailLetters[at]}" else "No letter selected"
                progressBarRangeInfo = ProgressBarRangeInfo(at.coerceAtLeast(0).toFloat(), 0f..(n - 1).toFloat(), steps = n - 2)
                setProgress { v ->
                    // Snap to the nearest letter that has apps.
                    val want = v.roundToInt().coerceIn(0, n - 1)
                    liveIdx.minByOrNull { abs(it - want) }?.let { onLetterState.value(RailLetters[it]) }
                    liveIdx.isNotEmpty()
                }
                customActions = listOf(
                    CustomAccessibilityAction("Next letter") {
                        liveIdx.firstOrNull { it > at }?.let { onLetterState.value(RailLetters[it]) } != null
                    },
                    CustomAccessibilityAction("Previous letter") {
                        liveIdx.lastOrNull { it < at }?.let { onLetterState.value(RailLetters[it]) } != null
                    },
                )
            }
            .pointerInput(geo) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    bubble = -1
                    scope.launch { touch.animateTo(1f, tween(120)) }
                    fun update(localY: Float) {
                        val y = localY + inputTop
                        touchY = y
                        val i = indexAt(y)
                        // Empty letters are inert: no tick, no jump; the last live letter stays current.
                        if (i != current && live.value(i)) {
                            current = i
                            bubble = i
                            Haptics.railTick(view, hapticsState.value)
                            onLetterState.value(RailLetters[i])
                        }
                    }
                    update(down.position.y)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        update(change.position.y)
                    }
                    current = -1
                    scope.launch { touch.animateTo(0f, tween(240)) }
                }
            }
    )
}
