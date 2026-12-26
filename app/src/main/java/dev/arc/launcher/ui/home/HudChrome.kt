package dev.arc.launcher.ui.home

import kotlin.math.roundToInt
import kotlin.math.ceil
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import dev.arc.launcher.ui.theme.Sans
import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.Type
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalReduceMotion
import dev.arc.launcher.ui.theme.PaletteMode
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.arc.launcher.ui.ElementalLayer
import dev.arc.launcher.data.BatteryEstimator
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.FocusRules
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.theme.LocalIdle
import dev.arc.launcher.ui.theme.Occasion
import dev.arc.launcher.data.NewYearCountdown
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.LiquidBackdrop
import dev.arc.launcher.ui.theme.rememberSafeFrame
import dev.arc.launcher.ui.theme.screenBrackets
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.phase
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Clock, then a plain date line (with the next calendar event when calendar access is already granted) and a
 * calm row of tinted glyphs: battery, storage, network. The Terminal skin keeps the original HUD readout.
 */
@Composable
fun HudHeader(modifier: Modifier = Modifier, ambient: Boolean = true, onClock: () -> Unit, onDate: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val now by rememberMinuteClock()
    val battery by rememberBattery()
    val is24 = DateFormat.is24HourFormat(ctx)
    val time = remember(now, is24) { SimpleDateFormat(if (is24) "HH:mm" else "h:mm", Locale.getDefault()).format(Date(now)) }
    val terminal = currentSkin().kind == SkinKind.TERMINAL
    val eta by BatteryEstimator.state.collectAsStateWithLifecycle()

    // Type tiers: the clock, then the date line, then telemetry (dimmed) — gaps on the Space scale.
    Column(modifier.statusBarsPadding().padding(start = Space.xl, top = Space.m)) {
        GlitchClock(time, ambient, onClock)
        if (terminal) {
            val date = remember(now) { SimpleDateFormat("EEE dd MMM", Locale.getDefault()).format(Date(now)).uppercase() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudText(date, Modifier.clickable(interactionSource = null, indication = null, onClick = onDate), color = c.accent, size = 12.sp)
                HudText("  //  ", color = c.textDim)
                val (level, charging) = battery
                HudText(if (level < 0) "PWR --" else "PWR $level%${if (charging) " +" else ""}")
                val etaText = when {
                    eta.charging && eta.level >= 100 -> " · FULL"
                    eta.charging -> eta.minutesToFull?.let { " · FULL IN ${BatteryEstimator.format(it)}" }
                    else -> eta.minutesLeft?.let { " · ≈${BatteryEstimator.format(it)} LEFT" } ?: " · ESTIMATING…"
                }
                if (etaText != null) HudText(etaText, color = c.textDim)
            }
            PowerBar(battery.first, Modifier.padding(top = Space.s).size(156.dp, 4.dp))
            TelemetryLine(Modifier.padding(top = Space.s))
        } else {
            val event by rememberNextEvent()
            PlainDateLine(now, is24, event, onDate)
            val plainEta = when {
                eta.charging && eta.level >= 100 -> null
                eta.charging -> eta.minutesToFull?.let { "full in ${BatteryEstimator.format(it).lowercase()}" }
                else -> eta.minutesLeft?.let { "${BatteryEstimator.format(it).lowercase()} left" }
            }
            val telemetry by rememberTelemetry(full = false)
            PlainTelemetryRow(battery, plainEta, telemetry, Modifier.padding(top = Space.s))
        }
        // Focus readout: only while Focus is on (manually or by schedule); re-checked each minute.
        val focusOn by Focus.enabled.collectAsStateWithLifecycle()
        val focusSched by Focus.scheduleOn.collectAsStateWithLifecycle()
        val focusMs by Focus.todayMs.collectAsStateWithLifecycle()
        if (remember(now, focusOn, focusSched) { Focus.isActive() }) {
            Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Image(rememberVectorPainter(ArcIcons.Hourglass), null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(c.accent))
                HudText(" FOCUS · ${FocusRules.format(focusMs)} today", color = c.accent, size = 11.sp)
            }
        }
        if (c.occasion == Occasion.NewYear) NewYearCountdownLine(now, Modifier.padding(top = Space.s))
    }
}

