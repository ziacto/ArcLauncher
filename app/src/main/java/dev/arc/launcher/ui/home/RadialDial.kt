package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.voice.WakeArmedDot
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.theme.LocalOpenAi
import dev.arc.launcher.ui.fx.Haptics
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.ui.muse.MuseFace
import dev.arc.launcher.ui.theme.LocalMuse
import dev.arc.launcher.ui.theme.LocalOpenMuse
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.HudText
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.unit.DpSize
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.currentSkin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.GlassOrb
import dev.arc.launcher.ui.drawGlassOrb
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.phase
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val NONE = -3
private const val TAB = -2
private const val CORE = -1
private const val WEDGES = 6
private const val WEDGE_START = -84f
private const val WEDGE_STEP = 28f
private const val FAN_START = WEDGE_START
private const val FAN_END = WEDGE_START + WEDGES * WEDGE_STEP
/** Unfold stagger between neighbouring wedges, as a fraction of the expand animation. */
private const val STAGGER = .08f

/**
 * Left-edge control dial: search core, six wedges (favorites, recent, all apps, contacts — hold for the dialer —,
 * settings, learn)
 * and a ▶ tab that folds the wedges away. Pressing the core and sliding onto a wedge picks it on
 * release (a marking menu), so every wedge is one continuous thumb motion.
 */
