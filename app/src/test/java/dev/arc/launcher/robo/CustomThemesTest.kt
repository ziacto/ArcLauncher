package dev.arc.launcher.robo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.CustomTheme
import dev.arc.launcher.data.CustomThemes
import dev.arc.launcher.data.themeFor
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 36])
class CustomThemesTest {
    private val sample = CustomTheme(0, "Neon Sunset", 0xFFFF6A1A.toInt(), 0xFF4D7CFF.toInt(), 0xFF05070A.toInt(), Element.Fire, 1.2f, 2)

    @Test
    fun codeRoundTrip() {
        val code = CustomThemes.encode(sample)
        assertTrue(code.startsWith("ARC1:"))
        val back = CustomThemes.decode(code).getOrThrow()
        assertEquals(sample.copy(id = 0), back.copy(id = 0))
    }

    @Test
    fun rejectsGarbageAndClampsValues() {
        assertTrue(CustomThemes.decode("hello").isFailure)
        assertTrue(CustomThemes.decode("ARC1:!!!notbase64").isFailure)
        assertTrue(CustomThemes.decode("ARC1:").isFailure)
        val wild = "ARC1:" + android.util.Base64.encodeToString(
            """{"v":1,"n":"${"X".repeat(60)}","a":"#00FF00","b":"#FFFFFF","e":"Occasion","g":9,"i":42}""".toByteArray(),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
        val t = CustomThemes.decode(wild).getOrThrow()
        assertEquals(18, t.name.length)
        assertEquals(1.5f, t.glass)
        assertEquals(5, t.iconStyle)
        assertEquals(Element.None, t.element) // occasion art is reserved for built-ins
        val bg = androidx.compose.ui.graphics.Color(t.bg)
        assertTrue("background must be darkened", 0.2126f * bg.red + 0.7152f * bg.green + 0.0722f * bg.blue <= 0.13f)
        val future = "ARC1:" + android.util.Base64.encodeToString("""{"v":2,"a":"#00FF00","b":"#000000"}""".toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
        assertTrue(CustomThemes.decode(future).isFailure)
    }

    @Test
    fun saveResolveAndLimit() {
        CustomThemes.init(ApplicationProvider.getApplicationContext<Context>())
        CustomThemes.themes.value.forEach { CustomThemes.delete(it.id) }
        val saved = CustomThemes.save(sample)
        assertNotNull(saved)
        assertTrue(saved!!.id >= CustomThemes.BASE_ID)
        assertEquals("NEON SUNSET", themeFor(saved.id).name)
        assertEquals(Accents[3].name, themeFor(3).name)
        assertEquals(Accents[0].name, themeFor(99999).name)
        repeat(CustomThemes.MAX - 1) { CustomThemes.save(sample.copy(name = "T$it")) }
        assertNull(CustomThemes.save(sample.copy(name = "one too many")))
        CustomThemes.delete(saved.id)
        assertEquals(Accents[0].name, themeFor(saved.id).name)
    }
}
