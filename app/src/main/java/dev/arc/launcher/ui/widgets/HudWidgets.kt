package dev.arc.launcher.ui.widgets

import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Sans
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.arc.launcher.data.ArcNotificationService
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.home.readTelemetry
import dev.arc.launcher.ui.home.rememberBattery
import dev.arc.launcher.ui.home.rememberMinuteClock
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Built-in widget kinds, keyed by the id stored in Prefs.widgets. */
enum class HudWidget(val id: String, val title: String, val pitch: String) {
    NowPlaying("hud:nowplaying", "NOW PLAYING", "Track, artist and controls for whatever is playing."),
    Event("hud:event", "NEXT EVENT", "Your next calendar event with a countdown."),
    System("hud:system", "SYSTEM", "Battery, RAM and storage ring gauges."),
    WorldClock("hud:worldclock", "WORLD CLOCK", "Three cities at a glance."),
    Note("hud:note", "QUICK NOTE", "A one-line memo pinned to your widgets."),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** Time zones offered when editing the world clock. */
val WorldZones = listOf(
    "Europe/London", "Europe/Paris", "Europe/Berlin", "Europe/Moscow", "Asia/Dubai", "Asia/Karachi",
    "Asia/Kolkata", "Asia/Dhaka", "Asia/Bangkok", "Asia/Singapore", "Asia/Shanghai", "Asia/Tokyo",
    "Australia/Sydney", "Pacific/Auckland", "America/Sao_Paulo", "America/New_York", "America/Chicago",
    "America/Denver", "America/Los_Angeles", "Africa/Cairo", "Africa/Lagos", "Asia/Riyadh",
)

fun zoneName(id: String) = id.substringAfterLast('/').replace('_', ' ').uppercase()

// ---------------------------------------------------------------- NOW PLAYING

@Composable
fun NowPlayingWidget(ambient: Boolean) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(NotificationHub.isAccessGranted(ctx)) }
    LifecycleResumeEffect(Unit) {
        granted = NotificationHub.isAccessGranted(ctx)
        onPauseOrDispose { }
    }
    if (!granted) {
        BasicText(
            "Needs notification access to read media sessions.",
            Modifier.padding(bottom = 10.dp),
            style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
        )
        val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.NOTIFICATION_ACCESS)
        HudChip("◈ GRANT NOTIFICATION ACCESS", Modifier.fillMaxWidth()) {
            consent.ask { runCatching { ctx.startActivity(NotificationHub.accessIntent()) } }
        }
        return
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var meta by remember { mutableStateOf<MediaMetadata?>(null) }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(ctx, ArcNotificationService::class.java)
        val handler = Handler(Looper.getMainLooper())
        var attached: MediaController? = null
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                meta = metadata
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                playing = state?.state == PlaybackState.STATE_PLAYING
            }

            override fun onSessionDestroyed() {
                attached = null
                controller = null
                meta = null
                playing = false
            }
        }

        fun attach(list: List<MediaController>?) {
            attached?.unregisterCallback(callback)
            val pick = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
            attached = pick
            controller = pick
            meta = pick?.metadata
            playing = pick?.playbackState?.state == PlaybackState.STATE_PLAYING
            pick?.registerCallback(callback, handler)
        }

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }
        runCatching {
            msm.addOnActiveSessionsChangedListener(listener, component, handler)
            attach(msm.getActiveSessions(component))
        }
        onDispose {
            runCatching { msm.removeOnActiveSessionsChangedListener(listener) }
            attached?.unregisterCallback(callback)
        }
    }

    val m = meta
    val ctrl = controller
    if (ctrl == null || m == null) {
        HudText("NO SIGNAL // NOTHING PLAYING", Modifier.padding(vertical = 14.dp), color = c.textDim)
        return
    }
    val art = remember(m) {
        (m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.asImageBitmap()
    }
    val title = m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
    val artist = (m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty()

    Row(verticalAlignment = Alignment.CenterVertically) {
        val artShape = Shapes.s
        Box(
            Modifier.size(64.dp).clip(artShape).background(c.accent.copy(alpha = .12f))
                .clickable { runCatching { ctrl.sessionActivity?.send() } },
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) Image(art, null, Modifier.size(64.dp)) else HudText("♪", color = c.accent, size = 22.sp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(artist, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Equalizer(playing && ambient, Modifier.padding(top = 8.dp).size(64.dp, 14.dp))
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val t = ctrl.transportControls
        HudText("⏮", Modifier.clickable { t.skipToPrevious() }.semantics { contentDescription = "Previous track" }.padding(12.dp), size = 18.sp)
        HudText(
            if (playing) "❚❚" else "▶",
            Modifier.clickable { if (playing) t.pause() else t.play() }.semantics { contentDescription = if (playing) "Pause" else "Play" }.padding(12.dp),
            color = c.accent,
            size = 20.sp,
            weight = FontWeight.Bold,
        )
        HudText("⏭", Modifier.clickable { t.skipToNext() }.semantics { contentDescription = "Next track" }.padding(12.dp), size = 18.sp)
    }
}

/** Equalizer bars; the phase is read only while drawing, so playback never recomposes the widget per frame. */
@Composable
private fun Equalizer(active: Boolean, modifier: Modifier) {
    val c = LocalArc.current
    // Seven bars don't need 60/120 fps: the phase steps ~20 times a second, and the Canvas sits on its own layer
    // so each step re-records only these 64×14dp, not the widget around them.
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active) { phase.floatValue = 0f; return@LaunchedEffect }
        val start = System.nanoTime()
        while (true) {
            phase.floatValue = ((System.nanoTime() - start) / 1_200_000_000f) % 1f
            delay(50L)
        }
    }
    Canvas(modifier.graphicsLayer()) {
        val bars = 7
        val gap = 3.dp.toPx()
        val w = (size.width - gap * (bars - 1)) / bars
        for (i in 0 until bars) {
            val level = if (active) (0.25f + 0.75f * kotlin.math.abs(kotlin.math.sin((phase.value * 2 + i * 0.37f) * Math.PI.toFloat()))) else 0.2f
            val h = size.height * level
            drawRect(c.accent.copy(alpha = .85f), Offset(i * (w + gap), size.height - h), Size(w, h))
        }
    }
}

// ---------------------------------------------------------------- NEXT EVENT

private data class NextEvent(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean)

@Composable
fun NextEventWidget() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        BasicText(
            "Show your next appointment here.",
            Modifier.padding(bottom = 10.dp),
            style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
        )
        val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.CALENDAR)
        HudChip("▦ ALLOW CALENDAR", Modifier.fillMaxWidth()) { consent.ask { request.launch(Manifest.permission.READ_CALENDAR) } }
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by produceState<Pair<Boolean, NextEvent?>>(false to null, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = true to withContext(Dispatchers.IO) { runCatching { queryNextEvent(ctx) }.getOrNull() }
                delay(60_000L)
            }
        }
    }
    val (loaded, ev) = state
    if (!loaded) return
    if (ev == null) {
        HudText("NO EVENTS IN THE NEXT 48H", Modifier.padding(vertical = 14.dp), color = c.textDim)
        return
    }
    val now = System.currentTimeMillis()
    val day = when {
        sameDay(ev.begin, now) -> "TODAY"
        sameDay(ev.begin, now + 86_400_000L) -> "TOMORROW"
        else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ev.begin)).uppercase()
    }
    val time = if (ev.allDay) "ALL DAY" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ev.begin))
    val countdown = when {
        ev.begin <= now -> "NOW"
        else -> {
            val mins = (ev.begin - now) / 60_000L
            if (mins >= 60) "IN ${mins / 60}H ${mins % 60}M" else "IN ${mins}M"
        }
    }
    Column(
        Modifier.fillMaxWidth().clickable {
            runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, ev.id))
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, ev.begin)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ev.end)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        },
    ) {
        BasicText(ev.title.ifBlank { "(untitled)" }, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 6.dp)) {
            HudText("$day  $time", color = c.textDim)
            Spacer(Modifier.weight(1f))
            HudText(countdown, color = c.accent, weight = FontWeight.Bold)
        }
    }
}