@Composable
fun RadialDial(
    geo: ArcGeometry,
    ambient: Boolean,
    active: Int,
    haptics: Boolean,
    onCore: () -> Unit,
    onWedge: (Int) -> Unit,
    /** Holding a wedge still for a long-press: true when that wedge has a hold action (the phone wedge: the dialer). */
    onWedgeHold: (Int) -> Boolean = { false },
) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val view = LocalView.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    val expand = animateFloatAsState(if (expanded) 1f else 0f, spring(0.72f, 260f), label = "dial")
    val icons = listOf(Icons.Default.Star, Icons.Default.Refresh, Icons.Default.Menu, Icons.Default.Call, Icons.Default.Settings, Icons.Default.Info)
        .map { rememberVectorPainter(it) }
    val search = rememberVectorPainter(Icons.Default.Search)
    var pressed by remember { mutableIntStateOf(NONE) }
    // Wedge name hints: for ~2s each time the dial unfolds during the first days of use, and while a wedge is held
    // (or the thumb slides out of the core as a marking menu).
    val hintScope = rememberCoroutineScope()
    var heldHints by remember { mutableStateOf(false) }
    var unfoldHints by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val newUser = remember { DialHints.isNewUser(ctx) }
    LaunchedEffect(expanded) {
        if (expanded && newUser) {
            unfoldHints = true
            delay(HINT_MS)
            unfoldHints = false
        }
    }
    // The core is the AI: tap = search, hold still ~350ms = talk to the Muse (when an AI is set up).
    val muse = LocalMuse.current
    val museState = rememberUpdatedState(muse)
    // Without an AI, holding the core opens the AI setup instead of doing nothing.
    val openAiSetup = rememberUpdatedState(LocalOpenAi.current)
    val openMuse = rememberUpdatedState(LocalOpenMuse.current)
    val askMic = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { }

    // Shared ambient clock: freezes (and requests no frames) when idle or with motion off.
    val time = LocalAmbientTime.current

    /** Target under a screen point; tested in the right-handed frame so a left-handed dial hits the same wedges. */
    fun hit(screen: Offset): Int {
        val p = geo.logical(screen)
        val d = p - geo.dialCenter
        val dist = d.getDistance()
        if (dist <= geo.dialCore + geo.dp(8f)) return CORE
        if (p.x < geo.dialCenter.x - geo.dialCore && abs(d.y) < geo.dp(24f)) return TAB
        if (expanded && dist in geo.dialInner..(geo.dialOuter + geo.dp(8f))) return wedgeAt(d)
        return NONE
    }

    val density = LocalDensity.current
    val skin = currentSkin()
    // Angular skins (HUD, terminal, retro) chamfer the wedge ends; the soft skins round them.
    val chamfer = skin.kind == SkinKind.HUD || skin.kind == SkinKind.TERMINAL || skin.kind == SkinKind.RETRO
    val glassOn = glass && skin.glass
    // Paths are built inside drawWithCache (once per geometry / expand / press / theme change) and reused across frames.
    val wedgePaths = remember { List(WEDGES) { Path() } }
    val tabPath = remember { Path() }
    val chevronPath = remember { Path() }
    // The dial draws into its own bounded box (not a full-screen layer), cached as a texture, so scrolling the arc
    // only composites it instead of re-rasterising its gradients every frame.
    val box = dialBox(geo)
    val boxSize = with(density) { DpSize(box.width.toDp(), box.height.toDp()) }
    val boxOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt())

    // The only per-frame part: the gentle ambient pulse around the core, on its own small layer under the dial.
    if (ambient) {
        Spacer(
            Modifier.offset { boxOffset }.size(boxSize).graphicsLayer().drawBehind {
                val center = geo.screen(geo.dialCenter) - box.topLeft
                val p = time.phase(2.4f)
                drawCircle(c.accent.copy(alpha = .32f * (1f - p)), geo.dialCore + 10.dp.toPx() * p, center, style = Stroke(1.2.dp.toPx()))
            }
        )
    }

    Spacer(
        Modifier.offset { boxOffset }.size(boxSize).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            // Everything here depends only on geometry, the expand animation, press/active state and the theme: the
            // cache is rebuilt when one of those changes and replayed otherwise (no Path/Brush/ColorFilter per frame).
            val e = expand.value
            val hot = pressed
            val center = geo.dialCenter
            val r1 = geo.dialInner
            val rOuter = geo.dialOuter
            // One constant gap (parallel-sided, the same width at every radius) between neighbouring wedges.
            val gap = geo.dp(if (geo.style.dialCompact) 3.5f else 4f)
            val corner = geo.dp(if (geo.style.dialCompact) 2.5f else 3f)
            val mirror = if (geo.mirrored) Matrix().apply { scale(-1f, 1f); translate(-geo.width, 0f) } else null
            fun Path.toScreen() { mirror?.let { transform(it) } }

            // Concentric guide ring just outside the wedges, spanning exactly the fan.
            val ringR = rOuter + 7.dp.toPx()
            val ringStroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
            val ringStart = if (geo.mirrored) 180f - FAN_END else FAN_START
            val ringTopLeft = geo.screen(center) - Offset(ringR, ringR)
            // Two-tone: the guide ring and core ring flow accent (top) -> secondary (bottom); one colour when they match.
            val ringColor = Brush.verticalGradient(
                listOf(c.accent.copy(alpha = .38f * e), c.secondary.copy(alpha = .38f * e)),
                startY = ringTopLeft.y, endY = ringTopLeft.y + 2 * ringR,
            )
            val ringSize = Size(2 * ringR, 2 * ringR)

            // Collapse tab: a short glass pill tucked under the core's leading side, with the chevron in it.
            val core = geo.dialCore
            val tabH = geo.dp(22f)
            val tabLeft = geo.contentLeft + geo.dp(4f)
            tabPath.reset()
            tabPath.addRoundRect(
                RoundRect(Rect(tabLeft, center.y - tabH / 2f, center.x, center.y + tabH / 2f), CornerRadius(tabH / 2f))
            )
            tabPath.toScreen()
            val dir = 1f - 2f * e // ▶ collapsed, ◀ expanded
            val chev = Offset(tabLeft + geo.dp(12f), center.y)
            chevronPath.reset()
            chevronPath.moveTo(chev.x - 3.dp.toPx() * dir, chev.y - 5.5.dp.toPx())
            chevronPath.lineTo(chev.x + 3.dp.toPx() * dir, chev.y)
            chevronPath.lineTo(chev.x - 3.dp.toPx() * dir, chev.y + 5.5.dp.toPx())
            chevronPath.toScreen()
            val tabHot = hot == TAB

            val onAccentTint = ColorFilter.tint(skin.onAccent)
            val accentTint = ColorFilter.tint(c.accent)
            val textTint = ColorFilter.tint(c.text)
            val iconPx = if (geo.style.dialCompact) 18.dp.toPx() else 20.dp.toPx()
            // Light source top-left of the dial, in screen space (the same light as every glass panel).
            val screenC = geo.screen(center)
            val lightFrom = screenC - Offset(rOuter, rOuter)
            val lightTo = screenC + Offset(rOuter, rOuter)
            // AMOLED: black glass with a crisp, evenly lit accent rim and almost no white sheen.
            val amoled = c.mode == PaletteMode.Amoled
            val rimBrush = if (amoled) Brush.linearGradient(
                listOf(c.accent.copy(alpha = .55f), c.secondary.copy(alpha = .40f)),
                start = lightFrom, end = lightTo,
            ) else Brush.linearGradient(
                0f to Color.White.copy(alpha = .50f),
                .35f to Color.White.copy(alpha = .14f),
                .65f to c.accent.copy(alpha = .22f),
                1f to Color.Black.copy(alpha = .38f),
                start = lightFrom, end = lightTo,
            )
            val sheenK = if (amoled) .25f else 1f
            val sheen = Brush.verticalGradient(
                0f to Color.White.copy(alpha = .11f * sheenK),
                .5f to Color.White.copy(alpha = .03f * sheenK),
                1f to Color.Transparent,
                startY = screenC.y - rOuter, endY = screenC.y + rOuter,
            )
            val thin = Stroke(1.dp.toPx())
            val selStroke = Stroke(1.5.dp.toPx())
            val wedges = ArrayList<WedgeDraw>(WEDGES)
            for (k in 0 until WEDGES) {
                // Staggered unfold; every wedge reaches full size at e = 1.
                val ek = (e * (1f + STAGGER * (WEDGES - 1)) - k * STAGGER).coerceIn(0f, 1f)
                if (ek <= 0.01f) continue
                val r2 = r1 + (rOuter - r1) * ek
                val a0 = FAN_START + k * WEDGE_STEP
                wedgePaths[k].apply {
                    buildWedge(this, center, r1, r2, a0, a0 + WEDGE_STEP, gap, corner.coerceAtMost((r2 - r1) / 3f), chamfer)
                    toScreen()
                }
                val selected = k == active
                val pressedK = k == hot
                val base = if (glassOn) c.bg.copy(alpha = (if (amoled) .9f else .58f) * ek) else c.bg.copy(alpha = ek)
                val mid = Math.toRadians((a0 + WEDGE_STEP / 2f).toDouble())
                val mr = (r1 + r2) / 2f + 1.dp.toPx()
                val midDir = Offset(cos(mid).toFloat(), sin(mid).toFloat())
                // The selected wedge fills accent at its inner edge -> secondary at its outer edge.
                fun radial(alpha: Float): Brush = Brush.linearGradient(
                    listOf(c.accent.copy(alpha = alpha), c.secondary.copy(alpha = alpha)),
                    start = geo.screen(center + midDir * r1), end = geo.screen(center + midDir * r2),
                )
                val wash: Brush = when {
                    selected -> radial((if (pressedK) 1f else .9f) * ek)
                    pressedK -> SolidColor(c.accent.copy(alpha = .30f * ek))
                    else -> SolidColor(c.accent.copy(alpha = .07f * ek))
                }
                wedges += WedgeDraw(
                    path = wedgePaths[k],
                    alpha = ek,
                    base = base,
                    wash = wash,
                    rim = if (selected || pressedK) radial(ek) else null,
                    icon = icons[k],
                    iconAt = geo.screen(center + Offset((mr * cos(mid)).toFloat(), (mr * sin(mid)).toFloat())),
                    iconTint = when {
                        selected -> onAccentTint
                        pressedK -> accentTint
                        else -> textTint
                    },
                )
            }

            val coreBg = c.bg.copy(alpha = if (glassOn) .62f else 1f)
            val coreHot = c.accent.copy(alpha = if (hot == CORE) .30f else .08f)
            val coreRing = Stroke(1.2.dp.toPx())
            val coreRingBrush = Brush.verticalGradient(
                listOf(c.accent.copy(alpha = .9f), c.secondary.copy(alpha = .9f)),
                startY = screenC.y - core, endY = screenC.y + core,
            )
            val showSearch = museState.value == null
            val searchPx = 22.dp.toPx()
            val coreOrb = if (glassOn) GlassOrb(screenC, core, c, 1f, this.density) else null
            onDrawBehind {
                translate(-box.left, -box.top) {
                    if (e > 0.01f) drawArc(ringColor, ringStart, FAN_END - FAN_START, false, ringTopLeft, ringSize, style = ringStroke)
                    // Tab pill under the core.
                    drawPath(tabPath, coreBg)
                    drawPath(tabPath, c.accent.copy(alpha = if (tabHot) .30f else .10f))
                    if (glassOn) drawPath(tabPath, rimBrush, style = thin) else drawPath(tabPath, c.accent.copy(alpha = .5f), style = thin)
                    drawPath(chevronPath, c.accent, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    for (w in wedges) {
                        drawPath(w.path, w.base)
                        drawPath(w.path, w.wash)
                        if (glassOn) drawPath(w.path, sheen, alpha = w.alpha)
                        when {
                            w.rim != null -> drawPath(w.path, w.rim, style = selStroke)
                            glassOn -> drawPath(w.path, rimBrush, alpha = w.alpha, style = thin)
                            else -> drawPath(w.path, c.accent.copy(alpha = .5f * w.alpha), style = thin)
                        }
                    }
                    for (w in wedges) drawIcon(w.icon, w.iconAt, iconPx, w.iconTint, w.alpha)
                    // Centre: one glass orb and one thin accent ring.
                    drawCircle(coreBg, core, screenC)
                    drawCircle(coreHot, core, screenC)
                    if (coreOrb != null) drawGlassOrb(coreOrb, rim = false)
                    drawCircle(coreRingBrush, core - coreRing.width / 2f, screenC, style = coreRing)
                    if (showSearch) drawIcon(search, screenC, searchPx, textTint, 1f)
                }
            }
        }
    )

    val boxTop = geo.dialCenter.y - geo.dialOuter - geo.dp(12f)
    val boxWidth = geo.dialCenter.x - geo.contentLeft + geo.dialOuter + geo.dp(12f)
    // Left-handed, the touch box hugs the right edge instead (its left side is the mirrored far edge).
    val boxLeft = if (geo.mirrored) geo.mx(geo.contentLeft) - boxWidth else geo.contentLeft
    val onWedgeState = rememberUpdatedState(onWedge)
    val onWedgeHoldState = rememberUpdatedState(onWedgeHold)
    val onCoreState = rememberUpdatedState(onCore)
    val hapticsState = rememberUpdatedState(haptics)
    Box(
        Modifier
            .offset { IntOffset(boxLeft.roundToInt(), boxTop.roundToInt()) }
            .size(
                with(density) { boxWidth.toDp() },
                with(density) { (2 * (geo.dialOuter + geo.dp(12f))).toDp() },
            )
            .pointerInput(geo) {
                val origin = Offset(boxLeft, boxTop)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val first = hit(down.position + origin)
                    if (first == NONE) return@awaitEachGesture
                    down.consume()
                    pressed = first
                    // Holding a wedge (or the tab) still for a moment names every wedge until the finger lifts.
                    val holdHint = if (first != CORE) hintScope.launch { delay(HINT_HOLD_MS); heldHints = true } else null
                    // A wedge held still past the long-press timeout runs its hold action instead of its tap.
                    var held = false
                    val longPressMs = viewConfiguration.longPressTimeoutMillis
                    val holdJob = if (first in 0 until WEDGES) hintScope.launch {
                        delay(longPressMs)
                        if (pressed == first && onWedgeHoldState.value(first)) {
                            held = true
                            pressed = NONE
                            heldHints = false
                        }
                    } else null
                    val m = museState.value
                    if (first == CORE) {
                        // Decide between tap, marking-menu slide and hold-to-talk.
                        val outcome = withTimeoutOrNull(HOLD_TO_TALK_MS) {
                            while (true) {
                                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull RELEASED
                                if (!ch.pressed) return@withTimeoutOrNull RELEASED
                                if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull MOVED
                            }
                            @Suppress("UNREACHABLE_CODE") RELEASED
                        }
                        when (outcome) {
                            null -> {
                                if (m == null) {
                                    Haptics.gestureStart(view, hapticsState.value)
                                    android.widget.Toast.makeText(view.context, "Set up your AI to talk to the $MUSE_NAME", android.widget.Toast.LENGTH_SHORT).show()
                                    openAiSetup.value()
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        ch.consume()
                                        if (!ch.pressed) break
                                    }
                                    pressed = NONE
                                    return@awaitEachGesture
                                }
                                // Held still: voice. Listen until the finger lifts.
                                Haptics.gestureStart(view, hapticsState.value)
                                openMuse.value()
                                if (m.hasMicPermission()) {
                                    m.startListening()
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        ch.consume()
                                        if (!ch.pressed) break
                                    }
                                    m.stopListening()
                                } else {
                                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                                }
                                pressed = NONE
                                return@awaitEachGesture
                            }
                            RELEASED -> {
                                pressed = NONE
                                Haptics.select(view, hapticsState.value)
                                onCoreState.value()
                                return@awaitEachGesture
                            }
                            else -> Unit // moved: continue as the marking menu below
                        }
                    }
                    var target = first
                    var slid = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        val p = change.position + origin
                        if (first == CORE) {
                            // Marking menu: once the thumb leaves the core, the wedge under it is armed.
                            val d = geo.logical(p) - geo.dialCenter
                            if (d.getDistance() > geo.dialCore + geo.dp(10f)) {
                                if (!slid) {
                                    slid = true
                                    heldHints = true
                                    if (!expanded) expanded = true
                                }
                                val k = wedgeAt(d)
                                if (k != target) {
                                    target = k
                                    pressed = k
                                    if (k in 0 until WEDGES) Haptics.tick(view, hapticsState.value)
                                }
                            } else if (slid && target != CORE) {
                                target = CORE
                                pressed = CORE
                            }
                        } else if (held) {
                            continue
                        } else if (hit(p) != first) {
                            target = NONE
                            pressed = NONE
                        }
                    }
                    pressed = NONE
                    holdHint?.cancel()
                    holdJob?.cancel()
                    heldHints = false
                    if (held) return@awaitEachGesture
                    when (target) {
                        NONE -> Unit
                        TAB -> {
                            Haptics.select(view, hapticsState.value)
                            expanded = !expanded
                        }
                        // Sliding out and back cancels; a plain tap on the core is search.
                        CORE -> if (!slid) {
                            Haptics.select(view, hapticsState.value)
                            onCoreState.value()
                        }
                        else -> {
                            Haptics.select(view, hapticsState.value)
                            onWedgeState.value(target)
                        }
                    }
                }
            }
    )

    if (muse != null) {
        val ui by muse.ui.collectAsStateWithLifecycle()
        val coreDp = with(density) { (geo.dialCore * 2f).toDp() }
        val faceAt = geo.screen(geo.dialCenter)
        MuseFace(
            ui.phase, { muse.level.floatValue },
            Modifier.offset { IntOffset((faceAt.x - geo.dialCore).roundToInt(), (faceAt.y - geo.dialCore).roundToInt()) },
            size = coreDp,
            // The dial frames the face itself (glass orb + one accent ring), so the face drops its own halo.
            halo = false,
        )
        // Lit while "Hey Muse" is armed; static, no frames.
        WakeArmedDot(Modifier.offset { IntOffset((faceAt.x + geo.dialCore * 0.55f).roundToInt(), (faceAt.y - geo.dialCore * 0.95f).roundToInt()) })
    }

    val hintAlpha by animateFloatAsState(if ((heldHints || unfoldHints) && expanded) 1f else 0f, Motion.fade(Motion.Short), label = "dialHints")
    if (hintAlpha > 0f) {
        val hintR = geo.dialOuter + geo.dp(14f)
        for (k in 0 until WEDGES) {
            val mid = Math.toRadians((WEDGE_START + k * WEDGE_STEP + WEDGE_STEP / 2f).toDouble())
            val at = geo.screen(geo.dialCenter + Offset((hintR * cos(mid)).toFloat(), (hintR * sin(mid)).toFloat()))
            Box(
                Modifier
                    .layout { m, cons ->
                        val p = m.measure(cons.copy(minWidth = 0, minHeight = 0))
                        layout(p.width, p.height) {
                            // Leading edge at the wedge's outer side (trailing edge when left-handed), centred vertically.
                            val x = if (geo.mirrored) at.x - p.width else at.x
                            p.place(x.roundToInt(), (at.y - p.height / 2f).roundToInt())
                        }
                    }
                    .graphicsLayer { alpha = hintAlpha }
                    .clearAndSetSemantics { }
                    .background(c.bg.copy(alpha = .88f), Shapes.xs)
                    .border(1.dp, c.accent.copy(alpha = .45f), Shapes.xs)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                HudText(WEDGE_HINTS[k], color = if (k == active) c.accent else c.text, size = 10.sp, spacing = 1.sp)
            }
        }
    }

    // TalkBack can't see canvas wedges, so expose each target as an invisible button in reading order.
    val a11yTarget = geo.dp(48f)
    // Takes right-handed centres; mirrored onto the screen here.
    fun a11yBox(center: Offset, label: String, onHold: (() -> Unit)? = null, onClick: () -> Unit) = Modifier
        .offset { geo.screen(center).let { IntOffset((it.x - a11yTarget / 2f).roundToInt(), (it.y - a11yTarget / 2f).roundToInt()) } }
        .size(with(density) { a11yTarget.toDp() })
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick(label = label) { onClick(); true }
            if (onHold != null) onLongClick(label = WEDGE_HOLD_LABELS[label]) { onHold(); true }
        }
    Box(a11yBox(geo.dialCenter, if (muse != null) "Search apps. Hold to talk to $MUSE_NAME" else "Search apps") { onCoreState.value() })
    if (expanded) {
        for (k in 0 until WEDGES) {
            val mid = Math.toRadians((WEDGE_START + k * WEDGE_STEP + WEDGE_STEP / 2f).toDouble())
            val mr = (geo.dialInner + geo.dialOuter) / 2f
            val pos = geo.dialCenter + Offset((mr * cos(mid)).toFloat(), (mr * sin(mid)).toFloat())
            val hold = if (WEDGE_HOLD_LABELS.containsKey(WEDGE_LABELS[k])) ({ onWedgeHoldState.value(k); Unit }) else null
            Box(a11yBox(pos, WEDGE_LABELS[k], onHold = hold) { onWedgeState.value(k) })
        }
    }
    Box(
        a11yBox(Offset(geo.contentLeft + geo.dp(12f), geo.dialCenter.y), if (expanded) "Collapse dial" else "Expand dial") {
            expanded = !expanded
        }
    )
}

