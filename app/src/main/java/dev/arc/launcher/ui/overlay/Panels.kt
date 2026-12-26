@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.overlay

import androidx.compose.foundation.layout.PaddingValues
import dev.arc.launcher.ui.theme.bottomEdgeFade
import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import dev.arc.launcher.LockService
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import android.provider.Settings
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.Settings
import kotlin.math.roundToInt
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.spring
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.data.ArcStyleIds
import dev.arc.launcher.ui.hudPress
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.stateDescription
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.FocusRules
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.ui.IconStyle
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudShape
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.BlurBehind
import dev.arc.launcher.ui.theme.floatingSheetShape
import dev.arc.launcher.ui.theme.skinFrame
import androidx.compose.ui.draw.clip
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.ArcTheme
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalOpenLockPreview
import dev.arc.launcher.ui.theme.LocalOpenGestures
import dev.arc.launcher.ui.theme.LocalOpenThemeBuilder
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.theme.LocalOpenAi
import dev.arc.launcher.ui.theme.SkinOpenFx
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.icon
import dev.arc.launcher.ui.theme.skinPanel
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private val SheetShape = Shapes.sheet

/** Height of a half-open sheet, as a fraction of the screen: the home above it stays visible. */
private const val PEEK_FRACTION = .55f

/** Scrim strength over the home while a sheet is half open (fraction of the full dim). */
private const val HALF_SCRIM = .25f

/** Settle between anchors in ~200–250ms without overshoot. */
private const val SHEET_STIFFNESS = 700f

/**
 * Scrim + bottom sheet shared by the app actions, stock-launcher and style panels. The sheet follows a
 * downward drag (on its handle, or when the inner list is already at the top) and dismisses past a
 * quarter of its height or a quick flick; otherwise it springs back. The scrim fades with the drag.
 */
