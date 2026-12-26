@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.home

import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.theme.Sans
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.text.format.DateFormat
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalMuse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

// Deliberately calm palette: pure black, white type, no glass or elements.
private val Ink = Color.White
private val InkDim = Color(0xFF8A8A8A)
private val CardBg = Color(0xFF121212)
private val CardEdge = Color(0xFF222222)
private val Paper = Color(0xFFF4F0E4)
private val PaperInk = Color(0xFF26231D)
private val CardShape = RoundedCornerShape(24.dp)

/**
 * DOT MATRIX: a minimal Nothing-style home. Dot-matrix clock, four wellbeing cards
 * (to-do, focus timer, habits, meetings) and a plain list of apps. Nothing animates
 * on its own; only a running focus timer ticks (once per second).
 */
@Composable
fun DotMatrixScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val favs by vm.favoriteApps.collectAsStateWithLifecycle()
    val used by vm.arcApps.collectAsStateWithLifecycle()
    val apps = remember(favs, used) { favs.ifEmpty { used }.take(6) }
    val density = LocalDensity.current
    val swipeThreshold = with(density) { 56.dp.toPx() }

    // Re-read habits on every return home so a midnight rollover shows a fresh day.
    val enter by vm.homeEnter.collectAsStateWithLifecycle()
    LaunchedEffect(enter) {
        Wellbeing.focusInit(ctx)
        Wellbeing.refreshDay()
    }

    // Swipes past the scroll range: up at the bottom → search, down at the top → notifications.
    val pull = remember {
        object : NestedScrollConnection {
            var up = 0f
            var down = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (available.y < 0) up -= available.y else down += available.y
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                when {
                    up > swipeThreshold -> vm.overlay.value = Overlay.Search
                    down > swipeThreshold -> Actions.expandNotifications(ctx)
                }
                up = 0f
                down = 0f
                return Velocity.Zero
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    // Bar insets come before the scroll, so content stops at the bars instead of sliding under them.
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .nestedScroll(pull)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.gutter),
    ) {
        Box(Modifier.fillMaxWidth().padding(top = Space.s), contentAlignment = Alignment.CenterEnd) {
            StockButton(onClick = { vm.overlay.value = Overlay.Exit })
        }
        DotClock(Modifier.padding(top = Space.l))

        Spacer(Modifier.height(Space.xl))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            Card("TO-DO", Modifier.weight(1f)) { TodoCard() }
            Card("FOCUS TIMER", Modifier.weight(1f)) { FocusCard(haptics = { vm.prefs.haptics.value }) }
        }
        Spacer(Modifier.height(Space.l))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            Card("HABITS", Modifier.weight(1f)) { HabitsCard() }
            Card("MEETINGS", Modifier.weight(1f)) { MeetingsCard() }
        }

        Spacer(Modifier.height(Space.xl))
        apps.forEach { app -> AppRow(app, onOpen = { vm.launch(view, app, null) }, onMore = {
            Haptics.longPress(view, vm.prefs.haptics.value)
            vm.actionTarget.value = app
        }) }
        BasicText(
            "All apps →",
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Open all apps") { vm.overlay.value = Overlay.Search }
                .padding(vertical = Space.m),
            style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 16.sp),
        )
        Spacer(Modifier.height(MuseOrbClearance))
    }
    MuseOrbSlot()
    }
}

// ---------------------------------------------------------------- dot-matrix type

/** 5×7 glyphs; '#' = lit dot. ':' is one column wide. */
private val Glyphs: Map<Char, List<String>> = mapOf(
    '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
    '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
    '2' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
    '3' to listOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
    '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
    '6' to listOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
    '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
    '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
    '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
    ':' to listOf(".", ".", "#", ".", "#", ".", "."),
)

/**
 * Draws [text] (digits and ':') as dots on a fixed pitch. Unlit dots stay faintly visible on the big clock;
 * at small pitches they only blur the digits, so they're left out ([showUnlit]).
 */
@Composable
private fun DotText(text: String, pitch: Dp, modifier: Modifier = Modifier, color: Color = Ink, showUnlit: Boolean = pitch >= 5.dp) {
    val glyphs = text.mapNotNull { Glyphs[it] }
    val cols = glyphs.sumOf { it[0].length } + (glyphs.size - 1).coerceAtLeast(0)
    Canvas(modifier.size(pitch * cols, pitch * 7)) {
        val p = pitch.toPx()
        val r = p * 0.38f
        var x0 = 0
        for (g in glyphs) {
            for (row in 0 until 7) for (col in g[row].indices) {
                val lit = g[row][col] == '#'
                if (!lit && !showUnlit) continue
                drawCircle(
                    if (lit) color else color.copy(alpha = .08f),
                    r,
                    Offset((x0 + col) * p + p / 2f, row * p + p / 2f),
                )
            }
            x0 += g[0].length + 1
        }
    }
}

