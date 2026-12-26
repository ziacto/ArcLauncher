package dev.arc.launcher.data.ai

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Official Android routes first, screen control second: every tool here hands the user a prefilled
 * screen in the right app (calendar, contacts, dialer, mail…) and the user confirms there. No extra
 * permissions, no taps on other apps' UI.
 */
object IntentTools {

    /** System settings pages the Muse may open: read-only navigation, never toggles. */
    val SETTINGS = linkedMapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        // No public constant for the global notification page; LauncherTools falls back to Settings home if absent.
        "notifications" to "android.settings.NOTIFICATION_SETTINGS",
    )

    val specs: List<ToolSpec> = listOf(
        spec(
            "create_calendar_event",
            "Add an event to the user's calendar. Opens their calendar app prefilled; the user taps Save.",
            required = listOf("title" to str("Event title"), "start" to str("Start as ISO-8601 local date-time (2026-12-29T15:00) or date (2026-12-31) for all-day; natural phrases like \"tomorrow 3pm\" also work")),
            optional = listOf(
                "end" to str("End, same formats as start; empty string = start + 60 min"),
                "all_day" to bool("true for an all-day event"),
                "location" to str("Place, or empty string"),
                "notes" to str("Description, or empty string"),
            ),
        ),
        spec(
            "set_reminder",
            "Remind the user about something. A time today becomes a labelled alarm; a future date becomes a calendar event.",
            required = listOf("text" to str("What to remind about"), "when" to str("ISO-8601 local date-time, or a phrase like \"tomorrow 9am\"")),
        ),
        spec(
            "add_contact", "Open the new-contact screen prefilled. The user saves it.",
            required = listOf("name" to str("Full name")),
            optional = listOf("phone" to str("Phone number, or empty string"), "email" to str("Email address, or empty string")),
        ),
        spec(
            "compose_email", "Open the email composer with a draft. The user reviews and sends it.",
            required = listOf("to" to str("Recipient email address"), "subject" to str("Subject"), "body" to str("Body text")),
        ),
        spec("share_text", "Open Android's share sheet with some text; the user picks where it goes.", required = listOf("text" to str("Text to share"))),
        spec("call_number", "Open the dialer with a number filled in. The user presses call.", required = listOf("number" to str("Phone number"))),
        spec("open_url", "Open a web page in the browser.", required = listOf("url" to str("http(s) URL"))),
        spec(
            "open_settings", "Open a system settings page for the user.",
            required = listOf("page" to str("One of: ${SETTINGS.keys.joinToString()}")),
        ),
        spec("take_photo", "Open the camera app so the user can take a photo. It never captures by itself."),
        spec("play_media", "Play music or media matching a search in the user's media app.", required = listOf("query" to str("Song, artist, album or playlist"))),
    )

    private val names = specs.map { it.name }.toSet()
    fun handles(name: String) = name in names

    /** What happened, for the model to relay. Thrown errors become tool errors in [LauncherTools]. */
    class Plan(val intent: Intent, val message: String)

    /** Builds the intent for [call] without starting it (so it's testable). */
    fun plan(call: ToolCall, now: ZonedDateTime = ZonedDateTime.now()): Plan {
        val a = call.args
        return when (call.name) {
            "create_calendar_event" -> {
                val start = EventTime.parse(a.optString("start"), now)
                    ?: throw IllegalArgumentException("Couldn't understand the start time \"${a.optString("start")}\".")
                val allDay = a.optBoolean("all_day", false) || start.allDay
                val end = a.optString("end").takeIf { it.isNotBlank() }?.let { EventTime.parse(it, now) }
                val endMillis = when {
                    end != null -> end.millis
                    allDay -> start.millis + 24 * 3_600_000L
                    else -> start.millis + 60 * 60_000L
                }
                if (endMillis <= start.millis) throw IllegalArgumentException("The event ends before it starts.")
                val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, a.optString("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.millis)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
                    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
                a.optString("location").takeIf { it.isNotBlank() }?.let { i.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
                a.optString("notes").takeIf { it.isNotBlank() }?.let { i.putExtra(CalendarContract.Events.DESCRIPTION, it) }
                Plan(i, "Opened the calendar with \"${a.optString("title")}\" on ${EventTime.describe(start, now)} filled in. Tell the user to check it and tap Save.")
            }
            "set_reminder" -> {
                val whenT = EventTime.parse(a.optString("when"), now)
                    ?: throw IllegalArgumentException("Couldn't understand when: \"${a.optString("when")}\".")
                val at = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(whenT.millis), now.zone)
                if (!whenT.allDay && at.toLocalDate() == now.toLocalDate() && at.isAfter(now)) {
                    Plan(
                        Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, at.hour)
                            .putExtra(AlarmClock.EXTRA_MINUTES, at.minute).putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("text")),
                        "Set an alarm for %02d:%02d labelled \"%s\".".format(at.hour, at.minute, a.optString("text")),
                    )
                } else {
                    val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.Events.TITLE, a.optString("text"))
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, whenT.millis)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, whenT.millis + 15 * 60_000L)
                        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, whenT.allDay)
                        .putExtra(CalendarContract.Events.HAS_ALARM, 1)
                    Plan(i, "Opened the calendar with a reminder \"${a.optString("text")}\" on ${EventTime.describe(whenT, now)}. Tell the user to tap Save.")
                }
            }
            "add_contact" -> {
                val i = Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
                    .putExtra(ContactsContract.Intents.Insert.NAME, a.optString("name"))
                a.optString("phone").takeIf { it.isNotBlank() }?.let { i.putExtra(ContactsContract.Intents.Insert.PHONE, it) }
                a.optString("email").takeIf { it.isNotBlank() }?.let { i.putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
                Plan(i, "Opened a new contact for ${a.optString("name")}. The user saves it.")
            }
            "compose_email" -> Plan(
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(a.optString("to"))))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"))
                    .putExtra(Intent.EXTRA_TEXT, a.optString("body")),
                "Opened an email draft to ${a.optString("to")}. The user reviews and sends it.",
            )
            "share_text" -> Plan(
                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.optString("text")), null),
                "Opened the share sheet.",
            )
            "call_number" -> {
                val n = a.optString("number").filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
                if (n.isEmpty()) throw IllegalArgumentException("That doesn't look like a phone number.")
                // ACTION_DIAL only: the user presses call. ARC never places calls by itself.
                Plan(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))), "Opened the dialer with $n. The user presses call.")
            }
            "open_url" -> {
                val u = a.optString("url").trim().let { if ("://" in it) it else "https://$it" }
                val uri = Uri.parse(u)
                if (uri.scheme !in setOf("http", "https")) throw IllegalArgumentException("Only web links can be opened.")
                Plan(Intent(Intent.ACTION_VIEW, uri), "Opened $u.")
            }
            "open_settings" -> {
                val key = a.optString("page").lowercase(Locale.ROOT).trim().removeSuffix(" settings")
                val action = SETTINGS[key] ?: throw IllegalArgumentException("I can open: ${SETTINGS.keys.joinToString()}.")
                Plan(Intent(action), "Opened $key settings.")
            }
            "take_photo" -> Plan(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Opened the camera.")
            "play_media" -> Plan(
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    .putExtra(android.app.SearchManager.QUERY, a.optString("query")),
                "Asked the media app to play \"${a.optString("query")}\".",
            )
            else -> throw IllegalArgumentException("Unknown tool ${call.name}.")
        }
    }

    /** "Today is Thursday 24 Dec 2026, 13:50, Asia/Dubai" for the system prompt. */
    fun nowLine(now: ZonedDateTime = ZonedDateTime.now()): String =
        "Today is ${now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${now.dayOfMonth} " +
            "${now.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${now.year}, %02d:%02d, ${now.zone.id}.".format(now.hour, now.minute)

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    private fun spec(
        name: String,
        description: String,
        required: List<Pair<String, JSONObject>> = emptyList(),
        optional: List<Pair<String, JSONObject>> = emptyList(),
    ): ToolSpec {
        val props = JSONObject()
        (required + optional).forEach { (k, v) -> props.put(k, v) }
        // Strict tool mode (OpenAI) needs every property listed as required; "optional" ones take an empty string instead.
        val schema = JSONObject().put("type", "object").put("properties", props)
            .put("required", JSONArray((required + optional).map { it.first })).put("additionalProperties", false)
        return ToolSpec(name, description, schema, false)
    }
}