@Composable
internal fun BoxScope.BottomSheet(visible: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val skin = currentSkin()
    val glass = LocalGlass.current && skin.glass
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    // Offset of the sheet below its fully expanded position. Anchors: 0 = expanded, [peekOffset] = half open (the
    // home stays visible above it, so live style changes can be seen), sheet height = gone.
    val drag = remember { Animatable(0f) }
    var sheetHeight by remember { mutableIntStateOf(0) }
    val peekPx = with(density) { (LocalConfiguration.current.screenHeightDp * PEEK_FRACTION).dp.toPx() }
    // Short sheets fit inside the peek height and simply open fully.
    val peekOffset = (sheetHeight - peekPx).coerceAtLeast(0f)
    val peekState = rememberUpdatedState(peekOffset)
    // Every opening starts half open (or fully, for short sheets) once the sheet's height is known.
    val seated = remember { booleanArrayOf(false) }
    if (!visible) seated[0] = false
    val flingPx = with(density) { 800.dp.toPx() }
    fun pull(dy: Float): Float {
        val next = (drag.value + dy).coerceAtLeast(0f)
        val consumed = next - drag.value
        if (consumed != 0f) scope.launch(start = CoroutineStart.UNDISPATCHED) { drag.snapTo(next) }
        return consumed
    }
    fun settle(velocity: Float) {
        scope.launch {
            val h = sheetHeight.toFloat().coerceAtLeast(1f)
            val peek = peekState.value
            val anchors = if (peek > 0f) listOf(0f, peek, h) else listOf(0f, h)
            val here = drag.value
            // A flick moves one anchor in its direction; a slow release settles on the nearest one.
            val target = when {
                velocity > flingPx -> anchors.firstOrNull { it > here + 1f } ?: h
                velocity < -flingPx -> anchors.lastOrNull { it < here - 1f } ?: 0f
                else -> anchors.minBy { kotlin.math.abs(it - here) }
            }
            if (target >= h) {
                drag.animateTo(h, Motion.exit(), velocity)
                dismiss()
            } else {
                drag.animateTo(target, spring(dampingRatio = 1f, stiffness = SHEET_STIFFNESS), velocity)
            }
        }
    }
    // Lets the content scroll normally: scrolling up first lifts a half-open sheet to full height, and the drag the
    // list can't use (overscroll at its top) pulls the sheet down.
    val nested = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y < 0f && drag.value > 0f) Offset(0f, pull(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y > 0f) Offset(0f, pull(available.y)) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag.value <= 0f) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    // Half open: a light scrim and no blur, so the home above reads clearly as a live preview. Expanded: full dim
    // and blur. Dragging below half fades the scrim out with the sheet.
    val expandedness by remember {
        derivedStateOf {
            val peek = peekState.value
            if (peek <= 0f) 1f else (1f - drag.value / peek).coerceIn(0f, 1f)
        }
    }
    // Blur only once the sheet rises above the half-open line: a half-open or short sheet leaves the upper home in
    // clear view (and skips the blur's cost); a tall, expanded sheet gets the full glass treatment.
    val blurNow by remember {
        derivedStateOf {
            val peek = peekState.value
            peek > 0f && (sheetHeight - drag.value.coerceAtMost(peek)) > peekPx + (sheetHeight - peekPx) * .5f
        }
    }

    AnimatedVisibility(visible, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val h = sheetHeight.coerceAtLeast(1).toFloat()
                    val peek = peekState.value
                    val leaving = if (drag.value > peek) 1f - ((drag.value - peek) / (h - peek).coerceAtLeast(1f)).coerceIn(0f, 1f) else 1f
                    // Short sheets (no half state) keep the light scrim too: the home above them stays readable.
                    val e = if (peek <= 0f) 0f else expandedness
                    alpha = (HALF_SCRIM + (1f - HALF_SCRIM) * e) * leaving
                }
                .background(Color.Black.copy(alpha = .55f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        )
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        // Sheets rise from the bottom; each skin adds its own flourish (scan, frost, ripple, pixel wipe…).
        enter = slideInVertically(Motion.emphasized()) { it / 3 } + skin.enter(),
        exit = slideOutVertically(Motion.exit()) { it / 3 } + skin.exit(),
    ) {
        SkinScope(skin) {
            val c = LocalArc.current
            // Static glass over a static home: blur what's behind it (API 31+), never while home scrolls.
            BlurBehind(glass && blurNow)
            val shape = skin.floatingSheetShape
            // Sheets never cover more than 88% of the screen; longer content scrolls inside.
            val maxHeight = (LocalConfiguration.current.screenHeightDp * .88f).dp
            Box(
                Modifier
                    // Floats inside the safe area with a small margin, so both top corners and the bottom edge
                    // are fully visible (no frame running off the screen edges or under the navigation bar).
                    .navigationBarsPadding()
                    .padding(start = Space.s, end = Space.s, bottom = Space.s)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    // Below half open the whole sheet slides down (dismissing).
                    .graphicsLayer { translationY = (drag.value - peekState.value).coerceAtLeast(0f) }
                    // One material: the glass sheet, or the skin's solid panel when liquid glass is off. Drawn at the
                    // sheet's visible size, so a half-open sheet keeps its whole frame above the navigation bar.
                    .then(
                        if (glass) {
                            // Half open nothing behind is blurred, so the glass gets an opaque underlay: the live home
                            // must not ghost through the controls.
                            Modifier
                                .drawWithCache {
                                    // In the sheet's own outline, so chamfered / rounded corners stay clean.
                                    val outline = shape.createOutline(size, layoutDirection, this)
                                    onDrawBehind { if (!blurNow) drawOutline(outline, c.bg) }
                                }
                                .liquidGlass(shape, c, GlassLevel.Sheet).skinFrame(skin, shape)
                        } else Modifier.skinPanel(skin, shape)
                    )
                    .clip(shape)
                    // Between expanded and half open the sheet's visible height shrinks from the top (its content
                    // keeps its full measured size and is clipped), so the bottom edge stays seated.
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(minHeight = 0))
                        val shrink = drag.value.coerceIn(0f, peekState.value).roundToInt()
                        layout(p.width, (p.height - shrink).coerceAtLeast(0)) { p.place(0, 0) }
                    }
                    .heightIn(max = maxHeight)
                    .onSizeChanged {
                        val wasPeek = (sheetHeight - peekPx).coerceAtLeast(0f)
                        sheetHeight = it.height
                        val peek = (it.height - peekPx).coerceAtLeast(0f)
                        // Seat half open on the first measure; content that arrives a frame later (deferred sections)
                        // re-seats it as long as the user hasn't moved the sheet yet.
                        val untouched = !drag.isRunning && kotlin.math.abs(drag.value - wasPeek) < 1f
                        if (!seated[0] || untouched) {
                            seated[0] = true
                            scope.launch(start = CoroutineStart.UNDISPATCHED) { drag.snapTo(peek) }
                        }
                    }
                    .nestedScroll(nested)
                    .draggable(rememberDraggableState { pull(it) }, Orientation.Vertical, onDragStopped = { settle(it) }),
            ) {
                Column(Modifier.pointerInput(Unit) { detectTapGestures { } }) {
                    // Drag handle.
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = Space.s)
                            .size(36.dp, 4.dp)
                            .background(c.textDim.copy(alpha = .5f), Shapes.pill),
                    )
                    val scroll = rememberScrollState()
                    Column(
                        Modifier
                            // A soft 24dp fade at the visible bottom while more content lies below it (a half-open
                            // sheet clips its lower part; an expanded one may still scroll), instead of a hard cut.
                            .bottomEdgeFade(
                                inset = { drag.value.coerceIn(0f, peekState.value) },
                                active = { scroll.canScrollForward || drag.value > 0.5f && peekState.value > 0f },
                            )
                            .verticalScroll(scroll)
                            .padding(start = Space.sheet, end = Space.sheet, bottom = Space.sheet, top = Space.m),
                    ) { content() }
                }
                SkinOpenFx(skin, Modifier.matchParentSize().clip(shape))
            }
        }
    }
}

