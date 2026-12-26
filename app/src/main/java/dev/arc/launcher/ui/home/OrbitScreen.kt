@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.LocalOpenGestures
import dev.arc.launcher.ui.overlay.GestureLauncherLayer
import android.content.Intent
import android.graphics.Rect
import android.provider.MediaStore
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.arc.launcher.ArcMode
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.GlassOrb
import dev.arc.launcher.ui.drawGlassOrb
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalMuse
import dev.arc.launcher.ui.theme.LocalOpenMuse
import dev.arc.launcher.ui.muse.museHoldToTalk
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalIdle
import dev.arc.launcher.ui.theme.Space
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SLOTS = 12
private const val TAU = (2 * PI).toFloat()
private const val TOP = (-PI / 2).toFloat()

/**
 * ORBIT: info bar, two gauge arcs, a ring of 12 apps around an analog clock, and a domed dock.
 * The ring turns with the finger and snaps an app to 12 o'clock (the focus slot); turning past a
 * full revolution pages to the next 12 apps.
 */
@Composable
fun OrbitScreen(vm: MainViewModel) {
    val arcApps by vm.arcApps.collectAsStateWithLifecycle()
    val all by vm.visibleApps.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val ambient by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
    val enterTick by vm.homeEnter.collectAsStateWithLifecycle()
    val c = LocalArc.current
    val glass = LocalGlass.current
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // Favourites (or most used when nothing is pinned) lead; everything else follows so paging covers all apps.
    val apps = remember(arcApps, all, mode) {
        val lead = if (mode == ArcMode.Favorites || mode == ArcMode.Recent) arcApps else emptyList()
        val keys = lead.mapTo(HashSet()) { it.key }
        lead + all.filterNot { it.key in keys }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        fun dp(v: Float) = v * density.density
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val insets = WindowInsets.safeDrawing
        val topInset = insets.getTop(density).toFloat()
        val bottomInset = insets.getBottom(density).toFloat()

        // Measured once laid out; defaults keep the first frame sensible.
        var rowBottom by remember { mutableFloatStateOf(0f) }
        var dockTop by remember { mutableFloatStateOf(0f) }

        val iconPx = dp(50f)
        val tagH = dp(30f)
        val gaugeTop = (if (rowBottom > 0f) rowBottom else topInset + dp(140f)) + dp(4f)
        val gaugeH = dp(52f)
        val ringTop = gaugeTop + gaugeH
        // The mic button rises 18dp above the dock.
        val ringBottom = (if (dockTop > 0f) dockTop else h - bottomInset - dp(100f)) - dp(18f) - Space.m.value * density.density
        val availH = (ringBottom - ringTop).coerceAtLeast(dp(180f))
        val radius = minOf(
            0.36f * minOf(w, availH),
            w / 2f - Space.gutter.value * density.density - iconPx / 2f,
            (availH - tagH - dp(8f) - iconPx) / 2f,
        ).coerceAtLeast(dp(64f))
        val used = 2 * radius + iconPx + tagH + dp(8f)
        val cy = ringTop + ((availH - used) / 2f).coerceAtLeast(0f) + tagH + dp(8f) + iconPx / 2f + radius
        val center = Offset(w / 2f, cy)
        val clockR = minOf(radius - iconPx / 2f - dp(18f), radius * 0.62f).coerceAtLeast(dp(34f))

        // Ring rotation (radians). Focus slot k = the app index sitting at 12 o'clock.
        val rotation = remember { Animatable(0f) }
        val step = TAU / SLOTS
        val pageCount = ((apps.size + SLOTS - 1) / SLOTS).coerceAtLeast(1)
        val focusK by remember { derivedStateOf { (-rotation.value / step).roundToInt() } }
        val page = Math.floorMod(Math.floorDiv(focusK, SLOTS), pageCount)
        val focusedApp = apps.getOrNull(page * SLOTS + Math.floorMod(focusK, SLOTS))

        LaunchedEffect(enterTick) { rotation.snapTo(0f) }
        val firstFocus = remember { intArrayOf(Int.MIN_VALUE) }
        LaunchedEffect(focusK) {
            if (firstFocus[0] != Int.MIN_VALUE) Haptics.tick(view, vm.prefs.haptics.value)
            firstFocus[0] = focusK
        }

        fun settle(velocity: Float) = scope.launch {
            val target = exponentialDecay<Float>(frictionMultiplier = 3f).calculateTargetValue(rotation.value, velocity)
            rotation.animateTo((target / step).roundToInt() * step, spring(0.85f, Spring.StiffnessMediumLow), velocity)
        }

        HudBackground(center, ambient)
        // Long-press empty space, then draw a letter/shape to open its assigned app.
        GestureLauncherLayer({ vm.launch(view, it, null) }, onSetup = LocalOpenGestures.current)

        // Ring layer: rings, ticks, apps and the clock. Drags anywhere on the ring band turn it.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(center, radius, clockR) {
                    fun angleOf(p: Offset) = atan2(p.y - center.y, p.x - center.x)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val d0 = (down.position - center).getDistance()
                        if (d0 > radius + iconPx || d0 < clockR * 0.5f) return@awaitEachGesture
                        scope.launch { rotation.stop() }
                        var lastAngle = angleOf(down.position)
                        var value = rotation.value
                        val samples = ArrayDeque<Pair<Long, Float>>().apply { addLast(down.uptimeMillis to value) }
                        var travel = 0f
                        var dragging = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val a = angleOf(change.position)
                            var da = a - lastAngle
                            if (da > PI) da -= TAU
                            if (da < -PI) da += TAU
                            lastAngle = a
                            travel += change.positionChange().getDistance()
                            if (!dragging && travel > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                change.consume()
                                // Close to the centre the finger's angle swings wildly; ignore it there.
                                if ((change.position - center).getDistance() > clockR * 0.5f) value += da
                                samples.addLast(change.uptimeMillis to value)
                                while (samples.size > 2 && change.uptimeMillis - samples.first().first > 100) samples.removeFirst()
                                val v = value
                                scope.launch(start = CoroutineStart.UNDISPATCHED) { rotation.snapTo(v) }
                            }
                        }
                        if (dragging) {
                            val (t0, v0) = samples.first()
                            val (t1, v1) = samples.last()
                            settle(if (t1 > t0) (v1 - v0) / ((t1 - t0) / 1000f) else 0f)
                        }
                    }
                }
        ) {
            OrbitRings(center, radius, iconPx, clockR, rotation, step, ambient)

            Crossfade(page, animationSpec = tween(220), label = "page") { p ->
                Box(Modifier.fillMaxSize()) {
                    for (s in 0 until SLOTS) {
                        val app = apps.getOrNull(p * SLOTS + s) ?: continue
                        key(app.key) {
                            OrbitIcon(
                                app = app,
                                slot = s,
                                center = center,
                                radius = radius,
                                iconPx = iconPx,
                                step = step,
                                rotation = rotation,
                                onClick = { pos ->
                                    val r = (iconPx / 2f).toInt()
                                    vm.launch(view, app, Rect(pos.x.toInt() - r, pos.y.toInt() - r, pos.x.toInt() + r, pos.y.toInt() + r))
                                },
                                onLongClick = {
                                    Haptics.longPress(view, vm.prefs.haptics.value)
                                    vm.actionTarget.value = app
                                },
                            )
                        }
                    }
                }
            }

            AnalogClock(center, clockR, ambient) { Actions.openAlarms(context) }
        }

        // Focus tag: the 12 o'clock app's name, just above the ring.
        val tagTop = cy - radius - iconPx / 2f - dp(8f) - tagH
        Box(
            Modifier
                .offset { IntOffset(0, tagTop.roundToInt()) }
                .fillMaxWidth()
                .height(with(density) { tagH.toDp() }),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                focusedApp?.label.orEmpty(),
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) },
                label = "tag",
            ) { label ->
                if (label.isNotEmpty()) {
                    val shape = RoundedCornerShape(14.dp)
                    HudText(
                        label,
                        Modifier
                            .widthIn(max = 220.dp)
                            .then(if (glass) Modifier.liquidGlass(shape, c) else Modifier.border(1.dp, c.accent.copy(alpha = .6f), shape))
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        color = c.text,
                        size = 12.sp,
                    )
                }
            }
        }

        OrbitGauges(gaugeTop, gaugeH)

        InfoBar(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = Space.gutter, vertical = Space.s)
        )

        StockButton(
            onClick = { vm.overlay.value = Overlay.Exit },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 84.dp, end = Space.gutter)
                .onGloballyPositioned { rowBottom = it.boundsInRoot().bottom },
        )

        OrbitDock(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = Space.gutter, end = Space.gutter, bottom = Space.s)
                .onGloballyPositioned { dockTop = it.boundsInRoot().top },
            onCamera = {
                runCatching {
                    context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            onSearch = { vm.overlay.value = Overlay.Search },
            // Without an AI the mic opens search; with one it's the Muse (see the dock below).
            onMic = { vm.overlay.value = Overlay.Search },
            onApps = {
                vm.setMode(ArcMode.All)
                vm.overlay.value = Overlay.Search
            },
            onSettings = { vm.overlay.value = Overlay.Settings },
        )
    }
}