@Composable
private fun DotClock(modifier: Modifier) {
    val ctx = LocalContext.current
    val now by rememberMinuteClock()
    val is24 = DateFormat.is24HourFormat(ctx)
    val time = remember(now, is24) { SimpleDateFormat(if (is24) "HH:mm" else "hh:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date(now)) }
    Column(
        modifier
            .clickable(onClickLabel = "Open alarms") { Actions.openAlarms(ctx) }
            .semantics(mergeDescendants = true) { contentDescription = "$time, $date" },
    ) {
        DotText(time, 9.dp)
        BasicText(date, Modifier.padding(top = Space.m), style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 14.sp))
    }
}

// ---------------------------------------------------------------- cards

@Composable
private fun Card(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxHeight()
            .heightIn(min = 176.dp)
            .background(CardBg, CardShape)
            .border(1.dp, CardEdge, CardShape)
            .padding(Space.l),
    ) {
        BasicText(title, style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 11.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Medium))
        Spacer(Modifier.height(Space.m))
        content()
    }
}

@Composable
private fun TodoCard() {
    val todos by Wellbeing.todos.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        todos.take(4).forEach { item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClickLabel = if (item.done) "Mark not done" else "Mark done",
                        onLongClickLabel = "Delete",
                        onLongClick = { Wellbeing.deleteTodo(item.id) },
                        onClick = { Wellbeing.toggleTodo(item.id) },
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Checkbox
                        contentDescription = item.text
                        stateDescription = if (item.done) "Done" else "Not done"
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CheckDot(item.done)
                Spacer(Modifier.width(Space.s))
                BasicText(
                    item.text,
                    style = TextStyle(fontFamily = Sans, 
                        color = if (item.done) InkDim else Ink,
                        fontSize = 14.sp,
                        textDecoration = if (item.done) TextDecoration.LineThrough else null,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (todos.size < 4) {
            Box(
                Modifier.heightIn(min = Space.titleRow).clickable(onClickLabel = "Add a to-do") { adding = true },
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicText("+ Add", style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 14.sp))
            }
        }
    }
    if (adding) AddTodoDialog(onDismiss = { adding = false }) { Wellbeing.addTodo(it); adding = false }
}

@Composable
private fun CheckDot(done: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val r = size.minDimension / 2f
        if (done) {
            drawCircle(Ink, r)
            val s = size.minDimension
            drawLine(Color.Black, Offset(s * .28f, s * .52f), Offset(s * .44f, s * .68f), 2.dp.toPx(), StrokeCap.Round)
            drawLine(Color.Black, Offset(s * .44f, s * .68f), Offset(s * .74f, s * .34f), 2.dp.toPx(), StrokeCap.Round)
        } else {
            drawCircle(InkDim, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun AddTodoDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(CardBg, CardShape)
                .border(1.dp, CardEdge, CardShape)
                .padding(Space.sheet),
        ) {
            BasicText("NEW TO-DO", style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 11.sp, letterSpacing = 1.5.sp))
            Spacer(Modifier.height(Space.m))
            BasicTextField(
                text,
                { text = it.take(60) },
                Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                textStyle = TextStyle(fontFamily = Sans, color = Ink, fontSize = 18.sp),
                cursorBrush = SolidColor(Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onAdd(text.trim()) }),
            )
            Spacer(Modifier.height(Space.l))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BasicText("Cancel", Modifier.clickable(onClick = onDismiss).padding(Space.s), style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 15.sp))
                Spacer(Modifier.width(Space.m))
                BasicText(
                    "Add",
                    Modifier.clickable { if (text.isNotBlank()) onAdd(text.trim()) }.padding(Space.s),
                    style = TextStyle(fontFamily = Sans, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                )
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun FocusCard(haptics: () -> Boolean) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val focus by Wellbeing.focus.collectAsStateWithLifecycle()
    // Ticks once a second only while the timer runs; otherwise nothing redraws.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focusState = rememberUpdatedState(focus)
    LaunchedEffect(focus.running, lifecycle) {
        if (!focus.running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                if (now >= focusState.value.endsAt) {
                    Wellbeing.completeFocus()
                    Haptics.longPress(view, haptics())
                    HudToast.show(ctx, "Focus session done. Take a 5 min break.")
                    break
                }
                delay(1000L - now % 1000L)
            }
        }
    }
    val total = focus.sessionMin * 60_000L
    val remaining = if (focus.running) (focus.endsAt - now).coerceIn(0L, total) else focus.remainingMs
    val frac = remaining / total.toFloat()
    val mm = remaining / 60_000L
    val ss = (remaining / 1000L) % 60L
    val label = "%02d:%02d".format(mm, ss)

    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = if (focus.running) "Pause focus timer" else "Start focus timer",
                onLongClickLabel = "Reset focus timer",
                onLongClick = { Wellbeing.resetFocus() },
                onClick = { if (focus.running) Wellbeing.pauseFocus() else Wellbeing.startFocus() },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Focus timer $mm minutes $ss seconds left, session ${focus.sessionsToday + 1} of 4"
                stateDescription = if (focus.running) "Running" else "Paused"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 6.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(CardEdge, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                drawArc(Ink, -90f, 360f * frac, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            // Lit dots only at this pitch: readable "MM:SS" inside the ring.
            DotText(label, 3.4.dp)
        }
        Spacer(Modifier.height(Space.s))
        BasicText(
            "Deep work · ${(focus.sessionsToday + 1).coerceAtMost(4)} of 4",
            style = TextStyle(fontFamily = Sans, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
        BasicText("${focus.breakMin} min break next", style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 11.sp), maxLines = 1)
    }
}

@Composable
private fun HabitsCard() {
    val habits by Wellbeing.habits.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        habits.take(3).forEach { habit ->
            // Recomputed when today's state changes (habits emits a new list on every toggle).
            val week = remember(habit) { Wellbeing.habitHistory(habit.id, 7) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = if (habit.done) "Undo today" else "Mark done today") { Wellbeing.toggleHabit(habit.id) }
                    .semantics(mergeDescendants = true) {
                        role = Role.Checkbox
                        contentDescription = "${habit.name}, ${week.count { it }} of last 7 days"
                        stateDescription = if (habit.done) "Done today" else "Not done today"
                    },
            ) {
                BasicText(habit.name, style = TextStyle(fontFamily = Sans, color = Ink, fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    week.forEach { done ->
                        Box(
                            Modifier
                                .size(10.dp)
                                .then(if (done) Modifier.background(Ink, CircleShape) else Modifier.border(1.dp, InkDim, CircleShape)),
                        )
                    }
                }
            }
        }
        val streak = remember(habits) { Wellbeing.streakDays() }
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = Space.xs)) {
            DotText(streak.toString(), 2.6.dp)
            Spacer(Modifier.width(Space.s))
            BasicText("day streak", style = TextStyle(fontFamily = Sans, color = Ink, fontSize = 13.sp))
        }
    }
}