@Composable
fun BoxScope.AppActionsSheet(vm: MainViewModel) {
    val target by vm.actionTarget.collectAsStateWithLifecycle()
    val favorites by vm.prefs.favorites.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val c = LocalArc.current
    // Keep showing the last app while the sheet animates out.
    val last = remember { arrayOfNulls<AppInfo>(1) }
    target?.let { last[0] = it }
    val dismiss = { vm.actionTarget.value = null }

    BottomSheet(target != null, dismiss) {
        val app = last[0] ?: return@BottomSheet
        val favIndex = favorites.indexOf(app.key)
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconImage(app, 52.dp)
            Spacer(Modifier.width(16.dp))
            Column {
                BasicText(app.label, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 20.sp))
                HudText(app.component.packageName, color = c.textDim, size = 11.sp, spacing = .5.sp)
            }
        }
        Spacer(Modifier.size(20.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            // Vector icons only: glyphs like ★ ⓘ render as colour emoji on some fonts.
            HudChip(if (favIndex >= 0) "UNPIN" else "PIN", icon = if (favIndex >= 0) Icons.Outlined.Star else Icons.Filled.Star) { vm.prefs.toggleFavorite(app.key); dismiss() }
            if (favIndex > 0) HudChip("UP", icon = Icons.Filled.KeyboardArrowUp) { vm.prefs.moveFavorite(app.key, -1) }
            if (favIndex in 0 until favorites.lastIndex) HudChip("DOWN", icon = Icons.Filled.KeyboardArrowDown) { vm.prefs.moveFavorite(app.key, 1) }
            HudChip("INFO", icon = Icons.Outlined.Info) { Actions.appInfo(ctx, app); dismiss() }
            HudChip("HIDE", icon = Icons.Filled.Clear) { vm.prefs.setHidden(app.key, true); dismiss() }
            val distracting by Focus.distracting.collectAsStateWithLifecycle()
            HudChip(if (app.key in distracting) "NOT DISTRACTING" else "MARK DISTRACTING", icon = ArcIcons.Hourglass) { Focus.toggleDistracting(app.key) }
            HudChip("UNINSTALL", color = c.danger, icon = Icons.Outlined.Delete) { Actions.uninstall(ctx, app); dismiss() }
        }
    }
}