@Composable
private fun OrbitIcon(
    app: AppInfo,
    slot: Int,
    center: Offset,
    radius: Float,
    iconPx: Float,
    step: Float,
    rotation: Animatable<Float, *>,
    onClick: (Offset) -> Unit,
    onLongClick: () -> Unit,
) {
    val sizeDp = with(LocalDensity.current) { iconPx.toDp() }
    fun pos(): Offset {
        val a = TOP + slot * step + rotation.value
        return center + Offset(radius * cos(a), radius * sin(a))
    }
    Box(
        Modifier
            // Position and focus emphasis are read in layout/draw only: turning never recomposes.
            .layout { measurable, _ ->
                val p = measurable.measure(Constraints.fixed(iconPx.roundToInt(), iconPx.roundToInt()))
                layout(p.width, p.height) {
                    val at = pos()
                    p.placeWithLayer((at.x - iconPx / 2f).roundToInt(), (at.y - iconPx / 2f).roundToInt()) {
                        var off = (TOP + slot * step + rotation.value - TOP) % TAU
                        if (off > PI) off -= TAU
                        if (off < -PI) off += TAU
                        val f = (1f - abs(off) / step).coerceIn(0f, 1f)
                        val s = 1f + 0.14f * f * f * (3f - 2f * f)
                        scaleX = s
                        scaleY = s
                    }
                }
            }
            .semantics { contentDescription = app.label }
            .combinedClickable(onClickLabel = "Open", onLongClickLabel = "App options", onLongClick = onLongClick, onClick = { onClick(pos()) })
    ) {
        AppIconImage(app, sizeDp)
    }
}

