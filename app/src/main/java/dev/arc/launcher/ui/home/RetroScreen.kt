@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.CalendarContract
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.Habit
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalIconLoader
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import androidx.compose.runtime.CompositionLocalProvider

/** Retro Deck palettes: a calm two-colour "dumb phone" look, independent of the neon themes. */
private data class RetroPalette(val name: String, val bg: Color, val ink: Color) {
    val isDark get() = bg.luminance() < ink.luminance()
}

private val RetroPalettes = listOf(
    RetroPalette("SAGE", Color(0xFFC9CFB4), Color(0xFF1E2116)),
    RetroPalette("BROWN", Color(0xFF2A1B0E), Color(0xFFF2C14E)),
    RetroPalette("PAPER", Color(0xFFF4F4EF), Color(0xFF111111)),
)

private const val PIXEL_GRID = 20

/** 20×20 one-colour glyphs, drawn scaled up with nearest-neighbour for crisp pixels. */
private object PixelIcons {
    private val cache = LruCache<String, ImageBitmap>(240)

    fun cached(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bmp: ImageBitmap) {
        cache.put(key, bmp)
    }

    /**
     * Themed monochrome layers: inked where opaque. Full-colour icons: the glyph is usually the
     * minority tone inside the icon, so ink whichever of the darker/lighter sets is smaller.
     */
    fun pixelate(src: Bitmap, monochrome: Boolean): ImageBitmap {
        val small = Bitmap.createScaledBitmap(src, PIXEL_GRID, PIXEL_GRID, true)
        val px = IntArray(PIXEL_GRID * PIXEL_GRID)
        small.getPixels(px, 0, PIXEL_GRID, 0, 0, PIXEL_GRID, PIXEL_GRID)
        val ink = BooleanArray(px.size)
        if (monochrome) {
            for (i in px.indices) ink[i] = (px[i] ushr 24) > 110
        } else {
            val lum = FloatArray(px.size) { i ->
                val c = px[i]
                (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF))
            }
            val opaque = px.indices.filter { (px[it] ushr 24) > 128 }
            val mean = if (opaque.isEmpty()) 128f else opaque.map { lum[it] }.average().toFloat()
            val dark = opaque.filter { lum[it] < mean - 10f }
            val light = opaque.filter { lum[it] > mean + 10f }
            val glyph = listOf(dark, light).filter { it.size >= 12 }.minByOrNull { it.size }
            if (glyph != null) {
                glyph.forEach { ink[it] = true }
            } else {
                // Flat icon: draw its outline instead.
                for (i in opaque) {
                    val x = i % PIXEL_GRID
                    val y = i / PIXEL_GRID
                    val edge = listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1).any { (nx, ny) ->
                        nx !in 0 until PIXEL_GRID || ny !in 0 until PIXEL_GRID || (px[ny * PIXEL_GRID + nx] ushr 24) <= 128
                    }
                    ink[i] = edge
                }
            }
        }
        val out = IntArray(px.size) { if (ink[it]) android.graphics.Color.WHITE else 0 }
        return Bitmap.createBitmap(out, PIXEL_GRID, PIXEL_GRID, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

private data class DayEvent(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean)

/** Up to three events still ahead today. */
private fun queryTodayEvents(ctx: Context): List<DayEvent> {
    val now = System.currentTimeMillis()
    val endOfDay = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
    }.timeInMillis
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, now - 12 * 60 * 60 * 1000L)
        ContentUris.appendId(it, endOfDay)
    }.build()
    val projection = arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
    )
    return runCatching {
        ctx.contentResolver.query(
            uri, projection, "${CalendarContract.Instances.END} >= ?", arrayOf(now.toString()),
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            buildList {
                while (c.moveToNext() && size < 3) {
                    add(DayEvent(c.getLong(0), c.getString(1).orEmpty().ifBlank { "(No title)" }, c.getLong(2), c.getLong(3), c.getInt(4) == 1))
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())
}

private fun hasPermission(ctx: Context, permission: String) =
    ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

/** "12:00p", "2:30p". */
private fun shortTime(millis: Long): String {
    val s = SimpleDateFormat("h:mma", Locale.US).format(Date(millis)).lowercase(Locale.US)
    return s.dropLast(1)
}

private fun cityName(): String =
    TimeZone.getDefault().id.substringAfterLast('/').replace('_', ' ').uppercase(Locale.getDefault())

/**
 * RETRO DECK: a calm, monochrome "dumb phone" home with steps, the longest screen-free break,
 * today's agenda, daily habits and a pixel-icon grid. No ambient animation at all.
 */
@Composable
fun RetroScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(Unit) {
        Wellbeing.init(ctx)
        Wellbeing.startScreenTracking(ctx)
    }
    // init() runs in a LaunchedEffect; make sure flows below read initialised data on first frame.
    remember { Wellbeing.init(ctx) }

    val element = LocalArc.current.element
    val paletteChoice by Wellbeing.retroPalette.collectAsStateWithLifecycle()
    val palette = RetroPalettes.getOrNull(paletteChoice) ?: when (element) {
        Element.Fire, Element.Matrix -> RetroPalettes[1]
        Element.Ice, Element.Air -> RetroPalettes[2]
        else -> RetroPalettes[0]
    }
    val enterTick by vm.homeEnter.collectAsStateWithLifecycle()
    LaunchedEffect(enterTick) { Wellbeing.refreshDay() }

    val arcApps by vm.arcApps.collectAsStateWithLifecycle()
    val all by vm.visibleApps.collectAsStateWithLifecycle()
    val apps = remember(arcApps, all) {
        val first = arcApps.take(12)
        val keys = first.mapTo(HashSet()) { it.key }
        first + all.filterNot { it.key in keys }
    }
    var editingHabits by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(palette.bg)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Space.gutter),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { TopRow(palette, onExit = { vm.overlay.value = Overlay.Exit }) }
                item(span = { GridItemSpan(maxLineSpan) }) { InfoRow(palette) }
                item(span = { GridItemSpan(maxLineSpan) }) { TodayBlock(palette) }
                item(span = { GridItemSpan(maxLineSpan) }) { HabitsBlock(palette, onEdit = { editingHabits = true }) }
                items(apps, key = { it.key }) { app ->
                    PixelApp(
                        app = app,
                        palette = palette,
                        onLaunch = { bounds -> vm.launch(view, app, bounds) },
                        onLongPress = {
                            Haptics.longPress(view, vm.prefs.haptics.value)
                            vm.actionTarget.value = app
                        },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(Space.s)) }
            }
            Footer(
                p = palette,
                onSettings = { vm.overlay.value = Overlay.Settings },
                onApps = { vm.overlay.value = Overlay.Search },
                onPalette = {
                    val current = RetroPalettes.indexOf(palette)
                    Wellbeing.setRetroPalette((current + 1) % RetroPalettes.size)
                },
            )
        }
        if (editingHabits) HabitEditor(palette) { editingHabits = false }
    }
}