/** The "go back to my normal launcher" panel, reachable from the ⏏ STOCK button on every layout. */
@Composable
fun BoxScope.StockLauncherSheet(visible: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val others = remember(visible) { if (visible) Actions.otherLaunchers(ctx) else emptyList() }
    BottomSheet(visible, onDismiss) {
        SkinTitle("Return to stock launcher")
        BasicText(
            "Switch the default home app back to your phone's original launcher. You can come back to AI Andy from the same screen any time.",
            Modifier.padding(top = 10.dp, bottom = 18.dp),
            style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
        )
        HudChip("⏏ CHANGE DEFAULT HOME APP", Modifier.fillMaxWidth()) {
            Actions.openHomePicker(ctx)
            onDismiss()
        }
        if (others.isNotEmpty()) {
            SectionLabel("OPEN ONCE (KEEP AI ANDY AS DEFAULT)")
            others.forEach { info ->
                val label = info.loadLabel(ctx.packageManager).toString()
                HudChip("↗ ${label.uppercase()}", Modifier.fillMaxWidth().padding(bottom = 8.dp), color = c.text) {
                    Actions.openLauncher(ctx, info)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(visible: Boolean, vm: MainViewModel, onClose: () -> Unit, onStock: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
      SkinScope(skin) {
        val c = LocalArc.current
        val openAi = LocalOpenAi.current
        val ctx = LocalContext.current
        val accent by vm.prefs.accent.collectAsStateWithLifecycle()
        val layout by vm.prefs.layout.collectAsStateWithLifecycle()
        val glassOn by vm.prefs.glass.flow.collectAsStateWithLifecycle()
        val iconStyle by vm.prefs.iconStyle.collectAsStateWithLifecycle()
        val labels by vm.prefs.showLabels.flow.collectAsStateWithLifecycle()
        val haptics by vm.prefs.haptics.flow.collectAsStateWithLifecycle()
        val ambient by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
        val autoLaunch by vm.prefs.autoLaunch.flow.collectAsStateWithLifecycle()
        val compact by vm.prefs.compact.flow.collectAsStateWithLifecycle()
        val hidden by vm.hiddenApps.collectAsStateWithLifecycle()
        val isDefault by vm.isDefaultHome.collectAsStateWithLifecycle()

        Box(Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } }) {
        Column(
            Modifier
                .fillMaxSize()
                .readableWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Space.gutter),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                SkinTitle("Settings", onClick = onClose)
            }
            // One keyed item per section, so a toggle only recomposes its own section and scroll position survives edits.
            LazyColumn(Modifier.weight(1f).pageEdgeFade(), contentPadding = PaddingValues(bottom = Space.xl)) {
                item(key = "layout") {
                    SectionLabel("LAYOUT")
                    LayoutPicker(layout) { vm.prefs.setLayout(it) }
                    BasicText(
                        LayoutOptions.firstOrNull { it.id == layout }?.pitch.orEmpty(),
                        Modifier.padding(top = 8.dp),
                        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
                    )
                }
                item(key = "accent") {
                    SectionLabel("ACCENT")
                    ThemeSwatches(accent, Accents.indices.filter { Accents[it].element == Element.None }) { vm.prefs.setAccent(it) }
                }
                item(key = "elements") {
                    SectionLabel("ELEMENTS")
                    ThemeSwatches(accent, Accents.indices.filter { Accents[it].element != Element.None && Accents[it].occasion == null }) { vm.prefs.setAccent(it) }
                }
                item(key = "my-themes") {
                    SectionLabel("MY THEMES")
                    MyThemeSwatches(accent, { vm.prefs.setAccent(it) }, LocalOpenThemeBuilder.current)
                }
                item(key = "occasions") {
                    SectionLabel("OCCASIONS")
                    OccasionSwatches(accent) { vm.prefs.setAccent(it) }
                }
                item(key = "icon-style") {
                    SectionLabel("ICON STYLE")
                    IconStyleChips(iconStyle, vm.prefs::setIconStyle)
                }
                item(key = "emergency") {
                    SectionLabel("EMERGENCY")
                    dev.arc.launcher.ui.emergency.EmergencySettingsEntry(onEntered = onClose)
                }
                item(key = "interface") {
                    SectionLabel("INTERFACE")
                    ToggleRow("Liquid glass", "Frosted translucent panels, glass icons and a flowing backdrop", glassOn) { vm.prefs.glass.set(it) }
                    ToggleRow("App labels", "Show names next to icons on the arc", labels) { vm.prefs.showLabels.set(it) }
                    ToggleRow("Ambient motion", "Scanline, pulsing core and liquid drift. Off saves battery", ambient) { vm.prefs.ambient.set(it) }
                    ToggleRow("Haptics", "Tick feedback on the A–Z rail and dial", haptics) { vm.prefs.haptics.set(it) }
                    if (LockService.supported) {
                        val lockOn by vm.prefs.doubleTapLock.flow.collectAsStateWithLifecycle()
                        var explainLock by remember { mutableStateOf(false) }
                        // The same accessibility disclosure as the agent's: one service does both jobs.
                        val accessGate = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.ACCESSIBILITY)
                        ToggleRow("Double-tap to lock", "Double-tap empty home space to turn the screen off", lockOn) { on ->
                            vm.prefs.doubleTapLock.set(on)
                            if (on && !LockService.isEnabled(ctx)) explainLock = true
                        }
                        if (explainLock) {
                            LockExplainDialog(
                                onDismiss = { explainLock = false },
                                onOpen = {
                                    explainLock = false
                                    accessGate.ask {
                                        runCatching {
                                            ctx.startActivity(
                                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                    val boot by vm.prefs.bootSequence.flow.collectAsStateWithLifecycle()
                    ToggleRow("Boot sequence", "A one-second intro after you unlock the phone (tap to skip)", boot) { vm.prefs.bootSequence.set(it) }
                    ToggleRow("Compact density", "Fit more apps on screen", compact) {
                        vm.prefs.setArcDensity(if (it) ArcStyleIds.DENSITY_COMPACT else ArcStyleIds.DENSITY_CLASSIC)
                    }
                    ToggleRow("Auto-launch", "Open an app as soon as search narrows to one match", autoLaunch) { vm.prefs.autoLaunch.set(it) }
                }
                item(key = "focus") { FocusSettings() }
                item(key = "intelligence") {
                    SectionLabel("INTELLIGENCE")
                    HudChip("✦ AI & ${MUSE_NAME.uppercase()}", Modifier.fillMaxWidth(), onClick = openAi)
                    Spacer(Modifier.size(Space.s))
                    HudChip("✎ GESTURES", Modifier.fillMaxWidth(), onClick = LocalOpenGestures.current)
                    BasicText(
                        "Bring your own AI: Claude, ChatGPT, Gemini or a model on your own PC.",
                        Modifier.padding(top = 8.dp),
                        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
                    )
                }
                // Scam guard (opt-in, with its disclosure) and the privacy dashboard.
                item(key = "privacy") { dev.arc.launcher.ui.privacy.PrivacySettingsSection() }
                item(key = "system") {
                    SectionLabel("SYSTEM")
                    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
                        if (!isDefault) HudChip("◆ SET AI ANDY AS DEFAULT LAUNCHER", Modifier.fillMaxWidth()) {
                            (ctx as? Activity)?.let(Actions::requestDefaultHome)
                        }
                        val notifGranted = remember(visible) { NotificationHub.isAccessGranted(ctx) }
                        val notifGate = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.NOTIFICATION_ACCESS)
                        HudChip(
                            if (notifGranted) "◈ NOTIFICATION BADGES: ON" else "◈ ENABLE NOTIFICATION BADGES",
                            Modifier.fillMaxWidth(),
                            color = if (notifGranted) c.textDim else c.accent,
                        ) { notifGate.ask { runCatching { ctx.startActivity(NotificationHub.accessIntent()) } } }
                        HudChip("⏏ BACK TO STOCK LAUNCHER", Modifier.fillMaxWidth(), color = c.text, onClick = onStock)
                        LockScreenControls(vm, onPreview = LocalOpenLockPreview.current, showHomeToggle = true)
                        HudChip("↻ RELOAD APP LIST", Modifier.fillMaxWidth(), color = c.textDim) { vm.repo.refresh() }
                        BackupControls(vm)
                        var showLicenses by remember { mutableStateOf(false) }
                        HudChip("§ OPEN-SOURCE LICENCES", Modifier.fillMaxWidth(), color = c.textDim) { showLicenses = true }
                        if (showLicenses) LicensesScreen { showLicenses = false }
                    }
                }
                item(key = "hidden-label") { SectionLabel("HIDDEN APPS [${hidden.size}]") }
                items(hidden, key = { it.key }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.prefs.setHidden(app.key, false) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIconImage(app, 34.dp)
                        Spacer(Modifier.width(14.dp))
                        BasicText(app.label, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
                        HudText("UNHIDE", color = c.accent, size = 11.sp)
                    }
                }
                item(key = "footer") {
                    HudText(
                        "AI ANDY v0.1 // LONG-PRESS ANY APP TO PIN",
                        Modifier.padding(vertical = 32.dp),
                        color = c.textDim,
                        size = 11.sp,
                    )
                }
            }
        }
        SkinOpenFx(skin)
        }
      }
    }
}

/** Swatch grids are four across; the last row is padded so every cell keeps the same width. */
private const val SwatchColumns = 4

/**
 * One theme swatch: a 56dp tile (solid accent, or bg→accent gradient with the element's vector), the
 * name below, and when selected a 2dp accent ring 3dp clear of the tile plus a small check badge.
 */
@Composable
internal fun ThemeSwatchCell(
    theme: ArcTheme,
    on: Boolean,
    modifier: Modifier = Modifier,
    label: String = theme.name,
    hint: String? = null,
    onSelect: () -> Unit,
    tile: @Composable BoxScope.() -> Unit = {
        theme.icon?.let { Image(rememberVectorPainter(it), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = .92f))) }
    },
) {
    val c = LocalArc.current
    val onAccent = LocalSkin.current?.onAccent ?: c.bg
    val ring by animateDpAsState(if (on) 2.dp else 1.dp, Motion.quick(), label = "swatchRing")
    val badge by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "swatchBadge")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(
                Modifier
                    .size(56.dp)
                    .border(ring, if (on) c.accent else theme.accent.copy(alpha = .5f), HudShape)
                    .padding(ring + 3.dp)
                    .background(
                        if (theme.glyph.isEmpty()) SolidColor(theme.accent)
                        else Brush.verticalGradient(listOf(theme.bg, theme.accent)),
                        HudShape,
                    )
                    .selectable(selected = on, role = Role.RadioButton, onClick = onSelect)
                    .semantics { contentDescription = "${theme.name.lowercase()} theme" },
                contentAlignment = Alignment.Center,
                content = tile,
            )
            if (badge > 0f) Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-5).dp)
                    .size(16.dp)
                    .graphicsLayer { scaleX = badge; scaleY = badge; alpha = badge }
                    .background(c.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(rememberVectorPainter(Icons.Outlined.Check), null, Modifier.size(11.dp), colorFilter = ColorFilter.tint(onAccent))
            }
        }
        // Long names ("SAUDI ARABIA", "PHILIPPINES") wrap onto a second centred line instead of being cut.
        HudText(label, Modifier.padding(top = 6.dp), color = if (on) c.accent else c.textDim, size = 11.sp, spacing = .5.sp, maxLines = 2, align = TextAlign.Center)
        if (hint != null) HudText(hint, color = c.textDim.copy(alpha = .8f), size = 11.sp, spacing = .5.sp)
    }
}

