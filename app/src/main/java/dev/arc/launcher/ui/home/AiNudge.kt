package dev.arc.launcher.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space
import java.util.concurrent.TimeUnit

/**
 * When the home nudge "✦ Connect your AI to unlock Andy" may appear: no AI connected, setup finished, not dismissed in
 * the last 7 days, and not already shown today (it shows at most once a day, for that one visit to home).
 */
object AiNudgePolicy {
    val SNOOZE_MS = TimeUnit.DAYS.toMillis(7)
    private val DAY_MS = TimeUnit.DAYS.toMillis(1)

    fun day(nowMs: Long) = nowMs / DAY_MS

    fun shouldShow(connected: Boolean, onboarded: Boolean, nowMs: Long, dismissedAtMs: Long, lastShownDay: Long): Boolean =
        !connected && onboarded &&
            (dismissedAtMs <= 0L || nowMs - dismissedAtMs >= SNOOZE_MS) &&
            lastShownDay != day(nowMs)
}

/** The nudge's two remembered facts, in a small prefs file of their own. */
class AiNudgeStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    val dismissedAt: Long get() = sp.getLong("dismissed_at", 0L)
    val lastShownDay: Long get() = sp.getLong("shown_day", -1L)
    fun dismiss(nowMs: Long) = sp.edit { putLong("dismissed_at", nowMs) }
    fun markShown(nowMs: Long) = sp.edit { putLong("shown_day", AiNudgePolicy.day(nowMs)) }

    companion object { const val FILE = "arc_ai_nudge" }
}

/** Space the card keeps above the navigation bar so it clears every layout's dock, dial and the floating orb. */
private val NudgeClearance = MuseOrbClearance + Space.xxl

/**
 * Small, dismissible card shown at the bottom of home while no AI is connected (above the dock and orb, so no
 * layout's header is covered). Checked when home comes to the front; tapping it opens Andy's panel (which
 * explains and offers Connect OpenCode / another provider); ✕ hides it for 7 days.
 */
@Composable
fun BoxScope.AiNudge(
    connected: Boolean,
    onboarded: Boolean,
    onConnect: () -> Unit,
    store: AiNudgeStore = AiNudgeStore(LocalContext.current),
    now: () -> Long = System::currentTimeMillis,
) {
    var showing by remember { mutableStateOf(false) }
    val state = rememberUpdatedState(connected to onboarded)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (showing) return@LifecycleEventEffect
        val t = now()
        if (AiNudgePolicy.shouldShow(state.value.first, state.value.second, t, store.dismissedAt, store.lastShownDay)) {
            store.markShown(t)
            showing = true
        }
    }
    // One visit only: leaving home ends today's nudge.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { showing = false }

    val c = LocalArc.current
    val glass = LocalGlass.current
    AnimatedVisibility(
        showing && !connected,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(Motion.emphasized(Motion.Medium)) { it / 2 } + fadeIn(Motion.fade(Motion.Short)),
        exit = slideOutVertically(Motion.exit(Motion.Short)) { it / 2 } + fadeOut(Motion.fade(Motion.Short)),
    ) {
        val shape = Shapes.l
        Row(
            Modifier
                .navigationBarsPadding()
                .padding(bottom = NudgeClearance, start = Space.gutter, end = Space.gutter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(c.bg.copy(alpha = .9f), shape)
                .then(if (glass) Modifier.liquidGlass(shape, c) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A deliberate two-line card: an accent spark, the ask on one line (it steps down a little rather than
            // wrap on narrow phones) and a short reassurance under it.
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = Space.titleRow)
                    .clickable(role = Role.Button, onClickLabel = "Connect your AI") { showing = false; onConnect() }
                    .padding(start = Space.m, top = Space.m, bottom = Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .background(c.accent.copy(alpha = .14f), CircleShape)
                        .border(1.dp, Brush.linearGradient(listOf(c.accent.copy(alpha = .7f), c.secondary.copy(alpha = .7f))), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("✦", style = TextStyle(fontFamily = Sans, color = c.accent, fontSize = 16.sp))
                }
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    BasicText(
                        "Connect your AI to unlock $MUSE_NAME",
                        style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, shadow = textHalo()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 12.5.sp, maxFontSize = 15.sp, stepSize = .5.sp),
                    )
                    BasicText(
                        "Bring your own key · 1 minute",
                        Modifier.padding(top = 2.dp),
                        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                Modifier
                    .size(Space.titleRow)
                    .clickable(role = Role.Button) { store.dismiss(now()); showing = false }
                    .semantics { contentDescription = "Dismiss for 7 days" },
                contentAlignment = Alignment.Center,
            ) {
                Image(rememberVectorPainter(Icons.Outlined.Close), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(c.textDim))
            }
        }
    }
}