/** "Fri, 25 Dec · 10:30 Standup": the date in body text, the next event dimmed after it. Tapping opens the calendar. */
@Composable
private fun PlainDateLine(now: Long, is24: Boolean, event: NextEvent?, onDate: () -> Unit) {
    val c = LocalArc.current
    val date = remember(now) {
        val locale = Locale.getDefault()
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(Date(now))
    }
    val eventText = remember(event, now, is24) { event?.let { nextEventLabel(it, now, is24) } }
    val base = Type.Label.copy(fontSize = 14.sp, shadow = textHalo())
    Row(
        Modifier
            .padding(top = Space.xs)
            .clickable(interactionSource = null, indication = null, onClickLabel = "Open calendar", onClick = onDate),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(date, style = base.copy(color = c.text.copy(alpha = .88f)), maxLines = 1)
        if (eventText != null) {
            BasicText(
                "  ·  $eventText",
                Modifier.widthIn(max = 230.dp),
                style = base.copy(color = c.textDim, fontWeight = FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Battery (with a bolt while charging), storage and network as small tinted glyphs + values in calm textDim.
 * [battery] null leaves it out (screens that show power elsewhere); [data] null holds the row's height until
 * the first off-main reading lands, so nothing jumps.
 */
@Composable
internal fun PlainTelemetryRow(
    battery: Pair<Int, Boolean>?,
    eta: String?,
    data: Telemetry?,
    modifier: Modifier = Modifier,
    color: Color = LocalArc.current.textDim,
) {
    val style = Type.Label.copy(color = color, fontSize = 12.sp, fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum")
    val tint = remember(color) { ColorFilter.tint(color) }
    val description = telemetryDescription(battery?.first, battery?.second ?: false, data?.storagePct, data?.net)
    Row(
        modifier
            // A minimum, not a fixed height: at large font scales the readout grows instead of clipping its text.
            .heightIn(min = 18.dp)
            .clearAndSetSemantics { if (description.isNotEmpty()) contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun Glyph(icon: ImageVector, size: androidx.compose.ui.unit.Dp = 14.dp) =
            Image(rememberVectorPainter(icon), null, Modifier.size(size), colorFilter = tint)

        var first = true
        @Composable
        fun Group(content: @Composable () -> Unit) {
            if (!first) Spacer(Modifier.width(Space.m))
            first = false
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) { content() }
        }
        // Unknown level (no battery broadcast yet): leave the group out rather than show a placeholder.
        if (battery != null && battery.first >= 0) {
            val (level, charging) = battery
            Group {
                Glyph(ArcIcons.BatteryFull)
                BasicText("$level%", style = style)
                if (charging) Glyph(ArcIcons.Bolt, 12.dp)
                if (eta != null) BasicText("· $eta", style = style)
            }
        }
        if (data != null) {
            Group {
                Glyph(ArcIcons.Storage, 13.dp)
                BasicText("${data.storagePct}%", style = style)
            }
            Group {
                when (data.net) {
                    "WIFI" -> Glyph(ArcIcons.Wifi)
                    "CELL" -> Glyph(ArcIcons.Cell)
                    "OFFLINE" -> Image(rememberVectorPainter(ArcIcons.Wifi), null, Modifier.size(14.dp).graphicsLayer { alpha = .4f }, colorFilter = tint)
                    else -> Glyph(ArcIcons.Globe, 13.dp)
                }
                BasicText(netLabel(data.net), style = style)
            }
        }
    }
}

internal fun netLabel(net: String): String = when (net) {
    "WIFI" -> "Wi-Fi"
    "CELL" -> "Mobile"
    "ETH" -> "Ethernet"
    "OFFLINE" -> "Offline"
    else -> "Online"
}

/** What TalkBack reads for the plain telemetry row, e.g. "Battery 100 percent, charging. Storage 34 percent used. Wi-Fi". */
internal fun telemetryDescription(level: Int?, charging: Boolean, storagePct: Int?, net: String?): String = buildList {
    if (level != null && level >= 0) add("Battery $level percent" + if (charging) ", charging" else "")
    if (storagePct != null) add("Storage $storagePct percent used")
    if (net != null) add(if (net == "OFFLINE") "Offline" else netLabel(net))
}.joinToString(". ")

internal data class NextEvent(val title: String, val begin: Long, val end: Long)

/** "10:30 Standup", "Tomorrow 09:00 Dentist", or "Now: Standup" while it's running. */
internal fun nextEventLabel(e: NextEvent, now: Long, is24: Boolean): String {
    val title = e.title.ifBlank { "Event" }
    if (e.begin <= now) return "Now: $title"
    val at = SimpleDateFormat(if (is24) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(e.begin))
    val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val day = java.time.Instant.ofEpochMilli(e.begin).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return if (day == today) "$at $title" else "Tomorrow $at $title"
}

/** Last answer, so re-entering home shows the event at once while the refresh runs. */
@Volatile private var nextEventCache: NextEvent? = null

/**
 * Next timed event today or tomorrow, only if READ_CALENDAR is already granted (never requested here).
 * Queried on Dispatchers.IO on every resume and then once a minute while resumed.
 */
@Composable
private fun rememberNextEvent(): State<NextEvent?> {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(nextEventCache, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val next = withContext(Dispatchers.IO) { runCatching { queryNextEvent(ctx) }.getOrNull() }
                nextEventCache = next
                value = next
                delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
            }
        }
    }
}

private fun queryNextEvent(ctx: Context): NextEvent? {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    val now = System.currentTimeMillis()
    val end = java.time.LocalDate.now().plusDays(2).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, now)
        ContentUris.appendId(it, end)
    }.build()
    val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END)
    // Timed events only (all-day ones would always win and say little), skipping ones the user declined.
    val selection = "${CalendarContract.Instances.END} > ? AND ${CalendarContract.Instances.ALL_DAY} = 0 AND " +
        "${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}"
    return ctx.contentResolver.query(uri, projection, selection, arrayOf(now.toString()), "${CalendarContract.Instances.BEGIN} ASC")?.use { cur ->
        if (cur.moveToFirst()) NextEvent(cur.getString(0).orEmpty().trim(), cur.getLong(1), cur.getLong(2)) else null
    }
}

/**
 * "7 DAYS · 2027", and on Dec 31 a live "HH:MM:SS" countdown. Seconds come from the shared ambient
 * clock, which only runs while the user is active, so idle means minute ticks and no state writes.
 */
@Composable
private fun NewYearCountdownLine(minuteNow: Long, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val idle by LocalIdle.current
    val ambientTime = LocalAmbientTime.current
    val eve = remember(minuteNow) {
        val d = java.time.LocalDate.now()
        d.monthValue == 12 && d.dayOfMonth == 31
    }
    val ticking = eve && !idle
    // Whole seconds of the ambient clock: changes once a second while it runs, never while frozen.
    val secondTick by remember(ambientTime) { derivedStateOf { ambientTime.value.toInt() } }
    // Reading secondTick subscribes this line to the once-a-second change while active.
    val at = if (ticking) secondTick.let { System.currentTimeMillis() } else minuteNow
    val text = NewYearCountdown.text(
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime(),
        withSeconds = ticking,
    )
    HudText("✦ $text", modifier, color = c.secondary)
}

/**
 * Thin clock with radar arcs turning behind it, and a brief chromatic glitch every ~6s.
 * Animation values are read only in draw/layer lambdas, so the clock never recomposes per frame.
 */
@Composable
private fun GlitchClock(time: String, ambient: Boolean, onClick: () -> Unit) {
    val c = LocalArc.current
    val clock = LocalAmbientTime.current
    // 6s loop on the shared clock; frozen mid-cycle (no glitch) when motion is off or reduced system-wide.
    val running = ambient && !LocalReduceMotion.current
    val t = remember(running) { derivedPhase(clock, 6f, running, 0.5f) }
    // Tabular figures so the digits hold their columns as the minute changes.
    val style = Type.Display.copy(color = c.text, shadow = textHalo(), fontFeatureSettings = "tnum")
    Box(
        Modifier
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .drawBehind {
                val center = Offset(size.width * .5f, size.height * .52f)
                val r1 = size.width * .62f
                val r2 = size.width * .72f
                val a = t.value * 360f
                // Two counter-rotating radar segments plus a sweep tick.
                drawArc(c.accent.copy(alpha = .35f), a, 70f, false, center - Offset(r1, r1), Size(2 * r1, 2 * r1), style = Stroke(1.dp.toPx()))
                drawArc(c.accent.copy(alpha = .35f), a + 180f, 30f, false, center - Offset(r1, r1), Size(2 * r1, 2 * r1), style = Stroke(1.dp.toPx()))
                drawArc(c.accent.copy(alpha = .25f), -a * 0.6f, 110f, false, center - Offset(r2, r2), Size(2 * r2, 2 * r2), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                val rad = Math.toRadians((a * 2f).toDouble())
                val dir = Offset(kotlin.math.cos(rad).toFloat(), kotlin.math.sin(rad).toFloat())
                drawLine(c.accent.copy(alpha = .5f), center + dir * (r2 - 6.dp.toPx()), center + dir * (r2 + 6.dp.toPx()), 1.5.dp.toPx())
            }
    ) {
        // Chromatic copy, only visible during a glitch.
        BasicText(
            time,
            Modifier.graphicsLayer {
                val on = t.value > .98f
                alpha = if (on) .7f else 0f
                translationX = if (on) -3.dp.toPx() else 0f
            },
            style = style.copy(color = c.accent),
        )
        BasicText(
            time,
            Modifier.graphicsLayer { translationX = if (t.value > .98f) 2.dp.toPx() else 0f },
            style = style,
        )
    }
}

internal data class Telemetry(val ramUsedG: Float, val ramTotalG: Float, val storagePct: Int, val net: String, val uptimeH: Long)

/**
 * Storage/RAM/network/uptime, refreshed every 30s while visible; read off the main thread (null until the first reading).
 * With [full] off (readouts that show only storage and network) a reading that changes neither is not published: RAM
 * moves on every reading, and each publish recomposed the header and drew a frame on a resting home.
 */
@Composable
internal fun rememberTelemetry(full: Boolean = true): State<Telemetry?> {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<Telemetry?>(null, lifecycle, full) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // StatFs/ActivityManager can throw on odd devices; keep the last reading instead of crashing.
                val next = withContext(Dispatchers.IO) { runCatching { readTelemetry(ctx) }.getOrNull() }
                val last = value
                if (next != null && (full || last == null || next.storagePct != last.storagePct || next.net != last.net)) value = next
                delay(30_000L)
            }
        }
    }
}