/** A four-column grid of [count] cells; the trailing cells of a short last row are filled with spacers. */
@Composable
internal fun SwatchGrid(count: Int, cell: @Composable (Int, Modifier) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.gap),
        verticalArrangement = Arrangement.spacedBy(Space.l),
        maxItemsInEachRow = SwatchColumns,
    ) {
        for (i in 0 until count) cell(i, Modifier.weight(1f))
        val rem = count % SwatchColumns
        if (rem != 0) repeat(SwatchColumns - rem) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
internal fun ThemeSwatches(selected: Int, indices: List<Int>, onSelect: (Int) -> Unit) {
    SwatchGrid(indices.size) { k, m ->
        val i = indices[k]
        ThemeSwatchCell(Accents[i], i == selected, m, onSelect = { onSelect(i) })
    }
}

/** New Year and the flag themes: a mini flag (or sparkles), the name and the date it's offered. */
@Composable
fun OccasionSwatches(selected: Int, onSelect: (Int) -> Unit) {
    val occasions = remember { Accents.indices.filter { Accents[it].occasion != null } }
    // The last cell opens the searchable list of every other country.
    SwatchGrid(occasions.size + 1) { k, m ->
        if (k == occasions.size) {
            AllCountriesSwatch(selected, onSelect, m)
            return@SwatchGrid
        }
        val i = occasions[k]
        val theme = Accents[i]
        ThemeSwatchCell(
            theme, i == selected, m,
            hint = dev.arc.launcher.data.OccasionCalendar.hint(i),
            onSelect = { onSelect(i) },
        ) {
            when (val occ = theme.occasion) {
                is dev.arc.launcher.ui.theme.Occasion.Flag -> dev.arc.launcher.ui.MiniFlag(occ.code, Modifier.size(42.dp, 28.dp))
                else -> theme.icon?.let { Image(rememberVectorPainter(it), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = .92f))) }
            }
        }
    }
}