@Composable
private fun rt(size: TextUnit = 13.sp, weight: FontWeight = FontWeight.Bold, color: Color, decoration: TextDecoration? = null) =
    TextStyle(fontFamily = Mono, fontSize = size, fontWeight = weight, color = color, letterSpacing = 0.sp, textDecoration = decoration)

@Composable
private fun TopRow(p: RetroPalette, onExit: () -> Unit) {
    val now by rememberMinuteClock()
    val battery by rememberBattery()
    val date = remember(now) { SimpleDateFormat("EEE MMM d", Locale.getDefault()).format(Date(now)) }
    Row(Modifier.fillMaxWidth().padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            date,
            Modifier.background(p.ink).padding(horizontal = Space.s, vertical = Space.xs),
            style = rt(13.sp, color = p.bg),
        )
        Spacer(Modifier.width(Space.m))
        BatteryGlyph(battery.first, battery.second, p.ink)
        Spacer(Modifier.width(Space.s))
        BasicText("—°", style = rt(12.sp, FontWeight.Medium, p.ink))
        Spacer(Modifier.weight(1f))
        // The shared STYLE / ⋯ row, re-skinned: a dark plate keeps its light text readable on any palette.
        val dark = if (p.isDark) p.bg else p.ink
        val light = if (p.isDark) p.ink else p.bg
        CompositionLocalProvider(
            LocalArc provides ArcColors(accent = light, bg = dark),
            LocalGlass provides false,
        ) {
            Box(Modifier.background(dark, RoundedCornerShape(10.dp)).padding(Space.xs)) {
                StockButton(onClick = onExit)
            }
        }
    }
}

