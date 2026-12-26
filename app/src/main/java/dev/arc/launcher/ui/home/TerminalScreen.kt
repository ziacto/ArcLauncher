@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.phase
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import android.graphics.Rect
import android.os.BatteryManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.theme.LocalArc
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import dev.arc.launcher.ui.theme.LocalIdle
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.Mono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

private val IndexLetters = ('A'..'Z').toList() + '#'

/** Built-in commands typed at the prompt. */
private val Commands = listOf("settings", "stock", "call", "learn")

/** Terminal home: boot banner, numbered favourites, A–Z index and a live-filtering command prompt. */
@Composable
fun TerminalScreen(vm: MainViewModel) {
    val all by vm.visibleApps.collectAsStateWithLifecycle()
    val favs by vm.favoriteApps.collectAsStateWithLifecycle()
    val ambient by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
    val enterTick by vm.homeEnter.collectAsStateWithLifecycle()
    val c = LocalArc.current
    val glass = LocalGlass.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    var query by remember { mutableStateOf("") }
    var letter by remember { mutableStateOf<Char?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    // Battery: a focused text field blinks its cursor forever. Once ARC is idle and the keyboard is
    // closed, drop focus so the prompt shows the static block cursor and home renders nothing.
    val idle by LocalIdle.current
    val imeOpen = WindowInsets.isImeVisible
    LaunchedEffect(idle, imeOpen) {
        if (idle && !imeOpen && focused) focusManager.clearFocus()
    }

    // Coming back home: drop any half-typed query and put the keyboard away.
    LaunchedEffect(enterTick) {
        query = ""
        letter = null
        focusManager.clearFocus()
        keyboard?.hide()
    }

    val list: List<AppInfo> = remember(query, letter, all, favs) {
        when {
            query.isNotBlank() -> AppSearch.rank(all, query)
            letter != null -> all.filter { it.letter == letter }
            else -> favs.ifEmpty { all }
        }
    }

    fun launch(app: AppInfo, bounds: Rect?) = vm.launch(view, app, bounds)

    fun submit() {
        when (query.trim().lowercase(Locale.ROOT)) {
            "settings" -> vm.overlay.value = Overlay.Settings
            "stock" -> vm.overlay.value = Overlay.Exit
            "call" -> Actions.openDialer(ctx)
            "learn", "info", "wiki" -> dev.arc.launcher.ui.learn.LearnNav.open()
            else -> list.firstOrNull()?.let { launch(it, null) }
                ?: run { if (query.isNotBlank()) Actions.webSearch(ctx, query) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val center = Offset(constraints.maxWidth / 2f, constraints.maxHeight * .4f)
        HudBackground(center, ambient)

        Column(
            Modifier
                .fillMaxSize()
                .readableWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = Space.gutter),
        ) {
            BootBanner(appCount = all.size, enterTick = enterTick, modifier = Modifier.padding(top = Space.titleRow + Space.xs))

            val heading = when {
                query.isNotBlank() -> "// QUERY \"${query.trim()}\" [${list.size}]"
                letter != null -> "// INDEX $letter [${list.size}]"
                favs.isNotEmpty() -> "// FAVORITES [${list.size}]"
                else -> "// ALL APPS [${list.size}]"
            }
            HudText(heading, Modifier.padding(top = Space.m, bottom = Space.xs), color = c.accent, size = 11.sp, spacing = 2.sp)

            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(list, key = { _, app -> app.key }) { i, app ->
                    TerminalRow(
                        index = i,
                        app = app,
                        best = i == 0 && query.isNotBlank(),
                        onLaunch = { bounds -> launch(app, bounds) },
                        onLongPress = {
                            Haptics.longPress(view, vm.prefs.haptics.value)
                            vm.actionTarget.value = app
                        },
                    )
                }
            }

            HudText("// INDEX", Modifier.padding(top = Space.s, bottom = Space.xs), color = c.textDim, size = 10.sp, spacing = 2.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (ch in IndexLetters) {
                    val on = ch == letter
                    HudText(
                        ch.toString(),
                        Modifier
                            .background(if (on) c.accent.copy(alpha = .22f) else Color.Transparent, RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) {
                                query = ""
                                letter = if (on) null else ch
                            }
                            .semantics { contentDescription = if (ch == '#') "Other apps" else "Apps starting with $ch"; selected = on }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        color = if (on) c.accent else c.text.copy(alpha = .8f),
                        size = 12.sp,
                        weight = FontWeight.Bold,
                        spacing = 0.sp,
                    )
                }
            }

            // Prompt: tap to type; filters live, Enter launches the best match or runs a command.
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = Space.s, bottom = Space.m)
                    .then(if (glass) Modifier.liquidGlass(shape, c) else Modifier.background(c.surface, shape))
                    .clickable(interactionSource = null, indication = null) {
                        focus.requestFocus()
                        keyboard?.show()
                    }
                    .padding(horizontal = Space.l, vertical = Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudText("user@arc ~ $", color = c.accent, size = 13.sp, spacing = 0.sp)
                Spacer(Modifier.width(Space.m))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty() && !focused) BlinkCursor(ambient)
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            if (it.isNotEmpty()) letter = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { focused = it.isFocused },
                        singleLine = true,
                        textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Mono),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                    )
                }
                if (query.isNotEmpty()) {
                    HudText("✕", Modifier.clickable(onClickLabel = "Clear") { query = "" }.semantics { contentDescription = "Clear query" }.padding(start = 8.dp), color = c.textDim, size = 14.sp)
                }
            }
            val hint = Commands.firstOrNull { query.isNotBlank() && it.startsWith(query.trim().lowercase(Locale.ROOT)) }
            if (hint != null) {
                HudText("⏎ run: $hint", Modifier.padding(bottom = 8.dp), color = c.accent, size = 11.sp)
            }
        }

        CrtOverlay(ambient)
        StockButton({ vm.overlay.value = Overlay.Exit }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(10.dp))
        // Above the A–Z index and the prompt.
        MuseOrbSlot(above = 150.dp)
    }
}