/** Track ring, rotating tick ring, inner rings, the 12 o'clock focus halo and a slow dashed ring round the clock. */
@Composable
private fun OrbitRings(
    center: Offset,
    radius: Float,
    iconPx: Float,
    clockR: Float,
    rotation: Animatable<Float, *>,
    step: Float,
    ambient: Boolean,
) {
    val c = LocalArc.current
    val time = LocalAmbientTime.current
    val majorTicks = remember { Path() }
    val minorTicks = remember { Path() }
    // Each part is recorded once (drawWithCache) on its own layer; the parts that turn do so through the layer's
    // rotationZ around the ring centre, so a scroll or the ambient drift never re-records a draw.
    fun Modifier.aboutCenter(angle: () -> Float) = graphicsLayer {
        transformOrigin = TransformOrigin(center.x / size.width, center.y / size.height)
        rotationZ = angle()
    }
    Box(Modifier.fillMaxSize()) {
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawWithCache {
                val outer = radius + iconPx / 2f + 12.dp.toPx()
                val inner = radius - iconPx / 2f - 8.dp.toPx()
                val thin = Stroke(1.dp.toPx())
                val track = c.accent.copy(alpha = .10f)
                val innerColor = c.accent.copy(alpha = .35f)
                val outerColor = c.accent.copy(alpha = .22f)
                onDrawBehind {
                    drawCircle(track, radius, center, style = thin)
                    drawCircle(innerColor, inner, center, style = thin)
                    drawCircle(outerColor, outer, center, style = thin)
                }
            }
        )
        // 72 ticks that turn with the ring; every 6th (one per app slot) is long.
        Spacer(
            Modifier.fillMaxSize().aboutCenter { Math.toDegrees(rotation.value.toDouble()).toFloat() }.drawWithCache {
                val outer = radius + iconPx / 2f + 12.dp.toPx()
                majorTicks.reset()
                minorTicks.reset()
                for (i in 0 until 72) {
                    val a = TOP + i * TAU / 72
                    val major = i % 6 == 0
                    val len = (if (major) 8 else 4).dp.toPx()
                    val dir = Offset(cos(a), sin(a))
                    val from = center + dir * outer
                    val to = center + dir * (outer + len)
                    (if (major) majorTicks else minorTicks).apply {
                        moveTo(from.x, from.y)
                        lineTo(to.x, to.y)
                    }
                }
                val thin = Stroke(1.dp.toPx())
                val majorColor = c.accent.copy(alpha = .6f)
                val minorColor = c.accent.copy(alpha = .25f)
                onDrawBehind {
                    drawPath(majorTicks, majorColor, style = thin)
                    drawPath(minorTicks, minorColor, style = thin)
                }
            }
        )
        // Focus halo at 12 o'clock (above the ticks, as before).
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawWithCache {
                val outer = radius + iconPx / 2f + 12.dp.toPx()
                val focus = center + Offset(0f, -radius)
                val haloFill = c.accent.copy(alpha = .18f)
                val haloRim = c.accent.copy(alpha = .85f)
                val rim = Stroke(1.5.dp.toPx())
                val tip = Offset(center.x, center.y - outer - 2.dp.toPx())
                onDrawBehind {
                    drawCircle(haloFill, iconPx / 2f + 9.dp.toPx(), focus)
                    drawCircle(haloRim, iconPx / 2f + 6.dp.toPx(), focus, style = rim)
                    drawLine(c.accent, tip, tip + Offset(0f, -10.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        )
        // Dashed ring around the clock; drifts only while the shared ambient clock runs.
        Spacer(
            Modifier.fillMaxSize().aboutCenter { if (ambient) (time.value * 6f) % 360f else 0f }.drawWithCache {
                val dashed = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 6.dp.toPx())))
                val color = c.accent.copy(alpha = .45f)
                onDrawBehind { drawCircle(color, clockR + 7.dp.toPx(), center, style = dashed) }
            }
        )
    }
}

