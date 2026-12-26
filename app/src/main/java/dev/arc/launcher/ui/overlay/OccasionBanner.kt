package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.theme.Sans
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.OccasionSwitcher
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.drawFireworks
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import java.time.LocalDate

/** "🎆 It's New Year's Eve. Switch theme?" with YES / NOT NOW, shown at the top of home. */
@Composable
fun BoxScope.OccasionBanner(ask: OccasionSwitcher.Action.Ask?, onYes: () -> Unit, onNotNow: () -> Unit) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    // Keep the last prompt while the banner animates out.
    val last = remember { arrayOfNulls<OccasionSwitcher.Action.Ask>(1) }
    ask?.let { last[0] = it }
    AnimatedVisibility(
        ask != null,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
    ) {
        val a = last[0] ?: return@AnimatedVisibility
        val shape = Shapes.l
        Column(
            Modifier
                .statusBarsPadding()
                .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(c.bg.copy(alpha = .9f), shape)
                .then(if (glass) Modifier.liquidGlass(shape, c) else Modifier)
                .padding(16.dp)
                .semantics { contentDescription = a.window.prompt(LocalDate.now()) },
        ) {
            BasicText(
                a.window.prompt(LocalDate.now()),
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, shadow = textHalo()),
            )
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HudChip("YES", selected = true, onClick = onYes)
                HudChip("NOT NOW", onClick = onNotNow)
            }
        }
    }
}

/**
 * One-time New Year moment: a big burst plus a glitching "HAPPY NEW YEAR" title for 6s.
 * The 6s animation is the only thing that draws; nothing runs once it ends.
 */
@Composable
fun NewYearCelebration(year: Int, onDone: () -> Unit) {
    val c = LocalArc.current
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        Haptics.confirm(view, haptics)
        t.animateTo(1f, tween(6000, easing = LinearEasing))
        onDone()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            // Three staggered bursts across the 6 seconds, drawn bigger than the ambient ones.
            val s = t.value * 6f
            drawFireworks(s + 0.8f, size.width, size.height, c.accent, scale = 1.5f)
            drawFireworks(s - 0.4f + 1.25f * 2f, size.width, size.height, c.secondary, scale = 1.2f)
        }
        Box(
            Modifier.graphicsLayer {
                val p = t.value
                alpha = when {
                    p < .05f -> p / .05f
                    p > .85f -> (1f - p) / .15f
                    else -> 1f
                }
                // Glitch: brief horizontal jumps during the first second.
                translationX = if (p < .17f && (p * 60f).toInt() % 3 == 0) 6f else 0f
            },
        ) {
            BasicText(
                "HAPPY NEW YEAR\n$year",
                Modifier.graphicsLayer { translationX = -3f; translationY = 2f },
                style = TextStyle(fontFamily = Sans, color = c.secondary.copy(alpha = .6f), fontSize = 36.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center, letterSpacing = 4.sp),
            )
            BasicText(
                "HAPPY NEW YEAR\n$year",
                style = TextStyle(fontFamily = Sans, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center, letterSpacing = 4.sp, shadow = textHalo()),
            )
        }
    }
}
