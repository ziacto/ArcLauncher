package dev.arc.launcher.unit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import dev.arc.launcher.data.NewYearCountdown
import dev.arc.launcher.data.OccasionCalendar
import dev.arc.launcher.ui.FLAG_BACKDROP_ALPHA
import dev.arc.launcher.ui.flagStripeColors
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Occasion
import dev.arc.launcher.ui.theme.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class OccasionCalendarTest {

    @Test
    fun newYearWindowSpansDec31AndJan1() {
        assertEquals("newyear", OccasionCalendar.activeOn(LocalDate.of(2026, 12, 31))?.id)
        val jan1 = OccasionCalendar.activeOn(LocalDate.of(2027, 1, 1))
        assertEquals("newyear", jan1?.id)
        // Jan 1 belongs to the season that started the day before.
        assertEquals(LocalDate.of(2026, 12, 31), jan1?.seasonStart(LocalDate.of(2027, 1, 1)))
        assertNull(OccasionCalendar.activeOn(LocalDate.of(2026, 12, 30)))
        assertNull(OccasionCalendar.activeOn(LocalDate.of(2027, 1, 2)))
    }

    @Test
    fun nationalDaysAreSingleDays() {
        assertEquals("ae", OccasionCalendar.activeOn(LocalDate.of(2026, 12, 2))?.id)
        assertEquals("pk", OccasionCalendar.activeOn(LocalDate.of(2027, 8, 14))?.id)
        assertEquals("in", OccasionCalendar.activeOn(LocalDate.of(2027, 8, 15))?.id)
        assertEquals("us", OccasionCalendar.activeOn(LocalDate.of(2027, 7, 4))?.id)
        assertNull(OccasionCalendar.activeOn(LocalDate.of(2026, 12, 3)))
        assertNull(OccasionCalendar.activeOn(LocalDate.of(2026, 12, 24)))
    }

    @Test
    fun everyFlagExceptUkHasADateAndPointsAtItsTheme() {
        val flagThemes = Accents.indices.filter { Accents[it].occasion is Occasion.Flag }
        assertEquals(12, flagThemes.size)
        for (i in flagThemes) {
            val code = (Accents[i].occasion as Occasion.Flag).code
            val hint = OccasionCalendar.hint(i)
            if (code == "GB") assertNull("UK has no single national day", hint) else assertNotNull("$code hint", hint)
        }
        for (w in OccasionCalendar.windows) assertTrue(w.id, Accents[w.themeIndex].occasion != null)
    }

    @Test
    fun flagEmojiIsRegionalIndicators() {
        assertEquals("🇦🇪", OccasionCalendar.flagEmoji("AE"))
        assertEquals("🇵🇰", OccasionCalendar.flagEmoji("pk"))
    }

    @Test
    fun countdownFormats() {
        assertEquals("7 DAYS · 2027", NewYearCountdown.text(LocalDateTime.of(2026, 12, 25, 9, 0), withSeconds = false))
        // Dec 30 is two days out; Dec 31 switches to the live clock, so "1 DAY" never shows.
        assertEquals("2 DAYS · 2027", NewYearCountdown.text(LocalDateTime.of(2026, 12, 30, 23, 59), withSeconds = false))
        assertEquals("05:42:10 · 2027", NewYearCountdown.text(LocalDateTime.of(2026, 12, 31, 18, 17, 50), withSeconds = true))
        assertEquals("05:42 · 2027", NewYearCountdown.text(LocalDateTime.of(2026, 12, 31, 18, 17, 50), withSeconds = false))
        assertEquals("00:00:01 · 2027", NewYearCountdown.text(LocalDateTime.of(2026, 12, 31, 23, 59, 59), withSeconds = true))
    }

    /**
     * Home text over the waving flag: the worst case is the brightest flag colour at backdrop strength
     * under the lightest part of the scrim. Body text must reach 4.5:1, accent labels 3:1.
     */
    @Test
    fun homeTextStaysReadableOverEveryFlag() {
        val body = ArcColors(Color.White).text
        for (t in Accents) {
            val occ = t.occasion as? Occasion.Flag ?: continue
            for (stripe in flagStripeColors(occ.code)) {
                val behind = lerp(lerp(t.bg, stripe, FLAG_BACKDROP_ALPHA), t.bg, .10f)
                assertTrue("${t.name} body over $stripe: ${contrast(body, behind)}", contrast(body, behind) >= 4.5f)
                assertTrue("${t.name} accent over $stripe: ${contrast(t.accent, behind)}", contrast(t.accent, behind) >= 3f)
                assertTrue("${t.name} secondary over $stripe: ${contrast(t.secondary, behind)}", contrast(t.secondary, behind) >= 3f)
            }
        }
        val ny = Accents.first { it.occasion == Occasion.NewYear }
        assertTrue(contrast(ny.accent, ny.bg) >= 4.5f)
        assertTrue(contrast(body, ny.bg) >= 4.5f)
    }
}
