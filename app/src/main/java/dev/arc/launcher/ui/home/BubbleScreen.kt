@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.hudPress
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import dev.arc.launcher.ui.theme.LocalOpenGestures
import dev.arc.launcher.ui.overlay.GestureLauncherLayer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.arc.launcher.ui.theme.Space
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalBadges
import dev.arc.launcher.ui.theme.LocalOpenSignals
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import dev.arc.launcher.ui.theme.LocalOpenStyle
import dev.arc.launcher.ui.theme.LocalOpenWidgets
import dev.arc.launcher.ui.theme.LocalGlass
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hex-spiral cells: (0,0) first, then ring 1 (6 cells), ring 2 (12 cells)... so favourites land
 * in the middle of the cloud. Returned in unit-spacing coordinates.
 */
private fun hexSpiral(count: Int): List<Offset> {
    val dirs = listOf(1 to 0, 1 to -1, 0 to -1, -1 to 0, -1 to 1, 0 to 1)
    val out = ArrayList<Offset>(count)
    fun axial(q: Int, r: Int) = Offset(q + r / 2f, r * sqrt(3f) / 2f)
    if (count > 0) out += axial(0, 0)
    var ring = 1
    while (out.size < count) {
        var q = -ring
        var r = ring // start at direction 4 * ring
        for ((dq, dr) in dirs) {
            repeat(ring) {
                if (out.size < count) out += axial(q, r)
                q += dq; r += dr
            }
        }
        ring++
    }
    return out
}