/** Analog clock in the ring's centre. The second hand sweeps only while ARC is active. */
@Composable
private fun AnalogClock(center: Offset, r: Float, ambient: Boolean, onClick: () -> Unit) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val time = LocalAmbientTime.current
    val idle = LocalIdle.current
    val minute by rememberMinuteClock()
    val isIdle = idle.value
    val sweep = ambient && !isIdle
    // Motion off but active: step the second hand once a second, only while the screen is started.
    val secondTick = remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ambient, isIdle) {
        if (ambient || isIdle) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                secondTick.longValue = System.currentTimeMillis()
                delay(1000L - secondTick.longValue % 1000L)
            }
        }
    }
    val label = remember(minute) { SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(minute)) }
    val density = LocalDensity.current
    val sizeDp = with(density) { (2 * r).toDp() }
    Box(
        Modifier
            .offset { IntOffset((center.x - r).roundToInt(), (center.y - r).roundToInt()) }
            .size(sizeDp)
            .clip(CircleShape)
            .semantics {
                contentDescription = "Clock, $label. Opens alarms"
                role = Role.Button
            }
            .clickable(onClick = onClick)
    ) {
        // Face and 60 ticks are static: recorded once and replayed under the hands' own small layer.
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawWithCache {
                val o = Offset(size.width / 2f, size.height / 2f)
                val rim = Stroke(1.5.dp.toPx())
                val rimColor = c.accent.copy(alpha = .7f)
                val minuteColor = c.textDim.copy(alpha = .6f)
                val faceOrb = if (glass) GlassOrb(o, r, c, 1f, this.density) else null
                onDrawBehind {
                    if (faceOrb != null) drawGlassOrb(faceOrb) else {
                        drawCircle(c.bg, r, o)
                        drawCircle(rimColor, r, o, style = rim)
                    }
                    for (i in 0 until 60) {
                        val a = TOP + i * TAU / 60
                        val hour = i % 5 == 0
                        val len = (if (hour) 9 else 4).dp.toPx()
                        val dir = Offset(cos(a), sin(a))
                        drawLine(
                            if (hour) c.accent else minuteColor,
                            o + dir * (r - 5.dp.toPx()),
                            o + dir * (r - 5.dp.toPx() - len),
                            strokeWidth = (if (hour) 2f else 1f).dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        )
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val o = Offset(size.width / 2f, size.height / 2f)
            val now = if (sweep) {
                time.value // subscribe to the shared frame clock
                System.currentTimeMillis()
            } else {
                maxOf(minute, secondTick.longValue)
            }
            val cal = Calendar.getInstance().apply { timeInMillis = now }
            val sec = cal.get(Calendar.SECOND) + (if (sweep) cal.get(Calendar.MILLISECOND) / 1000f else 0f)
            val min = cal.get(Calendar.MINUTE) + sec / 60f
            val hr = (cal.get(Calendar.HOUR) + min / 60f)
            hand(o, TOP + hr / 12f * TAU, r * 0.5f, 4.dp.toPx(), c.text)
            hand(o, TOP + min / 60f * TAU, r * 0.74f, 3.dp.toPx(), c.text)
            hand(o, TOP + sec / 60f * TAU, r * 0.82f, 1.2.dp.toPx(), c.accent, tail = r * 0.16f)
            drawCircle(c.accent, 4.dp.toPx(), o)
            drawCircle(c.bg, 1.8.dp.toPx(), o)
        }
    }
}

private fun DrawScope.hand(o: Offset, angle: Float, length: Float, width: Float, color: Color, tail: Float = 0f) {
    val dir = Offset(cos(angle), sin(angle))
    drawLine(color, o - dir * tail, o + dir * length, width, StrokeCap.Round)
}

/** Day + city, big time with a temperature slot, and the date. Swipe down here for notifications. */
@Composable
private fun InfoBar(modifier: Modifier) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val now by rememberMinuteClock()
    val is24 = android.text.format.DateFormat.is24HourFormat(ctx)
    val day = remember(now) { SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(now)) }
    val time = remember(now, is24) { SimpleDateFormat(if (is24) "HH:mm" else "hh:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(now)).uppercase() }
    val year = remember(now) { SimpleDateFormat("yyyy", Locale.getDefault()).format(Date(now)) }
    val city = remember { TimeZone.getDefault().id.substringAfterLast('/').replace('_', ' ') }
    var drag = 0f
    Row(
        modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = { if (drag > 56.dp.toPx()) Actions.expandNotifications(ctx) },
                    onVerticalDrag = { change, dy -> change.consume(); drag += dy },
                )
            },
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(top = Space.xs)) {
            HudText(day.uppercase(), color = c.accent, size = 12.sp)
            HudText(city.uppercase(), Modifier.padding(top = 2.dp), color = c.textDim, size = 10.sp)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(
                time,
                Modifier.clickable(interactionSource = null, indication = null) { Actions.openAlarms(ctx) },
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 40.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp, shadow = textHalo()),
            )
            HudText("—°", color = c.textDim, size = 11.sp)
        }
        Column(Modifier.weight(1f).padding(top = Space.xs), horizontalAlignment = Alignment.End) {
            HudText(
                date,
                Modifier.clickable(interactionSource = null, indication = null) { Actions.openCalendar(ctx) },
                color = c.accent,
                size = 12.sp,
            )
            HudText(year, Modifier.padding(top = 2.dp), color = c.textDim, size = 10.sp)
        }
    }
}