@Composable
private fun BatteryGlyph(level: Int, charging: Boolean, ink: Color) {
    Canvas(
        Modifier
            .size(26.dp, 12.dp)
            .semantics { contentDescription = if (level < 0) "Battery unknown" else "Battery $level percent${if (charging) ", charging" else ""}" },
    ) {
        val stroke = 1.5.dp.toPx()
        val nub = 2.dp.toPx()
        drawRect(ink, topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - nub - stroke, size.height - stroke), style = Stroke(stroke))
        drawRect(ink, topLeft = Offset(size.width - nub, size.height * .3f), size = Size(nub, size.height * .4f))
        val inner = size.width - nub - stroke * 4
        val frac = (level.coerceIn(0, 100)) / 100f
        drawRect(ink, topLeft = Offset(stroke * 2, stroke * 2), size = Size(inner * frac, size.height - stroke * 4))
    }
}

@Composable
private fun InfoRow(p: RetroPalette) {
    val ctx = LocalContext.current
    val now by rememberMinuteClock()
    val steps by Wellbeing.stepsToday.collectAsStateWithLifecycle()
    val longest by Wellbeing.longestBreakMs.collectAsStateWithLifecycle()
    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    var stepsGranted by remember { mutableStateOf(!needsPermission || hasPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION)) }
    val request = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { stepsGranted = it }
    val sensor = remember { ctx.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }

    // Step counter is a low-power, on-change sensor; listen only while this screen is composed AND started
    // (an app in front of the launcher gets no sensor wake-ups on its behalf).
    LifecycleStartEffect(stepsGranted, sensor) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) = Wellbeing.onStepCounter(event.values[0].toLong())
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }
        if (stepsGranted && sensor != null) sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        onStopOrDispose { sm?.unregisterListener(listener) }
    }

    val time = remember(now) {
        SimpleDateFormat("h:mm", Locale.getDefault()).format(Date(now)) +
            SimpleDateFormat("a", Locale.US).format(Date(now)).lowercase(Locale.US).take(1)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        InfoCell(p, cityName(), time, Modifier.weight(1f))
        val stepsValue = when {
            sensor == null -> "N/A"
            !stepsGranted -> "TAP TO\nENABLE"
            else -> steps?.let { "%,d".format(it) } ?: "…"
        }
        InfoCell(
            p, "STEPS", stepsValue,
            Modifier
                .weight(1f)
                .then(
                    if (!stepsGranted && sensor != null && needsPermission) {
                        Modifier.clickable(onClickLabel = "Allow step counting") { request.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
                    } else Modifier
                ),
        )
        InfoCell(p, "LONGEST BREAK", Wellbeing.formatDuration(longest), Modifier.weight(1f))
    }
}

@Composable
private fun InfoCell(p: RetroPalette, label: String, value: String, modifier: Modifier) {
    Column(
        modifier
            .fillMaxHeight()
            .border(1.5.dp, p.ink)
            .padding(horizontal = Space.xs, vertical = Space.s)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(label, style = rt(9.sp, FontWeight.Medium, p.ink).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Space.xs))
        BasicText(value, style = rt(15.sp, color = p.ink).copy(textAlign = TextAlign.Center), maxLines = 2)
    }
}

@Composable
private fun SectionBox(p: RetroPalette, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().border(1.5.dp, p.ink).padding(Space.m)) { content() }
}

@Composable
private fun SectionHeader(p: RetroPalette, title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = Space.s).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, style = rt(10.sp, FontWeight.Medium, p.ink.copy(alpha = .7f)))
        Spacer(Modifier.weight(1f))
        if (trailing != null) BasicText(trailing, style = rt(10.sp, FontWeight.Medium, p.ink.copy(alpha = .7f)))
    }
}

