package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.theme.Sans
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import dev.arc.launcher.data.GestureAssignment
import dev.arc.launcher.data.Gestures
import dev.arc.launcher.data.LetterTemplates
import dev.arc.launcher.data.Pt
import dev.arc.launcher.data.Unistroke
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalIconLoader
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val HOLD_MS = 350L

/**
 * Background layer for a home layout: holding still on EMPTY space for 350ms opens the gesture pad.
 * Put it as the FIRST child of the layout's root Box (behind everything): siblings with their own
 * pointer input (app icons, rail, dial, dock) sit above it and keep their touches, so it only
 * ever sees presses on empty background.
 */
@Composable
fun GestureLauncherLayer(
    onRecognized: (AppInfo) -> Unit,
    modifier: Modifier = Modifier,
    onSetup: () -> Unit = {},
    /** Presses starting here never open the pad (Contacts mode: the arc band, so a hold there can't launch an app). */
    blockedAt: (Offset) -> Boolean = { false },
) {
    val view = LocalView.current
    val hapticsState = rememberUpdatedState(LocalHapticsEnabled.current)
    val blockedState = rememberUpdatedState(blockedAt)
    var open by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (blockedState.value(down.position)) return@awaitEachGesture
                    var moved = false
                    // A hold that stays inside touch slop for HOLD_MS opens the pad; any drag or lift cancels.
                    val lifted = withTimeoutOrNull(HOLD_MS) {
                        var total = Offset.Zero
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                            if (!change.pressed) return@withTimeoutOrNull true
                            total += change.positionChange()
                            if (total.getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                return@withTimeoutOrNull true
                            }
                        }
                        @Suppress("UNREACHABLE_CODE") true
                    }
                    if (lifted == null && !moved) {
                        Haptics.gestureStart(view, hapticsState.value)
                        open = true
                    }
                }
            }
    )
    if (open) {
        GesturePadPopup(
            onRecognized = { open = false; onRecognized(it) },
            onSetup = { open = false; onSetup() },
            onDismiss = { open = false },
        )
    }
}

/** Full-screen drawing pad: draw a gesture, lift, and a confident match launches its app. */
@Composable
fun GesturePadPopup(onRecognized: (AppInfo) -> Unit, onSetup: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalArc.current
    val repo = LocalIconLoader.current
    val apps by repo.apps.collectAsStateWithLifecycle()
    val assignments by Gestures.assignments.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) {
        if (message != null) {
            delay(1100)
            message = null
        }
    }
    Popup(onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Box(Modifier.fillMaxSize().background(c.bg.copy(alpha = .72f))) {
            if (assignments.isEmpty()) {
                Column(Modifier.align(Alignment.Center).padding(Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
                    HudText("NO GESTURES YET", color = c.accent, size = 14.sp)
                    BasicText(
                        "Draw a letter or shape to open an app. Set them up first.",
                        Modifier.padding(vertical = Space.m),
                        style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp),
                    )
                    HudChip("✎ SET UP GESTURES", onClick = onSetup)
                    Spacer(Modifier.size(Space.m))
                    HudChip("CLOSE", color = c.textDim, onClick = onDismiss)
                }
            } else {
                DrawSurface(Modifier.fillMaxSize()) { stroke ->
                    val match = Gestures.recognize(stroke, assignments)
                    val app = match?.let { m -> apps.firstOrNull { it.key == m.assignment.appKey } }
                    if (app != null) onRecognized(app) else message = "Not recognized"
                }
                Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = Space.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
                    HudText("DRAW A GESTURE", color = c.accent, size = 13.sp, spacing = 2.sp)
                    HudText(message ?: "lift to open · tap outside a stroke to close", color = if (message != null) c.danger else c.textDim, size = 11.sp)
                }
                Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = Space.xl), horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
                    HudChip("✎ GESTURES", color = c.textDim, onClick = onSetup)
                    HudChip("CLOSE", color = c.textDim, onClick = onDismiss)
                }
            }
        }
    }
}

