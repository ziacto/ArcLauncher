package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.skinPanel
import dev.arc.launcher.ui.theme.skinScreen
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.SkinTitle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.FeedItem
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalGlass
import kotlinx.coroutines.launch
import kotlin.math.abs

/** "SIGNALS": the launcher's own notification feed. Tap to open, swipe sideways to dismiss. */
@Composable
fun SignalsOverlay(visible: Boolean, apps: List<AppInfo>, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
        val c = LocalArc.current
        val glass = LocalGlass.current
        val ctx = LocalContext.current
        val feed by NotificationHub.feed.collectAsStateWithLifecycle()
        val byPackage = remember(apps) { apps.groupBy { it.component.packageName }.mapValues { it.value.first() } }
        // Re-check access whenever we come back from the system settings screen.
        var granted by remember { mutableStateOf(NotificationHub.isAccessGranted(ctx)) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = NotificationHub.isAccessGranted(ctx) }
        }

        Column(
            Modifier
                .fillMaxSize()
                .skinScreen(skin)
                .pointerInput(Unit) { detectTapGestures { } }
                .readableWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Space.gutter),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                SkinTitle("Signals")
                Spacer(Modifier.weight(1f))
                HudText("%02d LIVE".format(feed.size), color = c.textDim, size = 11.sp)
                Spacer(Modifier.width(16.dp))
                HudText("✕", Modifier.clickable(onClick = onClose).semantics { contentDescription = "Close" }.padding(12.dp), color = c.text, size = 16.sp)
            }
            when {
                !granted -> Column(Modifier.padding(top = 24.dp)) {
                    val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.NOTIFICATION_ACCESS)
                    BasicText(
                        "AI Andy needs notification access to show badges on icons and your notifications here, styled to your theme. " +
                            "They stay on this phone unless you let Andy read them in AI & Andy.",
                        Modifier.padding(bottom = 18.dp),
                        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 14.sp),
                    )
                    HudChip("◈ GRANT NOTIFICATION ACCESS", Modifier.fillMaxWidth()) {
                        consent.ask { runCatching { ctx.startActivity(NotificationHub.accessIntent()) } }
                    }
                }
                feed.isEmpty() -> HudText("NO INCOMING SIGNALS", Modifier.padding(top = 40.dp), color = c.textDim, size = 13.sp)
                else -> LazyColumn(Modifier.weight(1f).pageEdgeFade(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(feed, key = { it.key }) { item ->
                        SignalRow(item, byPackage[item.packageName], onOpen = {
                            NotificationHub.open(ctx, item)
                            onClose()
                        })
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SignalRow(item: FeedItem, app: AppInfo?, onOpen: () -> Unit) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    // Plain holder, written from the layer block; never read during composition.
    val width = remember { floatArrayOf(1f) }
    val shape = Shapes.m
    val ago = remember(item.postTime) {
        DateUtils.getRelativeTimeSpanString(item.postTime, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .graphicsLayer {
                translationX = offset.value
                alpha = 1f - (abs(offset.value) / size.width).coerceIn(0f, 1f)
                width[0] = size.width
            }
            .pointerInput(item.key) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (abs(offset.value) > width[0] * .4f) {
                                offset.animateTo(if (offset.value > 0) width[0] else -width[0], Motion.exit(160))
                                NotificationHub.dismiss(item.key)
                            } else {
                                offset.animateTo(0f, Motion.standard())
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f, Motion.standard()) } },
                ) { change, drag ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + drag) }
                }
            }
            .glassSurface()
            .clickable(onClick = onOpen)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (app != null) AppIconImage(app, 36.dp) else Box(Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HudText((app?.label ?: item.packageName).uppercase(), Modifier.weight(1f), color = c.accent, size = 11.sp)
                    HudText(ago, color = c.textDim, size = 11.sp, spacing = .5.sp)
                }
                if (item.title.isNotEmpty()) BasicText(
                    item.title, Modifier.padding(top = 4.dp),
                    style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (item.text.isNotEmpty()) BasicText(
                    item.text, Modifier.padding(top = 2.dp),
                    style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