/**
 * The way into every other country's flag: a globe that opens the searchable picker, or, while a
 * country without its own swatch above is applied, that country's flag (selected).
 */
@Composable
private fun AllCountriesSwatch(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    var open by remember { mutableStateOf(false) }
    val code = if (selected >= dev.arc.launcher.ui.theme.FLAG_THEME_BASE) dev.arc.launcher.ui.theme.flagCodeOf(selected) else null
    val on = code != null
    val ring by animateDpAsState(if (on) 2.dp else 1.dp, Motion.quick(), label = "globeRing")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(56.dp)
                .border(ring, if (on) c.accent else c.textDim.copy(alpha = .5f), HudShape)
                .padding(ring + 3.dp)
                .background(c.bg, HudShape)
                .clickable(role = Role.Button) { open = true }
                .semantics { contentDescription = "all country flag themes" },
            contentAlignment = Alignment.Center,
        ) {
            if (code != null) dev.arc.launcher.ui.MiniFlag(code, Modifier.size(42.dp, 28.dp))
            else Image(rememberVectorPainter(ArcIcons.Globe), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(c.textDim))
        }
        HudText(
            if (code != null) dev.arc.launcher.ui.FlagCatalog.name(code).uppercase() else "ALL COUNTRIES",
            Modifier.padding(top = 6.dp), color = if (on) c.accent else c.textDim, size = 11.sp, spacing = .5.sp,
            maxLines = 2, align = TextAlign.Center,
        )
        HudText(if (code != null) "▸ CHANGE" else "▸ ${dev.arc.launcher.ui.FlagCatalog.codes.size} FLAGS", color = c.textDim.copy(alpha = .8f), size = 11.sp, spacing = .5.sp)
    }
    // A country pick closes the list (and the sheet hosting it) so the new flag theme is visible at once.
    if (open) FlagPickerDialog(selected, { open = false; onSelect(it) }) { open = false }
}

@Composable
fun IconStyleChips(selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        IconStyle.names.forEachIndexed { i, name ->
            HudChip(name, selected = i == selected) { onSelect(i) }
        }
    }
}

/** Prefs id of ARC + RAIL, the hero layout. */
private const val ARC_LAYOUT = 0

/**
 * The two primary layouts as chips, then the experimental ones behind a fold. The fold starts open when
 * one of those is in use, so an existing user still sees their layout selected.
 */
@Composable
internal fun LayoutPicker(layout: Int, onPick: (Int) -> Unit) {
    var more by rememberSaveable { mutableStateOf(LayoutOptions.any { !it.primary && it.id == layout }) }
    @Composable
    fun chips(primary: Boolean) = FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        LayoutOptions.filter { it.primary == primary }.forEach { opt ->
            HudChip("${opt.glyph} ${opt.name}", selected = layout == opt.id) { onPick(opt.id) }
        }
    }
    chips(primary = true)
    MoreLayoutsToggle(more) { more = !more }
    AnimatedVisibility(
        more,
        enter = expandVertically(Motion.emphasized()) + fadeIn(Motion.fade()),
        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.fade()),
    ) { chips(primary = false) }
}

