package dev.arc.launcher.emergency

import dev.arc.launcher.data.emergency.EmergencyContact
import dev.arc.launcher.data.emergency.EmergencyContacts
import dev.arc.launcher.data.emergency.EmergencyNumberTable
import dev.arc.launcher.data.emergency.EmergencySms
import dev.arc.launcher.data.emergency.FirstAidGuide
import dev.arc.launcher.data.emergency.GuideLang
import dev.arc.launcher.data.emergency.SirenTone
import dev.arc.launcher.data.emergency.SosMorse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.abs

/** Pure logic: no Android framework needed. */
class EmergencyLogicTest {
    @Test
    fun uaeNumbers() {
        val ae = EmergencyNumberTable.forCountry("ae")
        assertEquals("999", ae.general)
        assertEquals("999", ae.police)
        assertEquals("998", ae.ambulance)
        assertEquals("997", ae.fire)
        assertEquals(3, ae.services.size)
    }

    @Test
    fun commonCountriesAndFallback() {
        assertEquals("911", EmergencyNumberTable.forCountry("US").general)
        assertEquals("999", EmergencyNumberTable.forCountry("GB").general)
        assertEquals("112", EmergencyNumberTable.forCountry("DE").general)
        assertEquals("000", EmergencyNumberTable.forCountry("AU").general)
        assertEquals("911", EmergencyNumberTable.forCountry("SA").general)
        assertEquals("119", EmergencyNumberTable.forCountry("JP").ambulance)
        // Unknown, blank and null all fall back to 112, with no separate service buttons.
        listOf("ZZ", "", null).forEach {
            val n = EmergencyNumberTable.forCountry(it)
            assertEquals("112", n.general)
            assertTrue(n.services.isEmpty())
        }
        assertTrue(EmergencyNumberTable.forCountry("US").services.isEmpty())
    }

    @Test
    fun sosMorseTiming() {
        // Alternating ON/OFF starting with ON: S (3×1) O (3×3) S (3×1).
        val p = SosMorse.pattern(100)
        assertEquals(18, p.size)
        val on = p.filterIndexed { i, _ -> i % 2 == 0 }
        val off = p.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(listOf(100L, 100, 100, 300, 300, 300, 100, 100, 100), on)
        // Intra-letter gaps are 1 unit, letter gaps 3, the gap before repeating is a 7-unit word gap.
        assertEquals(listOf(100L, 100, 300, 100, 100, 300, 100, 100, 700), off)
        assertEquals(3400L, SosMorse.cycleMs(100))
        assertEquals(34 * SosMorse.DEFAULT_UNIT_MS, SosMorse.pattern().sum())
    }

    @Test
    fun sirenLoopsWithoutClick() {
        val pcm = SirenTone.pcm()
        assertEquals(SirenTone.SAMPLE_RATE / 2 * 2, pcm.size)
        // Starts at zero, and wrapping from the last sample to the first is no bigger a step than any step inside
        // the buffer: no click at the loop seam.
        assertEquals(0, pcm[0].toInt())
        val maxStep = (1 until pcm.size).maxOf { abs(pcm[it] - pcm[it - 1]) }
        assertTrue(abs(pcm[0] - pcm.last()) <= maxStep)
        assertTrue(pcm.maxOf { it.toInt() } > Short.MAX_VALUE * 0.9)
    }

    @Test
    fun smsBodyAndUri() {
        assertEquals("https://maps.google.com/?q=25.204800,55.270800", EmergencySms.mapsLink(25.2048, 55.2708))
        assertEquals(
            "I need help. My location: https://maps.google.com/?q=25.204800,55.270800",
            EmergencySms.body(25.2048, 55.2708),
        )
        assertEquals("I need help. My location: https://maps.google.com/?q=-33.868800,151.209300", EmergencySms.body(-33.8688, 151.2093))
        assertEquals("I need help.", EmergencySms.body(null, null))
        // Decimal commas from the phone's locale must never leak into the link.
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("https://maps.google.com/?q=1.500000,2.250000", EmergencySms.mapsLink(1.5, 2.25))
        } finally {
            Locale.setDefault(before)
        }
        assertEquals("smsto:+971501234567;0501112222", EmergencySms.smsUri(listOf("+971 50 123 4567", "050-111-2222", "050 111 2222")))
        assertEquals("smsto:", EmergencySms.smsUri(emptyList()))
        assertEquals("+97150", EmergencySms.cleanNumber(" +971 (50) "))
    }

    @Test
    fun contactsRoundTrip() {
        val list = listOf(EmergencyContact("Mum", "+971501234567"), EmergencyContact("Ali\tB", "050"))
        val back = EmergencyContacts.decode(EmergencyContacts.encode(list))
        assertEquals(listOf(EmergencyContact("Mum", "+971501234567"), EmergencyContact("Ali B", "050")), back)
        assertTrue(EmergencyContacts.decode(null).isEmpty())
        val four = (1..4).map { EmergencyContact("c$it", "$it") }
        assertEquals(3, EmergencyContacts.decode(EmergencyContacts.encode(four)).size)
    }

    @Test
    fun guideParser() {
        val t = FirstAidGuide.parse(
            """
            # comment
            ## a | Alpha
            ! Careful
            1. one
            continued
            2) two
            ## empty | Has no steps
            ## b | Beta
            ١. Arabic-Indic numeral step
            """.trimIndent()
        )
        assertEquals(listOf("a", "b"), t.map { it.id })
        assertEquals("Careful", t[0].note)
        assertEquals(listOf("one continued", "two"), t[0].steps)
        assertEquals(listOf("Arabic-Indic numeral step"), t[1].steps)
        assertEquals("Alpha. Careful 1. one continued 2. two", t[0].spoken())
        assertEquals(GuideLang.AR, FirstAidGuide.defaultLang(Locale("ar", "AE")))
        assertEquals(GuideLang.EN, FirstAidGuide.defaultLang(Locale.US))
    }
}