/** Bubble cloud home: pan the honeycomb, icons swell near the centre and shrink toward the edges. */
@Composable
fun BubbleScreen(vm: MainViewModel) {
    val all by vm.visibleApps.collectAsStateWithLifecycle()
    val favs by vm.favoriteApps.collectAsStateWithLifecycle()
    val ambient by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
    val compact by vm.prefs.compact.flow.collectAsStateWithLifecycle()
    val haptics by vm.prefs.haptics.flow.collectAsStateWithLifecycle()
    val enterTick by vm.homeEnter.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val apps = remember(all, favs) {
        val favKeys = favs.mapTo(HashSet()) { it.key }
        favs + all.filterNot { it.key in favKeys }
    }
    val cells = remember(apps.size) { hexSpiral(apps.size) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val d = density.density
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // The cloud fills exactly the band between the measured header and dock (estimates until
        // the first layout pass reports them), so no space is wasted on any screen or orientation.
        val barTop = WindowInsets.systemBars.getTop(density)
        val barBottom = WindowInsets.systemBars.getBottom(density)
        var headerBottom by remember { mutableFloatStateOf(barTop + 150 * d) }
        var dockTop by remember { mutableFloatStateOf(h - barBottom - 90 * d) }
        val gap = with(density) { Space.m.toPx() }
        val top = headerBottom + gap
        val bottom = (dockTop - gap).coerceAtLeast(top + 160 * d)
        val center = Offset(w / 2f, (top + bottom) / 2f)
        val spacing = (if (compact) 54 else 64) * d
        val iconPx = (if (compact) 46 else 54) * d
        val edge = minOf(w, bottom - top) / 2f - 8 * d // where icons vanish
        val flat = edge * (if (compact) .66f else .58f) // full-size zone
        val extent = (cells.maxOfOrNull { it.getDistance() } ?: 0f) * spacing

        val pan = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
        val reveal = remember { Animatable(0f) }
        // The long bloom plays on first appearance only; returning from an app lands on a settled grid.
        val firstEnter = remember { booleanArrayOf(true) }
        LaunchedEffect(enterTick) {
            pan.snapTo(Offset.Zero)
            if (!firstEnter[0]) {
                reveal.snapTo(1f)
                return@LaunchedEffect
            }
            firstEnter[0] = false
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        }

        fun clamp(o: Offset): Offset {
            val len = o.getDistance()
            val max = (extent - flat * .5f).coerceAtLeast(0f)
            return if (len > max && len > 0f) o * (max / len) else o
        }

        /** Fisheye projection: returns screen position and scale for a cell. */
        fun project(cell: Offset, panNow: Offset): Pair<Offset, Float> {
            val raw = cell * spacing + panNow
            val dist = raw.getDistance()
            if (dist <= flat) return (center + raw) to 1f
            val over = ((dist - flat) / (edge - flat)).coerceIn(0f, 1.2f)
            val scale = (1f - over * over * .75f).coerceAtLeast(0f)
            // Pull outer icons inward so the cloud stays round and dense.
            val pulled = flat + (dist - flat) * (1f - over * .35f)
            return (center + raw * (pulled / dist)) to scale
        }

        val visible by remember(cells, w, h) {
            derivedStateOf {
                val p = pan.value
                cells.indices.filter { (cells[it] * spacing + p).getDistance() < edge * 1.15f }
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(extent) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        scope.launch { pan.stop() }
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        val fromHeader = down.position.y < top - 20 * d
                        var total = Offset.Zero
                        var dragging = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            total += delta
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!dragging && total.getDistance() > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                change.consume()
                                if (!fromHeader) scope.launch(start = CoroutineStart.UNDISPATCHED) { pan.snapTo(clamp(pan.value + delta)) }
                            }
                        }
                        if (!dragging) return@awaitEachGesture
                        if (fromHeader) {
                            if (total.y > 56 * d && abs(total.y) > abs(total.x)) Actions.expandNotifications(context)
                            return@awaitEachGesture
                        }
                        val v = tracker.calculateVelocity()
                        val decay = exponentialDecay<Float>(1.4f)
                        val target = Offset(
                            decay.calculateTargetValue(pan.value.x, v.x),
                            decay.calculateTargetValue(pan.value.y, v.y),
                        )
                        scope.launch {
                            pan.animateTo(clamp(target), spring(0.85f, Spring.StiffnessLow), Offset(v.x, v.y))
                        }
                    }
                }
        ) {
            HudBackground(center, ambient)
            // Long-press empty space, then draw a letter/shape to open its assigned app.
            GestureLauncherLayer({ vm.launch(view, it, null) }, onSetup = LocalOpenGestures.current)
            HexRing(center, flat + spacing * .6f, ambient)

            for (i in visible) {
                val app = apps.getOrNull(i) ?: continue
                val cell = cells[i]
                androidx.compose.runtime.key(app.key) {
                    Bubble(
                        app = app,
                        iconPx = iconPx,
                        place = { project(cell, pan.value) },
                        revealT = {
                            val ring = cell.getDistance()
                            (reveal.value * 6f - ring).coerceIn(0f, 1f)
                        },
                        onClick = { pos ->
                            val r = (iconPx / 2f).toInt()
                            vm.launch(view, app, Rect(pos.x.toInt() - r, pos.y.toInt() - r, pos.x.toInt() + r, pos.y.toInt() + r))
                        },
                        onLongClick = {
                            Haptics.longPress(view, haptics)
                            vm.actionTarget.value = app
                        },
                        currentPos = { project(cell, pan.value).first },
                    )
                }
            }

            BubbleHeader(
                Modifier
                    .align(Alignment.TopCenter)
                    .onGloballyPositioned { headerBottom = it.boundsInParent().bottom },
            )
            StockButton({ vm.overlay.value = Overlay.Exit }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(Space.s))
            BubbleDock(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onGloballyPositioned { dockTop = it.boundsInParent().top },
                onPhone = { Actions.openDialer(context) },
                onMessages = { Actions.openMessages(context) },
                onSearch = { vm.overlay.value = Overlay.Search },
                onFavorites = { scope.launch { pan.animateTo(Offset.Zero, spring(0.8f, Spring.StiffnessMediumLow)) } },
                onSettings = { vm.overlay.value = Overlay.Settings },
            )
            MuseOrbSlot(above = 76.dp, learn = false)
        }
    }
}

@Composable
private fun Bubble(
    app: AppInfo,
    iconPx: Float,
    place: () -> Pair<Offset, Float>,
    revealT: () -> Float,
    onClick: (Offset) -> Unit,
    onLongClick: () -> Unit,
    currentPos: () -> Offset,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val glow by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "glow")
    val sizeDp = with(LocalDensity.current) { iconPx.toDp() }
    Box(
        Modifier
            // The node is sized to the bubble's on-screen size so its touch area matches what is
            // drawn; the icon itself keeps a fixed size (requiredSize) and is shrunk by the layer.
            // Tiny edge bubbles get a zero-size node so they can't steal taps from neighbours.
            .layout { measurable, _ ->
                val (pos, scale) = place()
                val hit = if (scale < 0.35f) 0 else (iconPx * scale).roundToInt()
                val p = measurable.measure(Constraints.fixed(hit, hit))
                layout(p.width, p.height) {
                    p.placeWithLayer((pos.x - hit / 2f).roundToInt(), (pos.y - hit / 2f).roundToInt()) {
                        val t = revealT()
                        val s = scale * (0.4f + 0.6f * t) * (1f + 0.08f * glow)
                        scaleX = s
                        scaleY = s
                        alpha = t * (scale * 1.6f).coerceAtMost(1f)
                    }
                }
            }
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClickLabel = "Open",
                onLongClickLabel = "App options",
                onLongClick = onLongClick,
                onClick = { onClick(currentPos()) },
            )
            .semantics { contentDescription = app.label },
        contentAlignment = Alignment.Center,
    ) {
        AppIconImage(app, sizeDp, Modifier.requiredSize(sizeDp), glow = glow)
    }
}