/** Boot lines typed out once per home entry; a single Animatable drives the visible character count. */
@Composable
private fun BootBanner(appCount: Int, enterTick: Int, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(enterTick) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(650, easing = LinearEasing))
    }
    val now = remember(enterTick) { System.currentTimeMillis() }
    val battery = remember(enterTick) {
        ctx.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("EEE dd MMM yyyy", Locale.getDefault()).format(Date(now)).uppercase() }
    val lines = listOf(
        "ARC//OS v0.1 :: LINK ESTABLISHED" to c.accent,
        "user@arc ~ \$ status" to c.textDim,
        "  TIME  $time   $date" to c.text,
        "  PWR   ${if (battery < 0) "--" else "$battery%"}   APPS $appCount" to c.text,
    )
    val total = lines.sumOf { it.first.length }

    Column(modifier) {
        var used = 0
        for ((text, color) in lines) {
            val before = used
            used += text.length
            // The reveal is a clip on the line's own layer (monospace: the width fraction is the character count), so
            // the Animatable is read in the draw phase only and typing never recomposes the banner.
            HudText(
                text, Modifier.graphicsLayer().drawWithContent {
                    val shown = (progress.value * total).roundToInt()
                    val take = (shown - before).coerceIn(0, text.length)
                    if (take > 0) clipRect(right = size.width * take / text.length) { this@drawWithContent.drawContent() }
                },
                color = color, size = 13.sp, spacing = .5.sp,
            )
        }
        TelemetryLine(Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun TerminalRow(
    index: Int,
    app: AppInfo,
    best: Boolean,
    onLaunch: (Rect?) -> Unit,
    onLongPress: () -> Unit,
) {
    val c = LocalArc.current
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    val r = coords[0]?.boundsInRoot()
                    onLaunch(r?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) })
                },
                onLongClick = onLongPress,
                onClickLabel = "Open",
                onLongClickLabel = "App options",
            )
            .semantics(mergeDescendants = true) {}
            .background(if (best) c.accent.copy(alpha = .12f) else Color.Transparent, RoundedCornerShape(6.dp))
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudText("[%02d]".format(index + 1), color = c.textDim, size = 12.sp, spacing = 0.sp)
        HudText(" ▸ ", color = c.accent, size = 12.sp, spacing = 0.sp)
        AppIconImage(app, 22.dp, Modifier.onGloballyPositioned { coords[0] = it })
        Spacer(Modifier.width(10.dp))
        HudText(app.label, Modifier.weight(1f), color = if (best) c.accent else c.text, size = 14.sp, spacing = .5.sp)
        if (best) HudText("⏎", color = c.accent, size = 12.sp)
    }
}

/** Block cursor; blink is read only in the draw phase. */
@Composable
private fun BlinkCursor(ambient: Boolean) {
    val c = LocalArc.current
    val clock = LocalAmbientTime.current
    Spacer(
        // Its own layer: the blink only re-records these 9×17dp, not the prompt row around it.
        Modifier.size(9.dp, 17.dp).graphicsLayer().drawBehind {
            // ~1s blink on the shared clock; solid when motion is off or the user is idle.
            val p = clock.phase(1.06f)
            val on = !ambient || p < .25f || p > .75f
            drawRect(c.accent.copy(alpha = if (on) .9f else 0f))
        }
    )
}

/** Faint CRT scanlines plus an occasional brightness flicker; draw-phase only. */
@Composable
private fun CrtOverlay(ambient: Boolean) {
    val c = LocalArc.current
    val clock = LocalAmbientTime.current
    val time = remember(ambient) { derivedPhase(clock, 8f, ambient, 0f) }
    Box(Modifier.fillMaxSize()) {
        // Scanlines never change: recorded once per size and replayed from the layer.
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawWithCache {
                val gap = 3.dp.toPx()
                val line = Color.Black.copy(alpha = .16f)
                onDrawBehind {
                    var y = 0f
                    while (y < size.height) {
                        drawRect(line, Offset(0f, y), Size(size.width, 1f))
                        y += gap
                    }
                }
            }
        )
        // Flicker and the rolling band are the only animated part, on their own layer.
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawBehind {
                // Brief flicker twice per 8s loop.
                val t = time.value
                val flicker = if (t in 0.31f..0.315f || t in 0.78f..0.786f) .06f else 0f
                if (flicker > 0f) drawRect(c.accent.copy(alpha = flicker))
                // Slow rolling bright band like an old CRT refresh.
                val bandY = t * size.height
                drawRect(c.accent.copy(alpha = .025f + .01f * sin(t * 40f)), Offset(0f, bandY), Size(size.width, 24.dp.toPx()))
            }
        )
    }
}
