package dev.arc.launcher.data.agent

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars as Cal
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.arc.launcher.LockService
import dev.arc.launcher.data.ai.EventTime
import dev.arc.launcher.data.ai.MUSE_NAME
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Common requests done through Android's own APIs instead of tapping through app screens: phone questions
 * and switches for instant commands (time, battery, volume, torch…), and calendar events, reminders, alarms
 * and timers for the Muse's tools. Each finishes in well under a second and reports a short line to say
 * plus a line for the overlay pill, so the user still sees what happened.
 */
object DirectActions {

    /** [spoken]: what Andy says (empty = nothing worth saying). [pill]: the overlay line. [ok]: false = [spoken] is the problem. */
    data class Reply(val spoken: String, val pill: String, val ok: Boolean = true)

    private fun fail(message: String) = Reply(message, message, ok = false)

    // ---- Instant device commands ----

    /** Carries out [cmd]. Suspends only for the screenshot, which waits for the voice panel to settle first. */
    suspend fun device(context: Context, cmd: DeviceCommand, now: ZonedDateTime = ZonedDateTime.now()): Reply = when (cmd) {
        DeviceCommand.TIME -> Reply("It's ${clock(now.toLocalTime(), spoken = true)}.", clock(now.toLocalTime()))
        DeviceCommand.DATE -> Reply("It's ${longDate(now.toLocalDate())}.", shortDate(now.toLocalDate()))
        DeviceCommand.BATTERY -> battery(context)
        DeviceCommand.VOLUME_UP, DeviceCommand.VOLUME_DOWN, DeviceCommand.MUTE, DeviceCommand.UNMUTE -> volume(context, cmd)
        DeviceCommand.TORCH_ON, DeviceCommand.TORCH_OFF -> torch(context, cmd == DeviceCommand.TORCH_ON)
        DeviceCommand.BRIGHTNESS ->
            // Changing brightness directly needs WRITE_SETTINGS (a special grant); the quick-settings shade has the slider.
            if (LockService.globalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)) Reply("Here's the brightness slider.", "Brightness slider")
            else open(context, Intent(Settings.ACTION_DISPLAY_SETTINGS), Reply("Here are the display settings.", "Display settings"))
        DeviceCommand.WIFI -> open(
            context,
            Intent(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS),
            Reply("Here's Wi-Fi.", "Wi-Fi"),
        )
        DeviceCommand.BLUETOOTH -> open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Reply("Here's Bluetooth.", "Bluetooth"))
        DeviceCommand.SCREENSHOT -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) fail("This Android version can't take screenshots for me.")
            else {
                delay(350) // let the listening panel fade so it isn't in the picture
                if (LockService.globalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)) Reply("Got it.", "Screenshot taken")
                else fail("Turn on ARC's accessibility service so I can take screenshots.")
            }
        }
        DeviceCommand.LOCK -> if (LockService.lock()) Reply("", "Locked") else fail("Turn on ARC's accessibility service so I can lock the phone.")
    }

    private fun battery(context: Context): Reply {
        val bm = context.getSystemService(BatteryManager::class.java) ?: return fail("I can't read the battery.")
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (pct !in 0..100) return fail("I can't read the battery.")
        val charging = bm.isCharging
        return Reply("Battery's at $pct percent${if (charging) " and charging" else ""}.", "Battery $pct%${if (charging) " · charging" else ""}")
    }

    /** Media volume, with the system volume bar shown so the change is visible. Silent replies: the bar says it all. */
    private fun volume(context: Context, cmd: DeviceCommand): Reply {
        val am = context.getSystemService(AudioManager::class.java) ?: return fail("I can't change the volume.")
        val direction = when (cmd) {
            DeviceCommand.VOLUME_UP -> AudioManager.ADJUST_RAISE
            DeviceCommand.VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            DeviceCommand.MUTE -> AudioManager.ADJUST_MUTE
            else -> AudioManager.ADJUST_UNMUTE
        }
        return try {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val pct = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
            when (cmd) {
                DeviceCommand.MUTE -> Reply("", "Muted")
                DeviceCommand.UNMUTE -> Reply("Sound's back on.", "Volume $pct%")
                else -> Reply("", "Volume $pct%")
            }
        } catch (e: SecurityException) {
            // Do Not Disturb can block volume changes for apps without DND access.
            fail("Do Not Disturb won't let me change the volume.")
        }
    }

    private fun torch(context: Context, on: Boolean): Reply {
        val cm = context.getSystemService(CameraManager::class.java) ?: return fail("This phone has no flashlight.")
        return try {
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                ?: return fail("This phone has no flashlight.")
            cm.setTorchMode(id, on)
            if (on) Reply("Flashlight's on.", "Flashlight on") else Reply("Flashlight's off.", "Flashlight off")
        } catch (e: Exception) {
            fail("The flashlight is busy. Is the camera open?")
        }
    }

    private fun open(context: Context, intent: Intent, reply: Reply): Reply = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        reply
    } catch (e: Exception) {
        fail("This phone doesn't have that settings page.")
    }

    // ---- Calendar events and reminders ----

    /** A resolved event, in local-zone epoch millis. [alert]: a reminder that alerts at [start]. */
    data class EventDraft(
        val title: String,
        val start: Long,
        val end: Long,
        val allDay: Boolean,
        val location: String = "",
        val notes: String = "",
        val alert: Boolean = false,
    )

    /**
     * Resolves the model's arguments. [start]/[end] are ISO-8601 or simple phrases ([EventTime.parse]). For an
     * all-day event [end] is the LAST day (inclusive), which is how people say it ("25 to 27 Dec"). A reminder
     * lasts 15 minutes and alerts at its start; a date-only reminder alerts at 09:00 that day.
     * Throws IllegalArgumentException with a message the model can act on.
     */
    fun draft(
        title: String,
        start: String,
        end: String = "",
        allDay: Boolean = false,
        location: String = "",
        notes: String = "",
        reminder: Boolean = false,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): EventDraft {
        val name = title.trim()
        require(name.isNotEmpty()) { "The ${if (reminder) "reminder" else "event"} needs a title." }
        val s = EventTime.parse(start, now) ?: throw IllegalArgumentException("Couldn't understand the time \"$start\".")
        val zone = now.zone
        var whole = allDay || s.allDay
        var startMillis = s.millis
        if (reminder && whole) {
            startMillis = localDate(s.millis, zone).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            whole = false
        }
        if (whole) startMillis = localDate(startMillis, zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val e = end.takeIf { it.isNotBlank() && !reminder }?.let {
            EventTime.parse(it, now) ?: throw IllegalArgumentException("Couldn't understand the end time \"$it\".")
        }
        val endMillis = when {
            reminder -> startMillis + 15 * 60_000L
            whole -> localDate(e?.millis ?: startMillis, zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            e != null -> e.millis
            else -> startMillis + 60 * 60_000L
        }
        require(endMillis > startMillis) { "The event ends before it starts." }
        if (reminder) require(startMillis > now.toInstant().toEpochMilli()) { "That time has already passed. Ask the user when." }
        return EventDraft(name, startMillis, endMillis, whole, location.trim(), notes.trim(), alert = reminder)
    }

    /**
     * The row for CalendarContract.Events. All-day events must be stored as UTC midnights with the UTC zone,
     * or they show up shifted by the user's offset.
     */
    fun eventValues(d: EventDraft, calendarId: Long, zone: ZoneId): ContentValues = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.TITLE, d.title)
        if (d.allDay) {
            put(CalendarContract.Events.DTSTART, utcMidnight(d.start, zone))
            put(CalendarContract.Events.DTEND, utcMidnight(d.end, zone))
            put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            put(CalendarContract.Events.ALL_DAY, 1)
        } else {
            put(CalendarContract.Events.DTSTART, d.start)
            put(CalendarContract.Events.DTEND, d.end)
            put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            put(CalendarContract.Events.ALL_DAY, 0)
        }
        if (d.location.isNotEmpty()) put(CalendarContract.Events.EVENT_LOCATION, d.location)
        if (d.notes.isNotEmpty()) put(CalendarContract.Events.DESCRIPTION, d.notes)
        put(CalendarContract.Events.HAS_ALARM, if (d.alert) 1 else 0)
    }

    /** "Added 'Meeting with Zia' · Fri 25 Dec 3–4 PM" / "Reminder 'Call mum' · Sat 26 Dec 9 AM". */
    fun pillText(d: EventDraft, zone: ZoneId): String {
        val s = ZonedDateTime.ofInstant(Instant.ofEpochMilli(d.start), zone)
        val e = ZonedDateTime.ofInstant(Instant.ofEpochMilli(d.end), zone)
        val q = "'${d.title.take(40)}'"
        if (d.alert) return "Reminder $q · ${shortDate(s.toLocalDate())} ${clock(s.toLocalTime())}"
        if (d.allDay) {
            val last = e.toLocalDate().minusDays(1)
            val days = if (last.isAfter(s.toLocalDate())) "${shortDate(s.toLocalDate())} – ${shortDate(last)}" else "${shortDate(s.toLocalDate())}, all day"
            return "Added $q · $days"
        }
        val times = if (e.toLocalDate() == s.toLocalDate()) "${shortDate(s.toLocalDate())} ${timeRange(s.toLocalTime(), e.toLocalTime())}"
        else "${shortDate(s.toLocalDate())} ${clock(s.toLocalTime())} – ${shortDate(e.toLocalDate())} ${clock(e.toLocalTime())}"
        return "Added $q · $times"
    }

    /** "Done, Meeting with Zia is on your calendar for tomorrow, 3 to 4 PM." */
    fun spokenText(d: EventDraft, now: ZonedDateTime): String {
        val zone = now.zone
        val s = ZonedDateTime.ofInstant(Instant.ofEpochMilli(d.start), zone)
        val e = ZonedDateTime.ofInstant(Instant.ofEpochMilli(d.end), zone)
        val day = dayWord(s.toLocalDate(), now.toLocalDate())
        return when {
            d.alert -> "Okay, I'll remind you: ${d.title}, $day at ${clock(s.toLocalTime(), spoken = true)}."
            d.allDay -> "Done, ${d.title} is on your calendar for $day."
            e.toLocalDate() == s.toLocalDate() ->
                "Done, ${d.title} is on your calendar for $day, ${timeRange(s.toLocalTime(), e.toLocalTime(), spoken = true)}."
            else -> "Done, ${d.title} is on your calendar from $day at ${clock(s.toLocalTime(), spoken = true)}."
        }
    }

    sealed interface Outcome {
        data class Added(val reply: Reply, val eventId: Long) : Outcome
        /** READ_CALENDAR/WRITE_CALENDAR not granted: see [askCalendarPermission]. */
        data object NeedsPermission : Outcome
        data object NoCalendar : Outcome
        data class Failed(val message: String) : Outcome
    }

    fun canWriteCalendar(context: Context) = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Inserts [d] into the user's main writable calendar, plus an at-start alert for a reminder. */
    fun addEvent(context: Context, d: EventDraft, now: ZonedDateTime = ZonedDateTime.now()): Outcome {
        if (!canWriteCalendar(context)) return Outcome.NeedsPermission
        val cr = context.contentResolver
        return try {
            val calendarId = primaryCalendar(context) ?: return Outcome.NoCalendar
            val uri = cr.insert(CalendarContract.Events.CONTENT_URI, eventValues(d, calendarId, now.zone))
                ?: return Outcome.Failed("The calendar didn't accept the event.")
            val id = ContentUris.parseId(uri)
            if (d.alert) {
                cr.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, id)
                    put(CalendarContract.Reminders.MINUTES, 0)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                })
            }
            Outcome.Added(Reply(spokenText(d, now), pillText(d, now.zone)), id)
        } catch (e: SecurityException) {
            Outcome.NeedsPermission
        } catch (e: Exception) {
            Outcome.Failed("The calendar didn't accept the event (${e.javaClass.simpleName}).")
        }
    }

    /** One writable, visible calendar from the provider, for [pickCalendar]. */
    data class CalendarRow(val id: Long, val primary: Boolean, val accountType: String, val accountName: String, val owner: String)

    /** The user's own main calendar: marked primary, then a Google account's own calendar, then the first writable one. */
    fun pickCalendar(rows: List<CalendarRow>): Long? = rows.maxByOrNull { r ->
        (if (r.primary) 4 else 0) + (if (r.accountType == "com.google") 2 else 0) +
            (if (r.owner.isNotEmpty() && r.owner.equals(r.accountName, ignoreCase = true)) 1 else 0)
    }?.id

    private fun primaryCalendar(context: Context): Long? {
        val rows = mutableListOf<CalendarRow>()
        context.contentResolver.query(
            Cal.CONTENT_URI,
            arrayOf(Cal._ID, Cal.IS_PRIMARY, Cal.ACCOUNT_TYPE, Cal.ACCOUNT_NAME, Cal.OWNER_ACCOUNT),
            "${Cal.CALENDAR_ACCESS_LEVEL} >= ? AND ${Cal.VISIBLE} = 1",
            arrayOf(Cal.CAL_ACCESS_CONTRIBUTOR.toString()), null,
        )?.use { cur ->
            while (cur.moveToNext()) {
                rows += CalendarRow(
                    cur.getLong(0), !cur.isNull(1) && cur.getInt(1) == 1,
                    cur.getString(2).orEmpty(), cur.getString(3).orEmpty(), cur.getString(4).orEmpty(),
                )
            }
        }
        return pickCalendar(rows)
    }

    private const val PERMISSION_CHANNEL = "muse_permissions"
    private const val PERMISSION_NOTIF_ID = 7_301

    /**
     * Without the calendar permission there's no screen of ARC's to ask from while Andy is talking, so this posts
     * a notification whose tap opens ARC's App info (Permissions → Calendar). Meanwhile the request goes to the
     * screen agent, which adds the event in the calendar app the slow way.
     */
    fun askCalendarPermission(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(PERMISSION_CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(PERMISSION_CHANNEL, "$MUSE_NAME permissions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Asks for a permission $MUSE_NAME needs to do something you asked for"
                setShowBadge(false)
            })
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, PERMISSION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle("Let $MUSE_NAME add calendar events instantly")
            .setContentText("Tap, then Permissions → Calendar → Allow")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(PERMISSION_NOTIF_ID, n) } // no-op without POST_NOTIFICATIONS
    }

    // ---- Alarms and timers ----

    /** EXTRA_SKIP_UI: the clock app sets it in the background, so there's nothing to tap. */
    fun alarmIntent(hour: Int, minute: Int, label: String, skipUi: Boolean): Intent =
        Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            .apply { label.takeIf { it.isNotBlank() }?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) } }

    fun timerIntent(seconds: Int, skipUi: Boolean): Intent =
        Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)

    fun alarmReply(hour: Int, minute: Int, label: String): Reply {
        val t = LocalTime.of(hour, minute)
        return Reply("Alarm set for ${clock(t, spoken = true)}.", "Alarm ${clock(t)}" + if (label.isNotBlank()) " · ${label.take(30)}" else "")
    }

    fun timerReply(seconds: Int): Reply = Reply("Timer set for ${duration(seconds)}.", "Timer · ${duration(seconds)}")

    /** "5 minutes", "1 hour 30 minutes", "45 seconds". */
    fun duration(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        fun unit(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"
        return listOfNotNull(
            h.takeIf { it > 0 }?.let { unit(it, "hour") },
            m.takeIf { it > 0 }?.let { unit(it, "minute") },
            s.takeIf { it > 0 }?.let { unit(it, "second") },
        ).joinToString(" ").ifEmpty { "0 seconds" }
    }

    // ---- Formatting ----

    /** "3 PM", "3:30 PM"; [spoken] keeps the same shape (TTS reads it naturally). */
    internal fun clock(t: LocalTime, spoken: Boolean = false): String {
        val h = (t.hour % 12).let { if (it == 0) 12 else it }
        val ap = if (t.hour < 12) "AM" else "PM"
        if (spoken && t.hour == 12 && t.minute == 0) return "noon"
        return if (t.minute == 0) "$h $ap" else "$h:%02d $ap".format(t.minute)
    }

    /** "3–4 PM", "11 AM–12 PM"; spoken: "3 to 4 PM". */
    internal fun timeRange(a: LocalTime, b: LocalTime, spoken: Boolean = false): String {
        val sep = if (spoken) " to " else "–"
        val sameHalf = (a.hour < 12) == (b.hour < 12)
        return if (sameHalf) clock(a).substringBeforeLast(' ') + sep + clock(b) else clock(a) + sep + clock(b)
    }

    /** "Fri 25 Dec". */
    internal fun shortDate(d: LocalDate) =
        "${d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"

    /** "Thursday, 24 December". */
    internal fun longDate(d: LocalDate) =
        "${d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}, ${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"

    /** "today", "tomorrow", "Monday" within the week, else "Friday, 8 January". */
    internal fun dayWord(d: LocalDate, today: LocalDate) = when {
        d == today -> "today"
        d == today.plusDays(1) -> "tomorrow"
        d.isAfter(today) && d.isBefore(today.plusDays(7)) -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        else -> longDate(d)
    }

    private fun localDate(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun utcMidnight(millis: Long, zone: ZoneId): Long =
        localDate(millis, zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