/**
 * Terminal skin: the RAM · STO · NET · UP readout. Elsewhere: storage + network as plain glyphs and values.
 * Until the first reading lands a blank line holds the height so the header doesn't jump.
 */
@Composable
fun TelemetryLine(
    modifier: Modifier = Modifier,
    // Full-strength dim on pale glass, where the softened tone would drop under 4.5:1.
    color: Color = LocalArc.current.let { if (it.mode == PaletteMode.Light) it.textDim else it.textDim.copy(alpha = .7f) },
) {
    val terminal = currentSkin().kind == SkinKind.TERMINAL
    val data by rememberTelemetry(full = terminal)
    val d = data
    if (!terminal) {
        PlainTelemetryRow(null, null, d, modifier, color)
        return
    }
    HudText(
        if (d == null) " " else "RAM %.1f/%.0fG · STO %d%% · NET %s · UP %dh".format(d.ramUsedG, d.ramTotalG, d.storagePct, d.net, d.uptimeH),
        modifier,
        color = color,
        size = 11.sp,
        spacing = 1.sp,
    )
}

internal fun readTelemetry(ctx: Context): Telemetry {
    val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    val gb = 1024f * 1024f * 1024f
    val stat = StatFs(Environment.getDataDirectory().path)
    val used = 100 - (stat.availableBytes * 100 / stat.totalBytes.coerceAtLeast(1)).toInt()
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
    val net = when {
        caps == null -> "OFFLINE"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
        else -> "LINK"
    }
    return Telemetry(
        (mem.totalMem - mem.availMem) / gb,
        mem.totalMem / gb,
        used,
        net,
        SystemClock.elapsedRealtime() / 3_600_000L,
    )
}