/** Two shallow gauge arcs, left = battery, right = storage, with labels below their outer ends. */
@Composable
private fun OrbitGauges(top: Float, height: Float) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val battery by rememberBattery()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tele by androidx.compose.runtime.produceState<Telemetry?>(null, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = runCatching { readTelemetry(ctx) }.getOrNull() ?: value
                delay(30_000L)
            }
        }
    }
    val density = LocalDensity.current
    val pwr = battery.first
    val sto = tele?.storagePct ?: -1
    Box(
        Modifier
            .offset { IntOffset(0, top.roundToInt()) }
            .fillMaxWidth()
            .height(with(density) { height.toDp() })
            .semantics { contentDescription = "Battery ${if (pwr < 0) "unknown" else "$pwr percent"}, storage ${if (sto < 0) "unknown" else "$sto percent used"}" }
    ) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val w = size.width
                val bigR = w * 1.6f
                val cx = w / 2f
                val cyBig = 6.dp.toPx() + bigR
                fun angleAt(x: Float) = 360f - Math.toDegrees(acos(((x - cx) / bigR).toDouble())).toFloat()
                val box = Size(2 * bigR, 2 * bigR)
                val tl = Offset(cx - bigR, cyBig - bigR)
                fun gauge(x1: Float, x2: Float, pct: Int, fromStart: Boolean) {
                    val a1 = angleAt(x1)
                    val a2 = angleAt(x2)
                    val sweep = a2 - a1
                    drawArc(c.accent.copy(alpha = .15f), a1, sweep, false, tl, box, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                    if (pct <= 0) return
                    val fill = sweep * (pct / 100f)
                    val start = if (fromStart) a1 else a2 - fill
                    drawArc(c.accent.copy(alpha = .18f), start, fill, false, tl, box, style = Stroke(10.dp.toPx(), cap = StrokeCap.Round))
                    drawArc(c.accent, start, fill, false, tl, box, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                }
                val edge = 28.dp.toPx()
                val gap = 36.dp.toPx()
                gauge(edge, cx - gap, pwr, fromStart = true)
                gauge(cx + gap, w - edge, sto, fromStart = false)
                // Small centre marker between the two gauges.
                drawCircle(c.accent.copy(alpha = .7f), 2.5.dp.toPx(), Offset(cx, cyBig - bigR))
            }
        )
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = Space.gutter),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            HudText(if (pwr < 0) "PWR --" else "PWR $pwr%", color = c.text, size = 10.sp)
            HudText(
                if (tele == null) "STO --" else "STO %d%% · RAM %.1fG".format(sto, tele!!.ramUsedG),
                color = c.text,
                size = 10.sp,
            )
        }
    }
}