@Composable
private fun TodayBlock(p: RetroPalette) {
    val ctx = LocalContext.current
    val now by rememberMinuteClock()
    var granted by remember { mutableStateOf(hasPermission(ctx, Manifest.permission.READ_CALENDAR)) }
    val request = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { granted = it }
    val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.CALENDAR)
    val events by produceState(emptyList<DayEvent>(), granted, now) {
        value = if (granted) withContext(Dispatchers.IO) { queryTodayEvents(ctx) } else emptyList()
    }
    SectionBox(p) {
        SectionHeader(p, "TODAY")
        when {
            !granted -> RetroRow(p, "▸ ALLOW CALENDAR", onClick = { consent.ask { request.launch(Manifest.permission.READ_CALENDAR) } })
            events.isEmpty() -> BasicText("Nothing else scheduled", Modifier.padding(vertical = Space.xs), style = rt(13.sp, FontWeight.Medium, p.ink.copy(alpha = .7f)))
            else -> events.forEach { ev ->
                val time = if (ev.allDay) "all day" else shortTime(ev.begin)
                RetroRow(p, "$time  ${ev.title}", onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, ev.id))
                                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, ev.begin)
                                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ev.end)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                })
            }
        }
    }
}

@Composable
private fun RetroRow(p: RetroPalette, text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(text, Modifier.weight(1f), style = rt(13.sp, FontWeight.Medium, p.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("·", style = rt(13.sp, color = p.ink))
    }
}

@Composable
private fun HabitsBlock(p: RetroPalette, onEdit: () -> Unit) {
    val habits by Wellbeing.habits.collectAsStateWithLifecycle()
    val done = habits.count { it.done }
    SectionBox(p) {
        SectionHeader(p, "HABITS", if (habits.isEmpty()) null else "$done of ${habits.size}")
        if (habits.isEmpty()) {
            RetroRow(p, "+ ADD A HABIT", onClick = onEdit)
        }
        habits.forEach { habit -> HabitRow(p, habit, onEdit) }
    }
}

@Composable
private fun HabitRow(p: RetroPalette, habit: Habit, onEdit: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .combinedClickable(
                onClickLabel = if (habit.done) "Mark not done" else "Mark done",
                onLongClickLabel = "Edit habits",
                onLongClick = onEdit,
                onClick = { Wellbeing.toggleHabit(habit.id) },
            )
            .semantics(mergeDescendants = true) {
                role = Role.Checkbox
                stateDescription = if (habit.done) "Done" else "Not done"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val s = 1.5.dp.toPx()
            drawRect(p.ink, topLeft = Offset(s / 2, s / 2), size = Size(size.width - s, size.height - s), style = Stroke(s))
            if (habit.done) {
                val inset = 4.dp.toPx()
                drawRect(p.ink, topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset))
            }
        }
        Spacer(Modifier.width(Space.m))
        BasicText(
            habit.name,
            Modifier.weight(1f),
            style = rt(13.sp, FontWeight.Medium, p.ink.copy(alpha = if (habit.done) .55f else 1f), if (habit.done) TextDecoration.LineThrough else null),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HabitEditor(p: RetroPalette, onClose: () -> Unit) {
    val habits by Wellbeing.habits.collectAsStateWithLifecycle()
    val names = remember { mutableStateListOf<Pair<String, String>>().apply { addAll(habits.map { it.id to it.name }) } }
    var newName by remember { mutableStateOf("") }
    Dialog(onDismissRequest = {
        names.forEach { (id, name) -> Wellbeing.renameHabit(id, name) }
        onClose()
    }) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .background(p.bg)
                .border(2.dp, p.ink)
                .padding(Space.l),
        ) {
            SectionHeader(p, "EDIT HABITS", "${names.size} of ${Wellbeing.MAX_HABITS}")
            names.forEachIndexed { i, (id, name) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = name,
                        onValueChange = { names[i] = id to it.take(40) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "Habit name" },
                        singleLine = true,
                        textStyle = rt(14.sp, FontWeight.Medium, p.ink),
                        cursorBrush = SolidColor(p.ink),
                    )
                    BasicText(
                        "✕",
                        Modifier
                            .size(48.dp)
                            .clickable(onClickLabel = "Delete habit") {
                                Wellbeing.deleteHabit(id)
                                names.removeAt(i)
                            }
                            .padding(Space.m),
                        style = rt(16.sp, color = p.ink).copy(textAlign = TextAlign.Center),
                    )
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.ink.copy(alpha = .3f)))
            }
            if (names.size < Wellbeing.MAX_HABITS) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (newName.isEmpty()) BasicText("New habit…", style = rt(14.sp, FontWeight.Medium, p.ink.copy(alpha = .5f)))
                        BasicTextField(
                            value = newName,
                            onValueChange = { newName = it.take(40) },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "New habit name" },
                            singleLine = true,
                            textStyle = rt(14.sp, FontWeight.Medium, p.ink),
                            cursorBrush = SolidColor(p.ink),
                        )
                    }
                    BasicText(
                        "+ ADD",
                        Modifier
                            .clickable(onClickLabel = "Add habit") {
                                if (newName.isNotBlank()) {
                                    Wellbeing.addHabit(newName)
                                    names.clear()
                                    names.addAll(Wellbeing.habits.value.map { it.id to it.name })
                                    newName = ""
                                }
                            }
                            .padding(Space.m),
                        style = rt(13.sp, color = p.ink),
                    )
                }
            }
            Spacer(Modifier.height(Space.m))
            BasicText(
                "DONE",
                Modifier
                    .fillMaxWidth()
                    .background(p.ink)
                    .clickable(onClickLabel = "Save habits") {
                        names.forEach { (id, name) -> Wellbeing.renameHabit(id, name) }
                        onClose()
                    }
                    .padding(Space.m),
                style = rt(14.sp, color = p.bg).copy(textAlign = TextAlign.Center),
            )
        }
    }
}