private fun sameDay(a: Long, b: Long): Boolean {
    val f = SimpleDateFormat("yyyyMMdd", Locale.ROOT)
    return f.format(Date(a)) == f.format(Date(b))
}

private fun queryNextEvent(ctx: Context): NextEvent? {
    val now = System.currentTimeMillis()
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, now)
        ContentUris.appendId(it, now + 48 * 3_600_000L)
    }.build()
    val projection = arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
    )
    ctx.contentResolver.query(
        uri, projection, "${CalendarContract.Instances.END} >= ?", arrayOf(now.toString()),
        "${CalendarContract.Instances.BEGIN} ASC",
    )?.use { cur ->
        if (cur.moveToFirst()) {
            return NextEvent(cur.getLong(0), cur.getString(1).orEmpty(), cur.getLong(2), cur.getLong(3), cur.getInt(4) == 1)
        }
    }
    return null
}

// ---------------------------------------------------------------- SYSTEM

@Composable
fun SystemWidget() {
    val ctx = LocalContext.current
    val battery by rememberBattery()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val usage by produceState(-1f to -1f, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { readTelemetry(ctx) }.getOrNull()?.let { t ->
                    value = (t.ramUsedG / t.ramTotalG.coerceAtLeast(0.01f)) to t.storagePct / 100f
                }
                delay(30_000L)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Gauge("PWR", battery.first / 100f, if (battery.first < 0) "--" else "${battery.first}%")
        Gauge("RAM", usage.first, if (usage.first < 0) "--" else "${(usage.first * 100).toInt()}%")
        Gauge("STO", usage.second, if (usage.second < 0) "--" else "${(usage.second * 100).toInt()}%")
    }
}