@Composable
private fun BubbleHeader(modifier: Modifier) {
    // Clears the top-right button row (48dp) without a dead band above the clock.
    Column(modifier.statusBarsPadding().padding(top = Space.titleRow), horizontalAlignment = Alignment.CenterHorizontally) {
        BubbleClock()
    }
}

@Composable
private fun BubbleClock() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    // Lifecycle-aware: re-reads the time on every resume, so it's never stale after sleep.
    val now by rememberMinuteClock()
    val is24 = android.text.format.DateFormat.is24HourFormat(ctx)
    val fmt = remember(is24) { java.text.SimpleDateFormat(if (is24) "HH:mm" else "h:mm", java.util.Locale.getDefault()) }
    val dateFmt = remember { java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()) }
    BasicText(
        fmt.format(java.util.Date(now)),
        Modifier.clickable(interactionSource = null, indication = null) { Actions.openAlarms(ctx) },
        style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 68.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center, letterSpacing = 1.sp),
    )
    BasicText(
        dateFmt.format(java.util.Date(now)),
        Modifier.clickable(interactionSource = null, indication = null) { Actions.openCalendar(ctx) },
        style = TextStyle(fontFamily = Sans, color = c.text.copy(alpha = .8f), fontSize = 14.sp, textAlign = TextAlign.Center),
    )
    TelemetryLine(Modifier.padding(top = 6.dp), color = c.textDim)
}

/** Faint hex outline slowly turning around the centre of the cloud. */
@Composable
private fun HexRing(center: Offset, radius: Float, ambient: Boolean) {
    val c = LocalArc.current
    val time = LocalAmbientTime.current
    val loop = remember(ambient) { derivedPhase(time, 20f, ambient, 0f) }
    androidx.compose.foundation.layout.Spacer(
        // Its own layer, so the turning ring repaints alone; the paths and dash effect are built once per size.
        Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val radii = floatArrayOf(radius, radius * 1.18f)
            val paths = List(2) { Path() }
            val stroke = Stroke(1.dp.toPx())
            val dashed = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx())))
            onDrawBehind {
                val phase = loop.value * 60f
                for (k in 0..1) {
                    val r = radii[k]
                    val hex = paths[k].apply { rewind() }
                    for (i in 0..5) {
                        val a = Math.toRadians((60.0 * i) + (if (k == 0) phase else -phase))
                        val p = center + Offset((r * kotlin.math.cos(a)).toFloat(), (r * kotlin.math.sin(a)).toFloat())
                        if (i == 0) hex.moveTo(p.x, p.y) else hex.lineTo(p.x, p.y)
                    }
                    hex.close()
                    drawPath(hex, c.accent.copy(alpha = if (k == 0) .22f else .1f), style = if (k == 1) dashed else stroke)
                }
            }
        }
    )
}

@Composable
private fun BubbleDock(
    modifier: Modifier,
    onPhone: () -> Unit,
    onMessages: () -> Unit,
    onSearch: () -> Unit,
    onFavorites: () -> Unit,
    onSettings: () -> Unit,
) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val shape = Shapes.pill
    Row(
        modifier
            .navigationBarsPadding()
            .padding(bottom = Space.m)
            .then(if (glass) Modifier.liquidGlass(shape, c) else Modifier)
            .padding(horizontal = Space.m, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        DockButton(Icons.Default.Call, "Phone", onPhone)
        DockButton(Icons.Default.Email, "Messages", onMessages)
        DockButton(Icons.Default.Search, "Search apps", onSearch)
        DockButton(Icons.Default.Star, "Recentre favorites", onFavorites)
        DockButton(Icons.Default.Settings, "Settings", onSettings)
        DockButton(Icons.Default.Info, "Learn and explore") { dev.arc.launcher.ui.learn.LearnNav.open() }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalArc.current
    val painter = rememberVectorPainter(icon)
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .hudPress(source, CircleShape)
            .clickable(interactionSource = source, indication = null) { Haptics.select(view, haptics); onClick() }
            .semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(painter, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.text))
    }
}

