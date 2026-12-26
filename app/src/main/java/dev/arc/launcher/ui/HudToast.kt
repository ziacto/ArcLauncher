package dev.arc.launcher.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.skinPanel
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Short confirmations ("Lock screen updated", "Setup exported") in the launcher's own voice: a skin-shaped
 * pill at the bottom of the screen instead of the system toast. [show] goes to the in-app host while one is
 * mounted (ArcApp) and falls back to a system [Toast] otherwise, e.g. from a service or before first frame.
 */
object HudToast {
    private val events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val hosts = AtomicInteger(0)

    /** How long a toast stays up. */
    const val DURATION_MS = 3_000L

    fun show(context: Context, message: String) {
        if (hosts.get() > 0 && events.tryEmit(message)) return
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    /** Bottom-centre host; one per compose tree, above the overlays and clear of the dock/orb. */
    @Composable
    fun BoxScope.Host() {
        var message by remember { mutableStateOf<String?>(null) }
        var tick by remember { mutableStateOf(0) }
        DisposableEffect(Unit) {
            hosts.incrementAndGet()
            onDispose { hosts.decrementAndGet() }
        }
        LaunchedEffect(Unit) { events.asSharedFlow().collect { message = it; tick++ } }
        // Each message restarts the clock, so a second toast extends rather than clips the first.
        LaunchedEffect(tick) {
            if (message == null) return@LaunchedEffect
            delay(DURATION_MS)
            message = null
        }
        val skin = currentSkin()
        val c = LocalArc.current
        AnimatedVisibility(
            message != null,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = ToastClearance, start = Space.gutter, end = Space.gutter),
            enter = slideInVertically(Motion.emphasized(Motion.Medium)) { it / 2 } + fadeIn(Motion.fade(Motion.Short)),
            exit = slideOutVertically(Motion.exit(Motion.Short)) { it / 2 } + fadeOut(Motion.fade(Motion.Short)),
        ) {
            // The text is remembered through the exit animation so the pill doesn't empty while leaving.
            val shown = remember { mutableStateOf(message ?: "") }
            message?.let { shown.value = it }
            Box(
                Modifier
                    .widthIn(max = 420.dp)
                    .heightIn(min = Space.titleRow)
                    .skinPanel(skin, skin.chipShape)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = Space.l, vertical = Space.m),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    shown.value,
                    // The skin's own ink: on light panels (Air, Frost) the home text colour would be white on white.
                    style = TextStyle(fontFamily = skin.font, color = skin.ink, fontSize = 14.sp, textAlign = TextAlign.Center),
                    maxLines = 3,
                )
            }
        }
    }

    /** Space above the navigation bar: clears the Bubble dock and the floating orb on every layout. */
    private val ToastClearance = 96.dp
}