private const val HOLD_TO_TALK_MS = 350L
private const val RELEASED = 1
private const val MOVED = 2

private val WEDGE_HINTS = listOf("FAVORITES", "RECENT", "ALL APPS", "CONTACTS", "SETTINGS", "LEARN")
private const val HINT_MS = 2000L
private const val HINT_HOLD_MS = 400L

/** Remembers when the dial was first shown, so the unfold hints only play during the first [DAYS] days. */
internal object DialHints {
    private const val DAYS = 3
    private const val KEY = "dial_first_seen"

    fun isNewUser(ctx: android.content.Context, now: Long = System.currentTimeMillis()): Boolean {
        val sp = ctx.getSharedPreferences("dial_hints", android.content.Context.MODE_PRIVATE)
        val first = sp.getLong(KEY, 0L).takeIf { it > 0L } ?: now.also { sp.edit().putLong(KEY, it).apply() }
        return now - first < DAYS * 24L * 60 * 60 * 1000
    }
}

private val WEDGE_LABELS = listOf("Favorites", "Recent apps", "All apps", "Contacts (hold for dialer)", "Launcher settings", "Learn and explore")

/** TalkBack long-press actions on wedges that have one (by wedge label). */
private val WEDGE_HOLD_LABELS = mapOf("Contacts (hold for dialer)" to "Open dialer")