/** Always-visible way back to the phone's original launcher. */
@Composable
fun StockButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val shape = Shapes.pill
    val openSignals = LocalOpenSignals.current
    val openStyle = LocalOpenStyle.current
    val openWidgets = LocalOpenWidgets.current
    val unread = LocalBadges.current.values.sum()
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    // Signals sits beside STOCK so both are in the same place on every layout.
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // STYLE is filled with the accent so "how do I change the look?" is always answered at a glance.
        // Each pill keeps its 32dp look inside a 48dp touch target.
        val styleSource = remember { MutableInteractionSource() }
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clickable(interactionSource = styleSource, indication = null, onClickLabel = "Change layout, theme and icons") {
                    Haptics.select(view, haptics)
                    openStyle()
                }
                .semantics { contentDescription = "Style" },
            contentAlignment = Alignment.Center,
        ) {
            HudText(
                "◐ STYLE",
                Modifier
                    .hudPress(styleSource, shape)
                    // Glass pill with an accent wash (the same material as the ⋯ pill), or a plain accent fill.
                    .then(if (glass) Modifier.liquidGlass(shape, c, GlassLevel.Chip, selected = true) else Modifier.background(c.accent.copy(alpha = .22f), shape))
                    .border(1.dp, c.accent, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                color = c.accent,
                size = 11.sp,
                weight = FontWeight.Bold,
            )
        }
        // One hub for the less-frequent actions, with readable labels instead of bare glyphs.
        var hubOpen by remember { mutableStateOf(false) }
        val moreSource = remember { MutableInteractionSource() }
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clickable(interactionSource = moreSource, indication = null, onClickLabel = "More: widgets, signals, stock launcher") {
                    Haptics.select(view, haptics)
                    hubOpen = true
                }
                .semantics { contentDescription = if (unread > 0) "More, $unread unread" else "More" },
            contentAlignment = Alignment.Center,
        ) {
            HudText(
                if (unread > 0) "⋯ $unread" else "⋯",
                Modifier
                    .hudPress(moreSource, shape)
                    .then(if (glass) Modifier.liquidGlass(shape, c, GlassLevel.Chip) else Modifier.border(1.dp, c.textDim, shape))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                color = if (unread > 0) c.accent else c.text,
                size = 11.sp,
                weight = FontWeight.Bold,
            )
            if (hubOpen) {
                Popup(
                    alignment = Alignment.TopEnd,
                    offset = with(LocalDensity.current) { IntOffset(0, 44.dp.roundToPx()) },
                    onDismissRequest = { hubOpen = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    // Grows out of the ⋯ pill's corner.
                    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
                    androidx.compose.animation.AnimatedVisibility(
                        visibleState = shown,
                        enter = scaleIn(Motion.quick(), initialScale = .92f, transformOrigin = TransformOrigin(1f, 0f)) + fadeIn(Motion.fade(Motion.Short)),
                    ) {
                        val menuShape = Shapes.m
                        Column(
                            Modifier
                                .width(232.dp)
                                .then(
                                    // Nothing behind a popup is blurred: an opaque underlay keeps the header text from ghosting through.
                                    if (glass) Modifier.background(c.bg, menuShape).liquidGlass(menuShape, c, GlassLevel.Sheet, backdrop = false)
                                    else Modifier.background(c.bg.copy(alpha = .92f), menuShape).border(1.dp, c.accent.copy(alpha = .6f), menuShape)
                                )
                                .padding(vertical = 6.dp),
                        ) {
                            HubRow("◧  WIDGETS") { hubOpen = false; openWidgets() }
                            HubRow(if (unread > 0) "◈  SIGNALS ($unread)" else "◈  SIGNALS", highlight = unread > 0) { hubOpen = false; openSignals() }
                            HubRow("⏏  STOCK LAUNCHER") { hubOpen = false; onClick() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubRow(label: String, highlight: Boolean = false, onClick: () -> Unit) {
    val c = LocalArc.current
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { Haptics.select(view, haptics); onClick() }
            .semantics { role = Role.Button }
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        HudText(label, color = if (highlight) c.accent else c.text, size = 12.sp)
    }
}