private data class Meeting(val id: Long, val title: String, val begin: Long, val allDay: Boolean)

@Composable
private fun MeetingsCard() {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
    }
    val request = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { granted = it }
    if (!granted) {
        val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.CALENDAR)
        StickyNote("Allow calendar", "Tap to show today's meetings", seed = 1L) { consent.ask { request.launch(Manifest.permission.READ_CALENDAR) } }
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val meetings by produceState<List<Meeting>?>(null, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.IO) { runCatching { todaysMeetings(ctx) }.getOrDefault(emptyList()) }
                delay(5 * 60_000L)
            }
        }
    }
    val list = meetings ?: return
    if (list.isEmpty()) {
        BasicText("No more meetings today", style = TextStyle(fontFamily = Sans, color = InkDim, fontSize = 13.sp))
        return
    }
    val fmt = remember(ctx) { SimpleDateFormat(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        list.forEach { m ->
            StickyNote(m.title.ifBlank { "(untitled)" }, if (m.allDay) "All day" else fmt.format(Date(m.begin)), seed = m.id) {
                runCatching {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, m.id))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
}

/** Off-white paper card with a pin, tilted by a stable per-item angle. */
@Composable
private fun StickyNote(title: String, subtitle: String, seed: Long, onClick: () -> Unit) {
    val tilt = remember(seed) { Random(seed).nextFloat() * 5f - 2.5f }
    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .rotate(tilt)
                .background(Paper, RoundedCornerShape(4.dp))
                .clickable(onClickLabel = "Open", onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = "$title, $subtitle" }
                .padding(horizontal = Space.s, vertical = Space.s),
        ) {
            BasicText(
                title,
                style = TextStyle(color = PaperInk, fontSize = 15.sp, fontFamily = FontFamily.Cursive, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(subtitle, style = TextStyle(color = PaperInk.copy(alpha = .7f), fontSize = 11.sp, fontFamily = FontFamily.Cursive))
        }
        // Pin
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-4).dp)
                .size(9.dp)
                .background(Color.Black, CircleShape)
                .border(1.5.dp, Paper, CircleShape),
        )
    }
}

private fun todaysMeetings(ctx: Context): List<Meeting> {
    val now = System.currentTimeMillis()
    val end = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
    }.timeInMillis
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, now)
        ContentUris.appendId(it, end)
    }.build()
    val projection = arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.ALL_DAY,
    )
    val out = ArrayList<Meeting>(3)
    ctx.contentResolver.query(
        uri, projection, "${CalendarContract.Instances.END} >= ?", arrayOf(now.toString()),
        "${CalendarContract.Instances.BEGIN} ASC",
    )?.use { cur ->
        while (cur.moveToNext() && out.size < 3) {
            out += Meeting(cur.getLong(0), cur.getString(1).orEmpty(), cur.getLong(2), cur.getInt(3) == 1)
        }
    }
    return out
}

// ---------------------------------------------------------------- apps

@Composable
private fun AppRow(app: AppInfo, onOpen: () -> Unit, onMore: () -> Unit) {
    BasicText(
        app.label,
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClickLabel = "Open", onLongClickLabel = "App options", onLongClick = onMore, onClick = onOpen)
            .padding(vertical = Space.m),
        style = TextStyle(fontFamily = Sans, color = Ink, fontSize = 22.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