/** The MORE LAYOUTS (EXPERIMENTAL) fold: a 48dp row whose chevron turns as it opens. */
@Composable
internal fun MoreLayoutsToggle(expanded: Boolean, onToggle: () -> Unit) {
    val c = LocalArc.current
    val view = androidx.compose.ui.platform.LocalView.current
    val haptics = dev.arc.launcher.ui.fx.LocalHapticsEnabled.current
    val source = remember { MutableInteractionSource() }
    val turn by animateFloatAsState(if (expanded) 90f else 0f, Motion.standard(), label = "moreLayouts")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = Space.s)
            .heightIn(min = Space.titleRow)
            .hudPress(source)
            .clickable(source, indication = null, role = Role.Button) {
                dev.arc.launcher.ui.fx.Haptics.select(view, haptics)
                onToggle()
            }
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudText("▸", Modifier.graphicsLayer { rotationZ = turn }, color = c.accent, size = 12.sp)
        Spacer(Modifier.width(Space.s))
        HudText(MORE_LAYOUTS, color = c.textDim, size = 11.sp, spacing = 1.sp)
    }
}

/**
 * ARC + RAIL tuning: sweep, hand, density, labels, dial and icon style. Each pick is saved at once and the
 * arc replays its short sweep into the new shape behind the sheet.
 */
@Composable
internal fun ArcStyleSection(vm: MainViewModel, withIcons: Boolean = true) {
    val sweep by vm.prefs.arcSweep.flow.collectAsStateWithLifecycle()
    val left by vm.prefs.arcLeftHanded.flow.collectAsStateWithLifecycle()
    val storedDensity by vm.prefs.arcDensity.flow.collectAsStateWithLifecycle()
    val compact by vm.prefs.compact.flow.collectAsStateWithLifecycle()
    val labels by vm.prefs.showLabels.flow.collectAsStateWithLifecycle()
    val dialCompact by vm.prefs.arcDialCompact.flow.collectAsStateWithLifecycle()
    val iconStyle by vm.prefs.iconStyle.collectAsStateWithLifecycle()
    SectionLabel("ARC STYLE")
    StyleOptionRow("SWEEP", listOf("TIGHT", "CLASSIC", "WIDE"), sweep) { vm.prefs.arcSweep.set(it) }
    StyleOptionRow("HAND", listOf("RIGHT", "LEFT"), if (left) 1 else 0) { vm.prefs.arcLeftHanded.set(it == 1) }
    StyleOptionRow("DENSITY", listOf("COMFORTABLE", "CLASSIC", "COMPACT"), vm.prefs.arcDensityOf(storedDensity, compact), vm.prefs::setArcDensity)
    StyleOptionRow("LABELS", listOf("ON", "OFF"), if (labels) 0 else 1) { vm.prefs.showLabels.set(it == 0) }
    StyleOptionRow("DIAL", listOf("NORMAL", "COMPACT"), if (dialCompact) 1 else 0) { vm.prefs.arcDialCompact.set(it == 1) }
    if (withIcons) {
        StyleOptionCaption("ICONS")
        IconStyleChips(iconStyle, vm.prefs::setIconStyle)
    }
}

@Composable
private fun StyleOptionCaption(text: String) {
    HudText(text, Modifier.padding(top = Space.m, bottom = Space.s), color = LocalArc.current.textDim, size = 11.sp, spacing = 1.sp)
}

/** A caption and a single-choice chip row. */
@Composable
private fun StyleOptionRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    StyleOptionCaption(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        options.forEachIndexed { i, name -> HudChip(name, selected = i == selected) { onSelect(i) } }
    }
}

/** Tabs of the quick style sheet: each is short enough to read in a half-open sheet. */
internal enum class StyleTab(val label: String) { LAYOUT("LAYOUT"), ARC("ARC"), THEME("THEME"), ICONS("ICONS") }

/**
 * One-tap look switcher, opened from the ◐ STYLE button on every layout. It opens half height so the home above
 * shows changes live, and is split into tabs (LAYOUT · ARC · THEME · ICONS) so each view is short and scannable.
 */
