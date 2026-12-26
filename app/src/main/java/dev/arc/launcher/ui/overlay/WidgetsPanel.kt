@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.Shapes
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.widgets.ArcWidgetHost
import dev.arc.launcher.ui.widgets.HostedAppWidget
import dev.arc.launcher.ui.widgets.HudWidget
import dev.arc.launcher.ui.widgets.NextEventWidget
import dev.arc.launcher.ui.widgets.NowPlayingWidget
import dev.arc.launcher.ui.widgets.QuickNoteWidget
import dev.arc.launcher.ui.widgets.SystemWidget
import dev.arc.launcher.ui.widgets.WorldClockWidget
import dev.arc.launcher.ui.widgets.WorldZones
import dev.arc.launcher.ui.widgets.appWidgetPickerItems
import dev.arc.launcher.ui.widgets.installedWidgetProviders
import dev.arc.launcher.ui.widgets.rememberAddAppWidget
import dev.arc.launcher.ui.widgets.zoneName

private val CardShape = Shapes.l

/** The ◧ WIDGETS panel: the user's widget stack plus an add-widget picker. */
@Composable
fun WidgetsPanel(visible: Boolean, vm: MainViewModel, ambient: Boolean, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
        val c = LocalArc.current
        val glass = LocalGlass.current
        val ctx = LocalContext.current
        val stack by vm.prefs.widgets.collectAsStateWithLifecycle()
        val note by vm.prefs.note.collectAsStateWithLifecycle()
        val zones by vm.prefs.worldZones.collectAsStateWithLifecycle()
        var picking by rememberSaveable { mutableStateOf(false) }
        var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
        val addAppWidget = rememberAddAppWidget { id -> vm.prefs.addWidget("aw:$id"); picking = false }

        // Registered after ArcApp's handler, so it wins while the picker is open.
        BackHandler(enabled = picking) { picking = false }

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
                SkinTitle(if (picking) "Add widget" else "Widgets", onClick = { if (picking) picking = false else onClose() })
                Spacer(Modifier.weight(1f))
                if (!picking) HudChip("+ ADD WIDGET") { picking = true; menuFor = null }
            }

            if (picking) {
                val providers = remember { installedWidgetProviders(ctx) }
                LazyColumn(Modifier.weight(1f).pageEdgeFade(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "hud-label") { SectionLabel("AI ANDY WIDGETS") }
                    items(HudWidget.entries, key = { it.id }) { w ->
                        val added = w.id in stack
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !added) { vm.prefs.addWidget(w.id); picking = false }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                HudText(w.title, color = if (added) c.textDim else c.text, size = 13.sp)
                                BasicText(w.pitch, Modifier.padding(top = 3.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp))
                            }
                            HudText(if (added) "ADDED" else "+ ADD", color = if (added) c.textDim else c.accent, size = 11.sp)
                        }
                    }
                    item(key = "aw-label") { SectionLabel("ANDROID WIDGETS [${providers.size}]") }
                    appWidgetPickerItems(providers, ctx, addAppWidget)
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Space.gap),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    if (stack.isEmpty()) {
                        item(key = "empty") {
                            BasicText(
                                "No widgets yet. Tap + ADD WIDGET for now playing, calendar, system gauges, world clocks, notes, or any Android widget.",
                                Modifier.padding(vertical = 24.dp),
                                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 14.sp),
                            )
                        }
                    }
                    items(stack, key = { it }) { id ->
                        WidgetCard(
                            id = id,
                            menuOpen = menuFor == id,
                            onMenu = { menuFor = if (menuFor == id) null else id },
                            canUp = stack.indexOf(id) > 0,
                            canDown = stack.indexOf(id) < stack.lastIndex,
                            onMove = { vm.prefs.moveWidget(id, it) },
                            onRemove = {
                                id.removePrefix("aw:").toIntOrNull()?.takeIf { id.startsWith("aw:") }?.let { ArcWidgetHost.delete(ctx, it) }
                                vm.prefs.removeWidget(id)
                                menuFor = null
                            },
                            editor = if (id == HudWidget.WorldClock.id) {
                                { ZoneEditor(zones) { vm.prefs.setWorldZones(it) } }
                            } else null,
                        ) {
                            when (HudWidget.of(id)) {
                                HudWidget.NowPlaying -> NowPlayingWidget(ambient)
                                HudWidget.Event -> NextEventWidget()
                                HudWidget.System -> SystemWidget()
                                HudWidget.WorldClock -> WorldClockWidget(zones)
                                HudWidget.Note -> QuickNoteWidget(note, vm.prefs::setNote)
                                null -> id.removePrefix("aw:").toIntOrNull()?.let { HostedAppWidget(it) }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/** Glass card with a header; ⋮ (or long-press on the header) opens move/remove controls. */
@Composable
private fun WidgetCard(
    id: String,
    menuOpen: Boolean,
    onMenu: () -> Unit,
    canUp: Boolean,
    canDown: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    editor: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    val ctx = LocalContext.current
    val title = remember(id) {
        HudWidget.of(id)?.title ?: id.removePrefix("aw:").toIntOrNull()?.let { wid ->
            ArcWidgetHost.manager(ctx).getAppWidgetInfo(wid)?.loadLabel(ctx.packageManager)?.uppercase()
        } ?: "WIDGET"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .glassSurface()
            .padding(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = onMenu, onLongClickLabel = "Widget options").padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(currentSkin().section(title), Modifier.weight(1f), color = c.accent, size = 11.sp, spacing = 2.sp)
            HudText("⋮", Modifier.clickable(role = Role.Button, onClick = onMenu).semantics { contentDescription = "$title widget options" }.padding(horizontal = 12.dp, vertical = 10.dp), color = c.text, size = 16.sp)
        }
        if (menuOpen) {
            FlowRow(
                Modifier.padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canUp) HudChip("▲ UP") { onMove(-1) }
                if (canDown) HudChip("▼ DOWN") { onMove(1) }
                HudChip("✕ REMOVE", color = c.danger, onClick = onRemove)
            }
            editor?.invoke()
        }
        content()
    }
}

/** Pick up to three cities for the world clock. */
@Composable
private fun ZoneEditor(selected: List<String>, onChange: (List<String>) -> Unit) {
    val c = LocalArc.current
    HudText("CITIES (UP TO 3)", Modifier.padding(bottom = 8.dp), color = c.textDim, size = 11.sp)
    FlowRow(
        Modifier.padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (zone in WorldZones) {
            val on = zone in selected
            HudChip(zoneName(zone), selected = on) {
                when {
                    on -> if (selected.size > 1) onChange(selected - zone)
                    selected.size < 3 -> onChange(selected + zone)
                    else -> onChange(selected.drop(1) + zone)
                }
            }
        }
    }
}
