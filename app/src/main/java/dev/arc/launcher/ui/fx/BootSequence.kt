package dev.arc.launcher.ui.fx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Mono

/**
 * Decides when the intro plays: once after install, and once after each unlock
 * (ACTION_USER_PRESENT), never when motion is off or system animations are disabled.
 */
object BootTrigger {
    @Volatile private var pending = false
    private var started = false

    /** Pure decision, unit-tested. */
    fun shouldPlay(pending: Boolean, enabled: Boolean, ambient: Boolean, animatorScale: Float) =
        pending && enabled && ambient && animatorScale > 0f

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val sp = app.getSharedPreferences("arc_boot", Context.MODE_PRIVATE)
        if (!sp.getBoolean("seen", false)) {
            pending = true
            sp.edit { putBoolean("seen", true) }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { pending = true }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Test hook / unlock simulation. */
    fun markPending() { pending = true }

    /** Returns true at most once per unlock; always clears the flag. */
    fun consume(context: Context, enabled: Boolean, ambient: Boolean): Boolean {
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val play = shouldPlay(pending, enabled, ambient, scale)
        pending = false
        return play
    }
}

private const val BOOT_MS = 1100
private const val TITLE = "ARC//OS · SYSTEM ONLINE"

/**
 * ≤1.1s intro: rings draw in, a scan line sweeps, the title types on, then everything fades as the
 * layout's own reveal plays underneath. Any tap skips it. Removed from composition when done, so
 * it costs no frames afterwards.
 */
@Composable
fun BootSequence(trigger: Int) {
    if (trigger <= 0) return
    var active by remember(trigger) { mutableStateOf(true) }
    if (!active) return
    val c = LocalArc.current
    val t = remember(trigger) { Animatable(0f) }
    LaunchedEffect(trigger) {
        t.animateTo(1f, tween(BOOT_MS, easing = LinearEasing))
        active = false
    }
    // Fade out over the last 30%.
    val fade = { (1f - ((t.value - 0.7f) / 0.3f).coerceIn(0f, 1f)) }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade() }
            .pointerInput(trigger) { detectTapGestures { active = false } },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = t.value
            drawRect(c.bg.copy(alpha = 0.92f))
            val center = Offset(size.width / 2f, size.height * 0.45f)
            val base = size.minDimension * 0.18f
            // Three rings drawing in, staggered.
            for (k in 0..2) {
                val local = ((p - k * 0.12f) / 0.5f).coerceIn(0f, 1f)
                if (local <= 0f) continue
                val r = base * (1f + k * 0.45f)
                drawArc(
                    c.accent.copy(alpha = 0.85f - k * 0.2f),
                    startAngle = -90f + k * 40f, sweepAngle = 360f * local, useCenter = false,
                    topLeft = center - Offset(r, r), size = Size(2 * r, 2 * r),
                    style = Stroke((2.5f - k * 0.6f).dp.toPx()),
                )
            }
            // Core glow.
            drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.35f * p), Color.Transparent), center, base), base, center)
            // Scan line sweeping down once.
            val scanY = size.height * ((p / 0.8f).coerceIn(0f, 1f))
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, c.accent.copy(alpha = 0.25f), Color.Transparent), startY = scanY - 40f, endY = scanY + 40f),
                topLeft = Offset(0f, scanY - 40f), size = Size(size.width, 80f),
            )
        }
        val typed = ((t.value - 0.25f) / 0.45f).coerceIn(0f, 1f)
        BasicText(
            TITLE.take((TITLE.length * typed).toInt()),
            Modifier.padding(top = 300.dp),
            style = TextStyle(color = c.text, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp),
        )
    }
}