@Composable
private fun PowerBar(level: Int, modifier: Modifier) {
    val c = LocalArc.current
    Canvas(modifier) {
        val segments = 20
        val gap = 2.dp.toPx()
        val w = (size.width - gap * (segments - 1)) / segments
        val lit = (level.coerceAtLeast(0) * segments + 50) / 100
        for (i in 0 until segments) {
            drawRect(
                if (i < lit) c.accent else c.accent.copy(alpha = .15f),
                topLeft = Offset(i * (w + gap), 0f),
                size = Size(w, size.height),
            )
        }
    }
}

@Composable
internal fun rememberMinuteClock(): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(60_000L - value % 60_000L + 20L)
            }
        }
    }
}

@Composable
internal fun rememberBattery(): State<Pair<Int, Boolean>> {
    val ctx = LocalContext.current
    val state = remember { mutableStateOf(-1 to false) }
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                state.value = (if (level < 0) -1 else level * 100 / scale.coerceAtLeast(1)) to
                    (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            }
        }
        ContextCompat.registerReceiver(ctx, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { ctx.unregisterReceiver(receiver) }
    }
    return state
}

/**
 * Dot grid + accent glow, optional slow scanline, the element effect and corner brackets.
 *
 * The parts that paint the full screen several times over (colour field, glow) live in one small low-resolution
 * cached layer ([BackdropLowRes]): it re-renders only when the ambient clock ticks (≤30fps, never when idle), and
 * scroll/fling frames just composite it. Dots, scan line and brackets stay sharp at full resolution.
 */