/** Wedge index for a direction from the dial centre, or NONE outside the fan. */
private fun wedgeAt(d: Offset): Int {
    val angle = Math.toDegrees(atan2(d.y, d.x).toDouble()).toFloat()
    val k = ((angle - WEDGE_START) / WEDGE_STEP).toInt()
    return if (angle >= WEDGE_START && k in 0 until WEDGES) k else NONE
}

/** One wedge's cached draw data: its on-screen path plus the colours / icon filter resolved for the current state. */
private class WedgeDraw(
    val path: Path,
    val alpha: Float,
    val base: Color,
    val wash: Brush,
    /** Selected / pressed: the accent -> secondary rim; null for the plain glass rim. */
    val rim: Brush?,
    val icon: Painter,
    val iconAt: Offset,
    val iconTint: ColorFilter,
)

/** The dial's on-screen bounds (core, wedges, guide ring and tab), mirrored with the dial when left-handed. */
internal fun dialBox(geo: ArcGeometry): Rect {
    val pad = geo.dp(12f)
    val left = geo.contentLeft
    val right = geo.dialCenter.x + geo.dialOuter + geo.dp(7f) + pad
    val top = geo.dialCenter.y - geo.dialOuter - geo.dp(7f) - pad
    val bottom = geo.dialCenter.y + geo.dialOuter + geo.dp(7f) + pad
    val l = if (geo.mirrored) geo.width - right else left
    return Rect(floor(l), floor(top), floor(l) + ceil(right - left), floor(top) + ceil(bottom - top))
}