/** Ring gauge; the sweep animates only when the reading changes. */
@Composable
private fun Gauge(label: String, fraction: Float, value: String) {
    val c = LocalArc.current
    val sweep by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(800), label = "gauge")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(78.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(78.dp)) {
                val stroke = 5.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(c.accent.copy(alpha = .15f), 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                drawArc(c.accent, 135f, 270f * sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            HudText(value, color = c.text, size = 13.sp, weight = FontWeight.Bold)
        }
        HudText(label, Modifier.padding(top = 4.dp), color = c.textDim, size = 10.sp)
    }
}

// ---------------------------------------------------------------- WORLD CLOCK

@Composable
fun WorldClockWidget(zones: List<String>) {
    val c = LocalArc.current
    val now by rememberMinuteClock()
    val local = TimeZone.getDefault()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for (zone in zones.take(3)) {
            val tz = remember(zone) { TimeZone.getTimeZone(zone) }
            val fmt = remember(zone) { SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = tz } }
            val diffH = (tz.getOffset(now) - local.getOffset(now)) / 3_600_000f
            val diff = when {
                diffH == 0f -> "LOCAL"
                diffH % 1f == 0f -> "%+dH".format(diffH.toInt())
                else -> "%+.1fH".format(diffH)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(fmt.format(Date(now)), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Light))
                HudText(zoneName(zone), color = c.accent, size = 10.sp)
                HudText(diff, color = c.textDim, size = 9.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- QUICK NOTE

@Composable
fun QuickNoteWidget(note: String, onChange: (String) -> Unit) {
    val c = LocalArc.current
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (note.isEmpty()) HudText("TAP TO WRITE A NOTE_", color = c.textDim, size = 14.sp)
        BasicTextField(
            value = note,
            onValueChange = { onChange(it.take(280)) },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Mono),
            cursorBrush = SolidColor(c.accent),
            maxLines = 4,
        )
    }
}