@Composable
fun BoxScope.QuickStyleSheet(visible: Boolean, vm: MainViewModel, onMore: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalArc.current
    val layout by vm.prefs.layout.collectAsStateWithLifecycle()
    val accent by vm.prefs.accent.collectAsStateWithLifecycle()
    val iconStyle by vm.prefs.iconStyle.collectAsStateWithLifecycle()
    // Remembered across openings: the sheet comes back on the tab the user last used.
    var tab by rememberSaveable { mutableStateOf(StyleTab.LAYOUT) }
    val tabs = if (layout == ARC_LAYOUT) StyleTab.entries else StyleTab.entries - StyleTab.ARC
    if (tab !in tabs) tab = StyleTab.LAYOUT
    BottomSheet(visible, onDismiss) {
        Column {
            SkinTitle("Style")
            BasicText(
                "Changes show live above. Picking a layout or theme closes the sheet.",
                Modifier.padding(top = 6.dp),
                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.xs).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                tabs.forEach { t -> HudChip(t.label, selected = tab == t) { tab = t } }
            }
            when (tab) {
                StyleTab.LAYOUT -> {
                    SectionLabel("LAYOUT")
                    LayoutPicker(layout) { vm.prefs.setLayout(it); onDismiss() }
                }
                // Arc tuning applies live behind the sheet, so unlike themes these picks keep it open.
                StyleTab.ARC -> ArcStyleSection(vm, withIcons = false)
                StyleTab.THEME -> {
                    // Swatches and every flag are heavy: the first frame composes the theme grid only and the rest
                    // follows a frame later, so switching to this tab never stalls on one long composition.
                    var stage by remember { mutableIntStateOf(0) }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        while (stage < 2) {
                            androidx.compose.runtime.withFrameNanos { }
                            stage++
                        }
                    }
                    // COLOUR first (mode, palettes, wallpaper match), then the themes it can override.
                    PalettePicker(Modifier.padding(top = Space.s))
                    SectionLabel("THEME")
                    ThemeSwatches(accent, Accents.indices.filter { Accents[it].occasion == null }) { vm.prefs.setAccent(it); onDismiss() }
                    SectionLabel("MY THEMES")
                    MyThemeSwatches(accent, { vm.prefs.setAccent(it); onDismiss() }, LocalOpenThemeBuilder.current)
                    if (stage >= 1) {
                        SectionLabel("OCCASIONS")
                        OccasionSwatches(accent) { vm.prefs.setAccent(it); onDismiss() }
                    }
                    if (stage >= 2) LockScreenControls(vm, onPreview = LocalOpenLockPreview.current, showHomeToggle = false)
                }
                StyleTab.ICONS -> {
                    SectionLabel("ICONS")
                    IconStyleChips(iconStyle, vm.prefs::setIconStyle)
                    SectionLabel("FOCUS")
                    val focusOn by Focus.enabled.collectAsStateWithLifecycle()
                    HudChip(if (focusOn) "FOCUS: ON" else "FOCUS: OFF", selected = focusOn, icon = ArcIcons.Hourglass) { Focus.setEnabled(!focusOn) }
                }
            }
            Spacer(Modifier.size(18.dp))
            HudChip("ALL SETTINGS", Modifier.fillMaxWidth(), color = c.text, icon = Icons.Filled.Settings, onClick = onMore)
        }
    }
}

/** Android only allows screen-lock through an accessibility service, so say plainly what it does before sending the user there. */
@Composable
private fun LockExplainDialog(onDismiss: () -> Unit, onOpen: () -> Unit) {
    val c = LocalArc.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .skinPanel(currentSkin(), currentSkin().cardShape)
                .padding(Space.sheet),
        ) {
            SkinTitle("Double-tap to lock")
            BasicText(
                "Android only lets launchers lock the screen through an accessibility service. " +
                    "On the next screen, open \"AI Andy (double-tap lock & screen help)\" and turn it on.\n\n" +
                    "Double-tap lock only uses it to turn the screen off. If you also turn on Andy's screen help, the same service lets Andy read the screen when you ask, to explain it or point at the next step. You always do the tapping.",
                Modifier.padding(vertical = 14.dp),
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
                HudChip("NOT NOW", color = c.textDim, onClick = onDismiss)
                HudChip("OPEN SETTINGS ›", onClick = onOpen)
            }
        }
    }
}

/** Focus mode controls: on/off, a work-hours schedule, and optional accurate screen time via Usage access. */
@Composable
private fun FocusSettings() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val on by Focus.enabled.collectAsStateWithLifecycle()
    val sched by Focus.scheduleOn.collectAsStateWithLifecycle()
    val marked by Focus.distracting.collectAsStateWithLifecycle()
    val today by Focus.todayMs.collectAsStateWithLifecycle()
    SectionLabel("FOCUS")
    ToggleRow("Focus mode", "Distracting apps open after a short breathing pause", on) { Focus.setEnabled(it) }
    ToggleRow("Work-hours schedule", "Turn Focus on automatically ${Focus.scheduleLabel()}", sched) { Focus.setSchedule(it) }
    val usage = remember(on, sched) { Focus.hasUsageAccess(ctx) }
    BasicText(
        "${marked.size} app(s) marked distracting (long-press an app → Mark distracting). Today: ${FocusRules.format(today)}" +
            if (usage) " (from Usage access)" else " (estimated from AI Andy launches)",
        Modifier.padding(vertical = 8.dp),
        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
    )
    if (!usage) HudChip("◷ ALLOW USAGE ACCESS FOR ACCURATE TIME", Modifier.fillMaxWidth(), color = c.textDim) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
