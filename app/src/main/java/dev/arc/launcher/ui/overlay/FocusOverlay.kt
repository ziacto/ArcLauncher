package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.FocusRules
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos

private const val COUNTDOWN_S = 10
private const val BREATH_MS = 8_000L // 4s in, 4s out

/**
 * The Breathe gate shown before a distracting app opens while Focus is on.
 * "NOT NOW" is the default; "OPEN ANYWAY" unlocks after a 10s countdown.
 */
@Composable
fun FocusGate(app: AppInfo?, onOpen: () -> Unit, onCancel: () -> Unit) {
    AnimatedVisibility(app != null, enter = fadeIn(Motion.fade(250)), exit = fadeOut(Motion.exit(200))) {
        val shown = remember { arrayOfNulls<AppInfo>(1) }
        app?.let { shown[0] = it }
        val target = shown[0] ?: return@AnimatedVisibility
        val c = LocalArc.current
        var left by remember(target.key) { mutableIntStateOf(COUNTDOWN_S) }
        var startMs by remember(target.key) { mutableLongStateOf(-1L) }
        var nowMs by remember(target.key) { mutableLongStateOf(0L) }
        LaunchedEffect(target.key) {
            while (left > 0) { delay(1000); left-- }
        }
        // The breathing ring only animates while the gate is on screen.
        LaunchedEffect(target.key) {
            while (true) withFrameMillis { if (startMs < 0) startMs = it; nowMs = it - startMs }
        }
        BackHandler(onBack = onCancel)
        val today by Focus.todayMs.collectAsState()

        Column(
            Modifier
                .fillMaxSize()
                .background(c.bg.copy(alpha = .97f))
                .pointerInput(Unit) { detectTapGestures { } }
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            HudText("// FOCUS", color = c.accent, size = 12.sp, spacing = 3.sp)
            Spacer(Modifier.height(28.dp))
            Canvas(Modifier.size(220.dp).semantics { contentDescription = "Breathing guide" }) {
                // 0→1→0 over 8s: inhale 4s, exhale 4s.
                val phase = ((nowMs % BREATH_MS).toFloat() / BREATH_MS)
                val breath = ((1 - cos(phase * 2 * PI)) / 2).toFloat()
                val r = size.minDimension / 2f * (0.45f + 0.5f * breath)
                drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = .25f), Color.Transparent), center, r * 1.4f), r * 1.4f, center)
                drawCircle(c.accent.copy(alpha = .9f), r, center, style = Stroke(2.dp.toPx()))
                drawCircle(c.accent.copy(alpha = .25f), size.minDimension / 2f * 0.95f, center, style = Stroke(1.dp.toPx()))
            }
            val inhale = (nowMs % BREATH_MS) < BREATH_MS / 2
            HudText(if (inhale) "BREATHE IN" else "BREATHE OUT", Modifier.padding(top = 16.dp), color = c.textDim, size = 12.sp, spacing = 3.sp)
            Spacer(Modifier.height(32.dp))
            AppIconImage(target, 56.dp)
            BasicText(
                if (left > 0) "Open ${target.label} in ${left}s?" else "Still want ${target.label}?",
                Modifier.padding(top = 14.dp),
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center),
            )
            BasicText(
                "Distraction time today: ${FocusRules.format(today)}",
                Modifier.padding(top = 6.dp),
                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp, textAlign = TextAlign.Center),
            )
            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HudChip("NOT NOW", selected = true, onClick = onCancel)
                HudChip(
                    if (left > 0) "OPEN ANYWAY · $left" else "OPEN ANYWAY",
                    color = if (left > 0) c.textDim.copy(alpha = .5f) else c.text,
                ) { if (left == 0) onOpen() }
            }
        }
    }
}