@Composable
fun HudBackground(glowCenter: Offset, ambient: Boolean) {
    // Its own render node (so the ambient scan line re-records only the background), but not an offscreen layer: a
    // full-screen texture cost ~10 MB and a second full-screen pass on every ambient frame. The soft colour field is
    // drawn at a third of the resolution instead (see BackdropLowRes); the crisp parts draw straight to the screen.
    Box(Modifier.fillMaxSize().graphicsLayer()) {
        HudBackgroundLayers(glowCenter, ambient)
    }
}

/**
 * The soft, gradient-only part of a background (colour field, glow) rendered at [BACKDROP_SCALE] into a small cached
 * texture and scaled back up: gradients upscale invisibly, an ambient frame re-renders a ninth of the pixels, and
 * scroll frames only composite the texture.
 */
@Composable
internal fun BackdropLowRes(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().layout { m, cons ->
            val w = cons.maxWidth
            val h = cons.maxHeight
            val p = m.measure(
                Constraints.fixed(
                    ceil(w * BACKDROP_SCALE).toInt().coerceAtLeast(1),
                    ceil(h * BACKDROP_SCALE).toInt().coerceAtLeast(1),
                )
            )
            layout(w, h) {
                p.placeWithLayer(0, 0) {
                    scaleX = 1f / BACKDROP_SCALE
                    scaleY = 1f / BACKDROP_SCALE
                    transformOrigin = TransformOrigin(0f, 0f)
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
        }
    ) { content() }
}

/** Resolution of [BackdropLowRes] layers (as ElementShaders.LAYER_SCALE). */
internal const val BACKDROP_SCALE = 1f / 3f

@Composable
private fun HudBackgroundLayers(glowCenter: Offset, ambient: Boolean) {
    val c = LocalArc.current
    val glass = LocalGlass.current
    // AMOLED keeps the screen true black: only a very faint, tight glow around the dial and dimmer dots.
    val amoled = c.mode == PaletteMode.Amoled
    BackdropLowRes {
        if (glass) LiquidBackdrop(c, ambient) else Spacer(Modifier.fillMaxSize().background(c.bg))
        if (!glass || amoled) {
            Spacer(
                Modifier.fillMaxSize().drawWithCache {
                    // In the low-resolution frame: the full-size centre scales down with it.
                    val center = glowCenter * BACKDROP_SCALE
                    val glowR = if (amoled) size.width * .42f else size.width
                    val glow = Brush.radialGradient(
                        listOf(c.accent.copy(alpha = if (amoled) .07f else .10f), Color.Transparent),
                        center = center,
                        radius = glowR,
                    )
                    onDrawBehind { drawCircle(glow, glowR, center) }
                }
            )
        }
    }
    // Plain points, not a repeating image tile: the tile's full-screen textured pass measured ~3ms more GPU per frame.
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val step = 22.dp.toPx()
            val (w, h) = size
            val points = buildList {
                var y = step / 2f
                while (y < h) {
                    var x = step / 2f
                    while (x < w) {
                        add(Offset(x, y)); x += step
                    }
                    y += step
                }
            }
            val dots = c.accent.copy(alpha = if (amoled) .07f else .10f)
            onDrawBehind {
                drawPoints(points, PointMode.Points, dots, 1.5.dp.toPx(), StrokeCap.Round)
            }
        }
    )
    if (ambient) {
        val time = LocalAmbientTime.current
        val scan = remember { derivedPhase(time, 7f, true, 0f) }
        // A thinner, fainter band on AMOLED so the black stays black.
        val scanK = if (c.mode == PaletteMode.Amoled) .4f else 1f
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val y = scan.value * size.height
                val band = 70.dp.toPx() * scanK
                drawRect(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, c.accent.copy(alpha = .06f * scanK), Color.Transparent),
                        startY = y - band, endY = y + band,
                    ),
                    topLeft = Offset(0f, y - band),
                    size = Size(size.width, 2 * band),
                )
                drawLine(c.accent.copy(alpha = .12f * scanK), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
        )
    }
    ElementalLayer(c, ambient)
    // Holo brackets in the four corners: Space.m inside the safe area (status bar, nav bar, cutouts), with the
    // elbow following the display's rounded corners where they reach that far.
    val frame = rememberSafeFrame()
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            screenBrackets(frame, c.accent.copy(alpha = .35f), 1.dp.toPx())
        }
    )
}

@Composable
fun HudBackground(geo: ArcGeometry, ambient: Boolean) = HudBackground(geo.screen(geo.dialCenter), ambient)

/** A State view of the shared clock as a 0..1 loop; reading `.value` in draw tracks the clock. */
internal fun derivedPhase(time: State<Float>, periodSec: Float, running: Boolean, still: Float): State<Float> =
    object : State<Float> {
        override val value: Float get() = if (running) time.phase(periodSec) else still
    }