/** Domed glass dock: camera, search, a raised mic, all apps, settings, learn. */
@Composable
private fun OrbitDock(
    modifier: Modifier,
    onCamera: () -> Unit,
    onSearch: () -> Unit,
    onMic: () -> Unit,
    onApps: () -> Unit,
    onSettings: () -> Unit,
) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val shape = RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomStartPercent = 22, bottomEndPercent = 22)
    BoxWithConstraints(modifier.widthIn(max = 400.dp).fillMaxWidth().height(72.dp)) {
        // Room for three 48 dp targets each side of the mic: split into equal halves so the mic sits dead centre.
        // On narrower phones all six share the width evenly (the mic drifts a little left rather than squeezing targets).
        val halves = maxWidth - Space.m * 2 >= 48.dp * 6 + 62.dp
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (glass) Modifier.liquidGlass(shape, c)
                    else Modifier.background(c.surface, shape).border(1.dp, c.accent.copy(alpha = .5f), shape)
                )
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = Space.m),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(if (halves) Modifier.weight(1f) else Modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                DockGlyph("Camera", onCamera) { col -> camera(col) }
                DockIcon("Search", Icons.Default.Search, onSearch)
            }
            // Raised accent mic in the centre of the dome.
            Box(
                Modifier
                    .offset(y = (-18).dp)
                    .size(62.dp)
                    .background(c.accent, CircleShape)
                    .border(2.dp, c.bg.copy(alpha = .6f), CircleShape)
                    .semantics {
                        contentDescription = "Voice"
                        role = Role.Button
                    }
                    .then(
                        LocalMuse.current?.let { muse ->
                            val open = LocalOpenMuse.current
                            Modifier.museHoldToTalk(muse, onOpen = open, onTap = open)
                        } ?: Modifier.clickable(onClick = onMic)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(24.dp)) { mic(c.bg) }
            }
            Row(if (halves) Modifier.weight(1f) else Modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                DockGlyph("All apps", onApps) { col -> grid(col) }
                DockIcon("Settings", Icons.Default.Settings, onSettings)
                DockIcon("Learn and explore", Icons.Default.Info) { dev.arc.launcher.ui.learn.LearnNav.open() }
            }
        }
    }
}