/** Collects one stroke at a time with an accent trail; strokes shorter than ~40dp count as a tap and are ignored. */
@Composable
private fun DrawSurface(modifier: Modifier, onStroke: (List<Pt>) -> Unit) {
    val c = LocalArc.current
    val points = remember { mutableStateListOf<Offset>() }
    val onStrokeState = rememberUpdatedState(onStroke)
    Canvas(
        modifier
            .semantics { contentDescription = "Gesture drawing area" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    points.clear()
                    points += down.position
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        points += change.position
                    }
                    val stroke = points.map { Pt(it.x, it.y) }
                    if (Unistroke.pathLength(stroke) >= 40.dp.toPx()) onStrokeState.value(stroke)
                    points.clear()
                }
            }
    ) {
        if (points.size > 1) {
            val path = Path().apply {
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
            }
            drawPath(path, c.accent.copy(alpha = .25f), style = Stroke(14.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, c.accent, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Draws a normalized template (or raw letter) fitted into the canvas; used as a preview in lists. */
private fun DrawScope.drawGesturePreview(points: List<Pt>, color: Color) {
    if (points.size < 2) return
    val minX = points.minOf { it.x }
    val maxX = points.maxOf { it.x }
    val minY = points.minOf { it.y }
    val maxY = points.maxOf { it.y }
    val span = maxOf(maxX - minX, maxY - minY, 1e-3f)
    val pad = size.minDimension * .15f
    val s = (size.minDimension - 2 * pad) / span
    val ox = (size.width - (maxX - minX) * s) / 2f
    val oy = (size.height - (maxY - minY) * s) / 2f
    val path = Path().apply {
        points.forEachIndexed { i, p ->
            val x = ox + (p.x - minX) * s
            val y = oy + (p.y - minY) * s
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    val start = points.first()
    drawCircle(color, 3.dp.toPx(), Offset(ox + (start.x - minX) * s, oy + (start.y - minY) * s))
}

private sealed interface AddStep {
    data object PickApp : AddStep
    data class Draw(val app: AppInfo) : AddStep
}

/** Settings → GESTURES: list of assignments, add (app → draw 3× or pick a letter), delete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GestureSettingsScreen(visible: Boolean, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
            val c = LocalArc.current
            val repo = LocalIconLoader.current
            val apps by repo.apps.collectAsStateWithLifecycle()
            val assignments by Gestures.assignments.collectAsStateWithLifecycle()
            var step by remember { mutableStateOf<AddStep?>(null) }
            Box(Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } }) {
                Column(
                    Modifier.fillMaxSize().readableWidth().statusBarsPadding().navigationBarsPadding().padding(horizontal = Space.gutter),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        SkinTitle(
                            when (step) {
                                null -> "Gestures"
                                AddStep.PickApp -> "Pick an app"
                                is AddStep.Draw -> "Draw the gesture"
                            },
                            onClick = { if (step == null) onClose() else step = null },
                        )
                    }
                    when (val s = step) {
                        null -> {
                            BasicText(
                                "Hold an empty spot on the home screen, then draw. Only confident matches open an app.",
                                Modifier.padding(bottom = Space.m),
                                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
                            )
                            HudChip("+ ADD GESTURE", Modifier.fillMaxWidth()) { step = AddStep.PickApp }
                            SectionLabel("ASSIGNED [${assignments.size}]")
                            LazyColumn(Modifier.weight(1f).pageEdgeFade()) {
                                items(assignments, key = { it.id }) { a -> AssignmentRow(a, apps.firstOrNull { it.key == a.appKey }) { Gestures.remove(a.id) } }
                            }
                        }
                        AddStep.PickApp -> AppPicker(apps) { step = AddStep.Draw(it) }
                        is AddStep.Draw -> DrawTrainer(s.app, assignments, onDone = { step = null })
                    }
                }
            }
        }
    }
}

@Composable
private fun AssignmentRow(a: GestureAssignment, app: AppInfo?, onDelete: () -> Unit) {
    val c = LocalArc.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).border(1.dp, c.accent.copy(alpha = .5f), Shapes.s), contentAlignment = Alignment.Center) {
            if (a.letter != null) HudText(a.letter.toString(), color = c.accent, size = 18.sp)
            else Canvas(Modifier.fillMaxSize()) { drawGesturePreview(a.templates.firstOrNull().orEmpty(), c.accent) }
        }
        Spacer(Modifier.width(Space.m))
        HudText("→", color = c.textDim)
        Spacer(Modifier.width(Space.m))
        if (app != null) AppIconImage(app, 30.dp)
        Spacer(Modifier.width(Space.s))
        BasicText(app?.label ?: "(app not installed)", Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
        HudText(
            "✕",
            Modifier.clickable(onClick = onDelete).padding(Space.m).semantics { contentDescription = "Remove gesture for ${app?.label ?: "app"}" },
            color = c.textDim,
            size = 14.sp,
        )
    }
}

@Composable
private fun AppPicker(apps: List<AppInfo>, onPick: (AppInfo) -> Unit) {
    val c = LocalArc.current
    var query by remember { mutableStateOf("") }
    val results = remember(query, apps) { AppSearch.lexical(apps, query) }
    BasicTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth().border(1.dp, c.accent.copy(alpha = .6f), Shapes.s).padding(Space.m),
        singleLine = true,
        textStyle = TextStyle(fontFamily = Sans, color = c.text, fontSize = 16.sp),
        cursorBrush = SolidColor(c.accent),
        decorationBox = { inner -> if (query.isEmpty()) HudText("SEARCH APPS", color = c.textDim, size = 13.sp); inner() },
    )
    LazyColumn(Modifier.padding(top = Space.s)) {
        items(results, key = { it.key }) { app ->
            Row(Modifier.fillMaxWidth().clickable { onPick(app) }.heightIn(min = 52.dp).padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(app, 34.dp)
                Spacer(Modifier.width(Space.m))
                BasicText(app.label, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
            }
        }
    }
}

/** Draw the new gesture three times (all kept as templates) or pick one of the built-in letters. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawTrainer(app: AppInfo, existing: List<GestureAssignment>, onDone: () -> Unit) {
    val c = LocalArc.current
    val samples = remember { mutableStateListOf<List<Pt>>() }
    var warning by remember { mutableStateOf<String?>(null) }
    val repo = LocalIconLoader.current
    val apps by repo.apps.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIconImage(app, 30.dp)
        Spacer(Modifier.width(Space.s))
        BasicText(app.label, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
        Spacer(Modifier.weight(1f))
        HudText("${samples.size}/3", color = c.accent, size = 14.sp)
    }
    HudText(warning ?: "Draw the same shape 3 times", Modifier.padding(vertical = Space.s), color = if (warning != null) c.danger else c.textDim, size = 11.sp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).border(1.dp, c.accent.copy(alpha = .5f), Shapes.m),
    ) {
        DrawSurface(Modifier.fillMaxSize()) { stroke ->
            // Warn when the new gesture would be confused with one already assigned to another app.
            val clash = Gestures.bestMatch(stroke, existing)
            if (samples.isEmpty() && clash != null && clash.score >= 0.85f) {
                val other = apps.firstOrNull { it.key == clash.assignment.appKey }?.label ?: "another app"
                warning = "Too similar to the gesture for $other. Try a different shape."
                return@DrawSurface
            }
            warning = null
            samples += stroke
            if (samples.size == 3) {
                Gestures.addCustom(app.key, samples.toList())
                onDone()
            }
        }
    }
    SectionLabel("OR USE A LETTER")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        for (ch in LetterTemplates.raw.keys.sorted()) {
            HudChip(ch.toString(), color = c.text) {
                Gestures.addLetter(app.key, ch)
                onDone()
            }
        }
    }
}