/**
 * One annular wedge between angles [a0]..[a1] (degrees) and radii [r1]..[r2], concentric with the dial: its sides
 * are offset by half of [gap] so neighbours are separated by a parallel gap of constant width, and its four corners
 * are cut ([chamfer]) or rounded by [corner].
 */
internal fun buildWedge(path: Path, c: Offset, r1: Float, r2: Float, a0: Float, a1: Float, gap: Float, corner: Float, chamfer: Boolean) {
    val h = gap / 2f
    fun ang(r: Float) = Math.toDegrees(asin((h / r).coerceAtMost(1f)).toDouble()).toFloat()
    fun at(r: Float, deg: Float): Offset {
        val t = Math.toRadians(deg.toDouble())
        return Offset(c.x + r * cos(t).toFloat(), c.y + r * sin(t).toFloat())
    }
    val sIn = a0 + ang(r1)
    val sOut = a0 + ang(r2)
    val eOut = a1 - ang(r2)
    val eIn = a1 - ang(r1)
    val a = at(r1, sIn)
    val b = at(r2, sOut)
    val cc = at(r2, eOut)
    val d = at(r1, eIn)
    val side = (b - a).getDistance().coerceAtLeast(1f)
    val t = (corner / side).coerceAtMost(.45f)
    fun lerp(p: Offset, q: Offset, f: Float) = Offset(p.x + (q.x - p.x) * f, p.y + (q.y - p.y) * f)
    // The inner edge is the short one: its corners stay small enough to keep it reading as an arc.
    val kOut = Math.toDegrees((corner / r2).toDouble()).toFloat()
    val kIn = Math.toDegrees((corner * .7f / r1).toDouble()).toFloat()
    fun turn(corner: Offset, to: Offset) = if (chamfer) path.lineTo(to.x, to.y) else path.quadraticTo(corner.x, corner.y, to.x, to.y)
    path.reset()
    val p0 = lerp(a, b, t)
    path.moveTo(p0.x, p0.y)
    lerp(a, b, 1f - t).let { path.lineTo(it.x, it.y) }
    turn(b, at(r2, sOut + kOut))
    path.arcTo(Rect(c, r2), sOut + kOut, (eOut - kOut) - (sOut + kOut), false)
    turn(cc, lerp(cc, d, t))
    lerp(cc, d, 1f - t).let { path.lineTo(it.x, it.y) }
    turn(d, at(r1, eIn - kIn))
    path.arcTo(Rect(c, r1), eIn - kIn, (sIn + kIn) - (eIn - kIn), false)
    turn(a, p0)
    path.close()
}

private fun DrawScope.drawIcon(painter: Painter, center: Offset, size: Float, tint: ColorFilter, alpha: Float) {
    translate(center.x - size / 2f, center.y - size / 2f) {
        with(painter) { draw(Size(size, size), alpha = alpha, colorFilter = tint) }
    }
}
