package dev.arc.launcher.ui.muse

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Space
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/*
 * Live pieces of the Muse panel: the phase indicator, the user's words as they're recognised and
 * Andy's reply as it streams and is spoken. Everything that moves exists only while a phase is
 * active, so a resting panel costs no frames.
 */

private const val CARET = "▍"

/** "● LISTENING" style label with a small moving glyph: mic bars, thinking dots or speech wave. */
@Composable
fun PhaseIndicator(phase: MusePhase, label: String, level: () -> Float, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val color = if (phase == MusePhase.Error) c.danger else c.accent
    Row(
        modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        when (phase) {
            MusePhase.Listening, MusePhase.Thinking, MusePhase.Speaking -> PhaseGlyph(phase, color, level)
            else -> Unit
        }
        HudText(label, color = color, size = 11.sp, spacing = 2.sp)
    }
}

@Composable
private fun PhaseGlyph(phase: MusePhase, color: Color, level: () -> Float) {
    // Composed only while active: the transition (and its frames) stops when the phase goes idle.
    val clock = rememberInfiniteTransition(label = "phase")
    val t by clock.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    Canvas(Modifier.size(width = 22.dp, height = 12.dp)) {
        val h = size.height
        when (phase) {
            MusePhase.Thinking -> repeat(3) { i ->
                // Three dots taking turns to rise.
                val p = ((t - i * .18f) % 1f + 1f) % 1f
                val lift = if (p < .4f) sin(p / .4f * PI.toFloat()) else 0f
                val x = size.width * (i + .5f) / 3f
                drawCircle(color.copy(alpha = .45f + .55f * lift), 2.dp.toPx(), Offset(x, h * .65f - lift * h * .35f))
            }
            else -> repeat(4) { i ->
                // Bars: the mic level while listening, Andy's own voice while speaking, with a gentle sway.
                val sway = .5f + .5f * sin((t + i * .23f) * 2f * PI.toFloat())
                val lv = level().coerceIn(0f, 1f)
                val amp = (.18f + .82f * (lv * (.6f + .4f * sway))).coerceAtMost(1f)
                val bh = (h * amp).coerceAtLeast(2.dp.toPx())
                val bw = 3.dp.toPx()
                val x = size.width * (i + .5f) / 4f - bw / 2
                drawRoundRect(color, Offset(x, (h - bh) / 2), Size(bw, bh), CornerRadius(bw / 2, bw / 2))
            }
        }
    }
}

/**
 * What the user is saying, updated with every partial result: settled words in full, freshly
 * recognised words fading in, and a blinking caret while the mic is open.
 */
@Composable
fun LiveTranscript(text: String, listening: Boolean, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    var settled by remember { mutableIntStateOf(0) }
    val prev = remember { arrayOf("") }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(text) {
        // The recogniser may revise earlier words; only the changed tail fades in.
        settled = commonPrefix(prev[0], text)
        prev[0] = text
        if (settled < text.length) {
            fade.snapTo(0f)
            fade.animateTo(1f, tween(260))
        }
        settled = text.length
    }
    val caretOn = blinkingCaret(listening)
    if (text.isBlank() && !listening) return
    val style = TextStyle(fontFamily = dev.arc.launcher.ui.theme.Sans, color = c.textDim, fontSize = 15.sp)
    val shown = buildAnnotatedString {
        if (text.isBlank()) {
            withStyle(SpanStyle(color = c.textDim.copy(alpha = .7f))) { append("Go ahead, I'm listening") }
        } else {
            append("“")
            val cut = settled.coerceIn(0, text.length)
            append(text.substring(0, cut))
            withStyle(SpanStyle(color = c.text.copy(alpha = fade.value))) { append(text.substring(cut)) }
            if (!listening) append("”")
        }
        if (listening) withStyle(SpanStyle(color = c.accent.copy(alpha = if (caretOn) 1f else 0f))) { append(CARET) }
    }
    BasicText(shown, modifier.semantics { contentDescription = "You said: $text" }, style = style)
}

internal fun commonPrefix(a: String, b: String): Int {
    val n = minOf(a.length, b.length)
    var i = 0
    while (i < n && a[i] == b[i]) i++
    return i
}

/**
 * Andy's reply. While it streams (thinking) a caret trails the newest word; while it's spoken, the
 * part already said is in full colour and the rest is dimmer, so text and voice stay in step.
 */
@Composable
fun SpokenAnswer(answer: String, phase: MusePhase, spokenUpTo: Int, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val speaking = phase == MusePhase.Speaking && spokenUpTo >= 0
    // Glide between word boundaries instead of jumping a whole word at a time.
    val upTo by animateIntAsState(if (speaking) spokenUpTo.coerceIn(0, answer.length) else answer.length, tween(220), label = "spoken")
    val caretOn = blinkingCaret(phase == MusePhase.Thinking)
    val style = TextStyle(fontFamily = dev.arc.launcher.ui.theme.Sans, color = c.text, fontSize = 17.sp)
    val shown = spokenText(answer, if (speaking) upTo else -1, c.text, c.text.copy(alpha = .42f))
    val text = if (phase != MusePhase.Thinking) shown else buildAnnotatedString {
        append(shown)
        withStyle(SpanStyle(color = c.accent.copy(alpha = if (caretOn) 1f else 0f))) { append(CARET) }
    }
    BasicText(text, modifier.semantics { contentDescription = "$MUSE_NAME: $answer" }, style = style)
}

/** [answer] split at [upTo]: spoken part in [spoken], upcoming part in [upcoming]; upTo < 0 means all spoken. */
internal fun spokenText(answer: String, upTo: Int, spoken: Color, upcoming: Color): AnnotatedString = buildAnnotatedString {
    val cut = if (upTo < 0) answer.length else upTo.coerceIn(0, answer.length)
    withStyle(SpanStyle(color = spoken)) { append(answer.substring(0, cut)) }
    if (cut < answer.length) withStyle(SpanStyle(color = upcoming)) { append(answer.substring(cut)) }
}

/** On/off caret blink (~530 ms), writing state only while [active]. */
@Composable
private fun blinkingCaret(active: Boolean): Boolean {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(active) {
        on = true
        while (active) { delay(530); on = !on }
    }
    return active && on
}
