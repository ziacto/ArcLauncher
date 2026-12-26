package dev.arc.launcher.robo

import android.provider.CalendarContract.Events
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.agent.DirectActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The pure halves of the direct actions: time resolution, the calendar row, and what the user sees and hears. */
@RunWith(AndroidJUnit4::class)
class DirectActionsTest {

    private val zone = ZoneId.of("Asia/Dubai")
    /** Thursday 24 Dec 2026, 13:50 in Dubai. */
    private val now = ZonedDateTime.of(2026, 12, 24, 13, 50, 0, 0, zone)
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun timedEventDefaultsToAnHour() {
        val d = DirectActions.draft("Meeting with Zia", "2026-12-25T15:00", now = now)
        assertEquals(at(25, 15), d.start)
        assertEquals(at(25, 16), d.end)
        assertEquals(false, d.allDay)
        assertEquals("Added 'Meeting with Zia' · Fri 25 Dec 3–4 PM", DirectActions.pillText(d, zone))
        assertEquals("Done, Meeting with Zia is on your calendar for tomorrow, 3 to 4 PM.", DirectActions.spokenText(d, now))
    }

    @Test
    fun phrasesAndExplicitEnds() {
        val d = DirectActions.draft("Lunch", "tomorrow 11:30am", "tomorrow 1pm", now = now)
        assertEquals(at(25, 11, 30), d.start)
        assertEquals(at(25, 13), d.end)
        assertEquals("Added 'Lunch' · Fri 25 Dec 11:30 AM–1 PM", DirectActions.pillText(d, zone))
    }

    @Test
    fun allDayEndIsTheLastDayInclusive() {
        val one = DirectActions.draft("Holiday", "2026-12-31", now = now)
        assertTrue(one.allDay)
        assertEquals(at(31, 0), one.start)
        assertEquals(ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), one.end)
        assertEquals("Added 'Holiday' · Thu 31 Dec, all day", DirectActions.pillText(one, zone))
        val trip = DirectActions.draft("Trip", "2026-12-26", "2026-12-28", allDay = true, now = now)
        assertEquals(at(29, 0), trip.end)
        assertEquals("Added 'Trip' · Sat 26 Dec – Mon 28 Dec", DirectActions.pillText(trip, zone))
    }

    @Test
    fun remindersAlertAtTheirTimeAndDateOnlyMeansNineAm() {
        val r = DirectActions.draft("Call mum", "2026-12-26T18:00", reminder = true, now = now)
        assertTrue(r.alert)
        assertEquals(at(26, 18, 15), r.end)
        assertEquals("Reminder 'Call mum' · Sat 26 Dec 6 PM", DirectActions.pillText(r, zone))
        assertEquals("Okay, I'll remind you: Call mum, Saturday at 6 PM.", DirectActions.spokenText(r, now))
        val dateOnly = DirectActions.draft("Pay rent", "2026-12-28", reminder = true, now = now)
        assertEquals(at(28, 9), dateOnly.start)
        assertEquals(false, dateOnly.allDay)
    }

    @Test
    fun badInputIsReportedForTheModel() {
        fun rejects(block: () -> Unit) = try { block(); fail("expected an error") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.isNotBlank()) }
        rejects { DirectActions.draft("", "2026-12-25T15:00", now = now) }
        rejects { DirectActions.draft("X", "someday maybe", now = now) }
        rejects { DirectActions.draft("X", "2026-12-25T15:00", "2026-12-25T14:00", now = now) }
        rejects { DirectActions.draft("Old", "2026-12-24T09:00", reminder = true, now = now) }
    }

    @Test
    fun eventRowForTheCalendarProvider() {
        val timed = DirectActions.eventValues(DirectActions.draft("Lunch", "2026-12-25T13:00", location = "Cafe", now = now), 7L, zone)
        assertEquals(7L, timed.getAsLong(Events.CALENDAR_ID))
        assertEquals("Lunch", timed.getAsString(Events.TITLE))
        assertEquals(at(25, 13), timed.getAsLong(Events.DTSTART))
        assertEquals(at(25, 14), timed.getAsLong(Events.DTEND))
        assertEquals("Asia/Dubai", timed.getAsString(Events.EVENT_TIMEZONE))
        assertEquals(0, timed.getAsInteger(Events.ALL_DAY))
        assertEquals("Cafe", timed.getAsString(Events.EVENT_LOCATION))
        assertNull(timed.getAsString(Events.DESCRIPTION))
        assertEquals(0, timed.getAsInteger(Events.HAS_ALARM))

        // All-day rows are UTC midnights in the UTC zone, whatever the user's offset.
        val allDay = DirectActions.eventValues(DirectActions.draft("Holiday", "2026-12-31", now = now), 1L, zone)
        assertEquals(1_798_675_200_000L, allDay.getAsLong(Events.DTSTART)) // 2026-12-31T00:00Z
        assertEquals(1_798_675_200_000L + 86_400_000L, allDay.getAsLong(Events.DTEND))
        assertEquals("UTC", allDay.getAsString(Events.EVENT_TIMEZONE))
        assertEquals(1, allDay.getAsInteger(Events.ALL_DAY))

        val reminder = DirectActions.eventValues(DirectActions.draft("Call mum", "tomorrow 9am", reminder = true, now = now), 1L, zone)
        assertEquals(1, reminder.getAsInteger(Events.HAS_ALARM))
    }

    @Test
    fun picksTheUsersOwnPrimaryCalendar() {
        val rows = listOf(
            DirectActions.CalendarRow(1, false, "com.google", "me@gmail.com", "en.ae#holiday@group.v.calendar.google.com"),
            DirectActions.CalendarRow(2, false, "LOCAL", "Phone", "Phone"),
            DirectActions.CalendarRow(3, true, "com.google", "me@gmail.com", "me@gmail.com"),
        )
        assertEquals(3L, DirectActions.pickCalendar(rows))
        assertEquals(1L, DirectActions.pickCalendar(rows.take(2)))
        assertNull(DirectActions.pickCalendar(emptyList()))
    }

    @Test
    fun alarmsTimersAndClockText() {
        assertEquals("Alarm 7:30 AM · Wake up", DirectActions.alarmReply(7, 30, "Wake up").pill)
        assertEquals("Alarm set for noon.", DirectActions.alarmReply(12, 0, "").spoken)
        assertEquals("Timer set for 1 hour 30 minutes.", DirectActions.timerReply(5400).spoken)
        assertEquals("5 minutes", DirectActions.duration(300))
        assertEquals("1 minute 5 seconds", DirectActions.duration(65))
        val i = DirectActions.alarmIntent(7, 30, "Wake up", skipUi = true)
        assertTrue(i.getBooleanExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false))
        assertEquals(30, i.getIntExtra(android.provider.AlarmClock.EXTRA_MINUTES, -1))
    }
}