@Composable
private fun DockIcon(label: String, icon: ImageVector, onClick: () -> Unit) {
    val c = LocalArc.current
    val painter = rememberVectorPainter(icon)
    Box(
        Modifier
            .size(48.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(painter, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.text))
    }
}

@Composable
private fun DockGlyph(label: String, onClick: () -> Unit, glyph: DrawScope.(Color) -> Unit) {
    val c = LocalArc.current
    Box(
        Modifier
            .size(48.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) { glyph(c.text) }
    }
}

private fun DrawScope.camera(col: Color) {
    val w = size.width
    val s = 1.8.dp.toPx()
    drawRoundRect(
        col, topLeft = Offset(w * .08f, w * .28f), size = Size(w * .84f, w * .6f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * .12f), style = Stroke(s),
    )
    drawLine(col, Offset(w * .34f, w * .28f), Offset(w * .42f, w * .16f), s, StrokeCap.Round)
    drawLine(col, Offset(w * .42f, w * .16f), Offset(w * .58f, w * .16f), s, StrokeCap.Round)
    drawLine(col, Offset(w * .58f, w * .16f), Offset(w * .66f, w * .28f), s, StrokeCap.Round)
    drawCircle(col, w * .17f, Offset(w * .5f, w * .58f), style = Stroke(s))
}

private fun DrawScope.mic(col: Color) {
    val w = size.width
    val s = 2.dp.toPx()
    drawRoundRect(
        col, topLeft = Offset(w * .36f, w * .04f), size = Size(w * .28f, w * .52f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * .14f),
    )
    drawArc(col, 0f, 180f, false, Offset(w * .2f, w * .2f), Size(w * .6f, w * .5f), style = Stroke(s, cap = StrokeCap.Round))
    drawLine(col, Offset(w * .5f, w * .7f), Offset(w * .5f, w * .9f), s, StrokeCap.Round)
    drawLine(col, Offset(w * .34f, w * .92f), Offset(w * .66f, w * .92f), s, StrokeCap.Round)
}

private fun DrawScope.grid(col: Color) {
    val w = size.width
    for (i in 0..2) for (j in 0..2) drawCircle(col, w * .085f, Offset(w * (.2f + .3f * i), w * (.2f + .3f * j)))
}