@Composable
private fun PixelApp(app: AppInfo, palette: RetroPalette, onLaunch: (Rect?) -> Unit, onLongPress: () -> Unit) {
    val loader = LocalIconLoader.current
    val px = with(LocalDensity.current) { 64.dp.roundToPx() }
    val glyph by produceState(PixelIcons.cached(app.key), app.key) {
        if (value != null) return@produceState
        val icon = loader.loadIcon(app, mono = true, px = px) ?: return@produceState
        value = withContext(Dispatchers.Default) {
            PixelIcons.pixelate(icon.bitmap.asAndroidBitmap(), icon.monochrome).also { PixelIcons.put(app.key, it) }
        }
    }
    val bounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    val tint = remember(palette.ink) { ColorFilter.tint(palette.ink) }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = "Open",
                onLongClickLabel = "App options",
                onLongClick = onLongPress,
                onClick = {
                    val b = bounds[0]
                    onLaunch(b?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) })
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = app.label }
            .padding(vertical = Space.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(36.dp).onGloballyPositioned { bounds[0] = it.boundsInRoot() }) {
            val g = glyph
            if (g == null) {
                drawRect(palette.ink.copy(alpha = .25f), style = Stroke(1.5.dp.toPx()))
            } else {
                drawImage(
                    g,
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    colorFilter = tint,
                    filterQuality = FilterQuality.None,
                )
            }
        }
        Spacer(Modifier.height(Space.xs))
        BasicText(
            app.label,
            style = rt(11.sp, FontWeight.Medium, palette.ink).copy(textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Footer(p: RetroPalette, onSettings: () -> Unit, onApps: () -> Unit, onPalette: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FooterButton(p, "SETTINGS", onSettings)
        Spacer(Modifier.weight(1f))
        BasicText(
            "◑ ${p.name}",
            Modifier
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = "Change palette", onClick = onPalette)
                .padding(horizontal = Space.m, vertical = Space.m),
            style = rt(11.sp, FontWeight.Medium, p.ink.copy(alpha = .7f)),
        )
        MuseOrbInline(learn = false)
        Spacer(Modifier.weight(1f))
        FooterButton(p, "INFO", { dev.arc.launcher.ui.learn.LearnNav.open() }, description = "Learn and explore")
        Spacer(Modifier.width(Space.m))
        FooterButton(p, "APPS", onApps)
    }
}

@Composable
private fun FooterButton(p: RetroPalette, label: String, onClick: () -> Unit, description: String? = null) {
    Column(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; if (description != null) contentDescription = description }
            .padding(horizontal = Space.xs, vertical = Space.s),
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(label, style = rt(12.sp, color = p.ink))
        Spacer(Modifier.height(Space.xs))
        Box(Modifier.width(56.dp).height(3.dp).background(p.ink))
    }
}
