package dev.arc.launcher.robo

import android.content.ComponentName
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Search ranking and A–Z bucketing. Needs Robolectric only for ComponentName/UserHandle. */
@RunWith(AndroidJUnit4::class)
class AppSearchTest {

    private fun app(label: String) = AppInfo(
        key = "pkg.$label/.Main#0",
        label = label,
        component = ComponentName("pkg.${label.hashCode()}", ".Main"),
        user = Process.myUserHandle(),
        isWork = false,
    )

    private val apps = listOf(
        "Calculator", "Calendar", "Camera", "Google Maps", "Maps Lite", "My Clock", "Café Finder",
        "Microsoft Teams", "YouTube Music", "Zoom",
    ).map(::app)

    private fun rank(q: String) = AppSearch.rank(apps, q).map { it.label }

    @Test
    fun prefixBeatsWordBeatsInitialsBeatsSubstring() {
        // "ma": prefix "Maps Lite"; word-start "Google Maps"; no initials; substring none else
        assertEquals(listOf("Maps Lite", "Google Maps"), rank("ma").take(2))
        // "mt": initials of "Microsoft Teams"
        assertEquals("Microsoft Teams", rank("mt").first())
        // "lock": substring of "My Clock"
        assertEquals(listOf("My Clock"), rank("lock"))
    }

    @Test
    fun fuzzySubsequenceOnlyForThreeOrMoreChars() {
        assertTrue("clc should fuzzy-match Calculator", "Calculator" in rank("clc"))
        assertTrue("two letters must not fuzzy match", rank("zc").isEmpty())
    }

    @Test
    fun diacriticsAreIgnored() {
        assertEquals("Café Finder", rank("cafe").first())
        assertEquals("Café Finder", rank("CAFÉ").first())
    }

    @Test
    fun blankQueryReturnsEverythingInOriginalOrder() {
        assertEquals(apps.map { it.label }, rank(""))
        assertEquals(apps.map { it.label }, rank("   "))
    }

    @Test
    fun emojiAndSymbolsDoNotCrash() {
        assertTrue(rank("🔥").isEmpty())
        assertTrue(rank("(*&^").isEmpty())
    }

    @Test
    fun rankingIsStableForTies() {
        // All three "Ca…" apps tie on prefix and must keep their input order.
        assertEquals(listOf("Calculator", "Calendar", "Camera"), rank("ca").take(3))
    }

    @Test
    fun letterBuckets() {
        assertEquals('C', app("camera").letter)
        assertEquals('E', app("Écran").letter)
        assertEquals('#', app("7-Zip").letter)
        assertEquals('#', app("微信").letter)
        assertEquals('#', app("Яндекс").letter)
        assertEquals('#', app("").letter)
        assertEquals('Z', app("  zoom").letter)
    }
}