/** A parsed point in time: epoch millis, and whether only a date was given. */
data class EventTime(val millis: Long, val allDay: Boolean) {
    companion object {
        private val MONTHS = mapOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
            "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
        )
        private val DAYS = DayOfWeek.entries.associateBy { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH).lowercase(Locale.ROOT) }
        private val TIME = Regex("""(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?$""")

        /**
         * ISO-8601 local date-time/date first (what the model is asked to send), then simple phrases:
         * today/tonight/tomorrow, [next] <weekday>, "Dec 31", "31 Dec", each with an optional time
         * ("3pm", "15:00", "at 9"). A bare hour without am/pm means that hour on a 24h clock (9 → 09:00).
         * No time = all-day.
         */
        fun parse(input: String, now: ZonedDateTime): EventTime? {
            val s = input.trim()
            if (s.isEmpty()) return null
            val zone = now.zone
            runCatching { return of(LocalDateTime.parse(s.removeSuffix("Z").substringBefore('+')), zone, false) }
            runCatching { return of(LocalDate.parse(s).atStartOfDay(), zone, true) }

            var text = s.lowercase(Locale.ROOT).replace(",", " ").replace(Regex("\\s+"), " ").trim()
            // Time at the end ("… 3pm", "… at 9", "… 15:30").
            var time: LocalTime? = null
            TIME.find(text)?.takeIf { it.range.last == text.lastIndex }?.let { m ->
                val datePart = text.substring(0, m.range.first).trim()
                // Avoid reading "dec 31" as 31 o'clock: a bare number right after a month name is the day.
                val explicit = m.groupValues[3].isNotEmpty() || m.groupValues[2].isNotEmpty() || m.value.startsWith("at")
                val afterMonth = MONTHS.containsKey(datePart.take(3)) && datePart.split(' ').size == 1
                if (explicit || (datePart.isNotEmpty() && !afterMonth)) {
                    var h = m.groupValues[1].toInt()
                    val min = m.groupValues[2].ifEmpty { "0" }.toInt()
                    val ap = m.groupValues[3].replace(".", "")
                    if (ap == "pm" && h < 12) h += 12
                    if (ap == "am" && h == 12) h = 0
                    if (h in 0..23 && min in 0..59) {
                        time = LocalTime.of(h, min)
                        text = datePart
                    }
                }
            }
            val today = now.toLocalDate()
            val date: LocalDate = when {
                text.isEmpty() || text == "today" -> today
                text == "tonight" -> { if (time == null) time = LocalTime.of(20, 0); today }
                text == "tomorrow" -> today.plusDays(1)
                text.startsWith("next ") && DAYS[text.removePrefix("next ")] != null ->
                    today.with(TemporalAdjusters.next(DAYS.getValue(text.removePrefix("next "))))
                DAYS[text.removePrefix("this ")] != null -> today.with(TemporalAdjusters.nextOrSame(DAYS.getValue(text.removePrefix("this "))))
                else -> monthDay(text, today) ?: return null
            }
            val t = time
            return if (t == null) of(date.atStartOfDay(), zone, true) else of(date.atTime(t), zone, false)
        }

        /** "dec 31" / "31 dec" / "december 31st": this year, or next year if it's already past. */
        private fun monthDay(text: String, today: LocalDate): LocalDate? {
            val parts = text.replace(Regex("(st|nd|rd|th)\\b"), "").split(' ').filter { it.isNotBlank() }
            if (parts.size != 2) return null
            val (m, d) = MONTHS[parts[0].take(3)]?.let { it to parts[1].toIntOrNull() }
                ?: MONTHS[parts[1].take(3)]?.let { it to parts[0].toIntOrNull() } ?: return null
            if (d == null) return null
            val date = runCatching { LocalDate.of(today.year, m, d) }.getOrNull() ?: return null
            return if (date.isBefore(today)) date.plusYears(1) else date
        }

        private fun of(dt: LocalDateTime, zone: ZoneId, allDay: Boolean) =
            EventTime(dt.atZone(zone).toInstant().toEpochMilli(), allDay)

        /** "Tue 29 Dec at 15:00" / "Thu 31 Dec (all day)". */
        fun describe(t: EventTime, now: ZonedDateTime): String {
            val z = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t.millis), now.zone)
            val day = "${z.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${z.dayOfMonth} ${z.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"
            return if (t.allDay) "$day (all day)" else "$day at %02d:%02d".format(z.hour, z.minute)
        }
    }
}
