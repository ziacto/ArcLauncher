package dev.arc.launcher.zim

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.zim.ZimLibrary
import dev.arc.launcher.ui.zim.ZimWebClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The public library API (search / article / main page) and the WebView's offline request handling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZimLibraryTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = File(ctx.cacheDir, "zimlib").apply { deleteRecursively(); mkdirs() }
    private val lib = ZimLibrary(ctx, "zim_test_${System.nanoTime()}")

    @After fun cleanup() { lib.packs.value.forEach { lib.remove(it.id) } }

    @Test fun addSearchAndReadArticles() = runBlocking {
        val a = lib.addFile(ZimFixture.newLayout(File(dir, "wikipedia_en_test.zim")))
        val b = lib.addFile(ZimFixture.oldLayout(File(dir, "old_fr.zim")))
        assertEquals(listOf("Test Wikipedia", "Old Layout Pack"), lib.packs.value.map { it.title })
        assertEquals("eng", a.language)
        assertEquals("English", ZimLibrary.languageName(a.language))
        assertNotNull(a.iconPath)
        assertTrue(File(a.iconPath!!).length() > 0)
        assertTrue(a.sizeBytes > 0)

        // Search spans both packs; redirect titles lead to their target.
        val hits = lib.search("alpha", 10)
        assertEquals(setOf(a.id to "C/Alpha", b.id to "A/Alpha"), hits.map { it.packId to it.path }.toSet())
        assertEquals("C/Alpha", lib.search("gamma").first { it.packId == a.id }.path)

        assertEquals("C/Alpha", lib.mainPage(a.id))
        assertEquals("A/Alpha", lib.mainPage(b.id))

        val text = lib.article(a.id, "C/Gamma")!!
        assertTrue(text, text.startsWith("Alpha\n\n"))
        assertTrue(text.contains("first letter of the Greek alphabet"))
        assertFalse(text.contains("tracking"))
        assertEquals(lib.article(a.id, "Beta"), lib.article(a.id, "C/Beta"))
        assertTrue(lib.article(b.id, "A/Beta")!!.contains("second letter"))
        assertNull(lib.article(a.id, "C/logo.png")) // not text
        assertNull(lib.article("nope", "C/Alpha"))
        assertEquals("Alpha", lib.title(a.id, "C/Gamma"))

        // Adding the same file again keeps one pack.
        lib.addFile(File(dir, "wikipedia_en_test.zim"))
        assertEquals(2, lib.packs.value.size)

        // Packs persist.
        lib.remove(b.id)
        assertEquals(listOf(a.id), lib.packs.value.map { it.id })
    }

    @Test fun webClientServesOnlyThePack() = runBlocking {
        val p = lib.addFile(ZimFixture.newLayout(File(dir, "web.zim")))
        val client = ZimWebClient(lib, css = { "body{color:red}" }, onExternalLink = {})
        fun get(path: String, main: Boolean = false) = client.serve(Uri.parse(ZimWebClient.urlFor(p.id, path)), main)

        val page = get("C/Alpha", main = true)
        assertEquals(200, page.statusCode)
        assertEquals("text/html", page.mimeType)
        val html = page.data.readBytes().toString(Charsets.UTF_8)
        assertTrue(html.contains("<style id=\"andy-reader\">body{color:red}</style>"))
        assertTrue(html.indexOf("andy-reader") < html.indexOf("<title>"))

        val css = get("C/style.css")
        assertEquals("text/css", css.mimeType)
        assertEquals("h1{font-weight:bold}", css.data.readBytes().toString(Charsets.UTF_8))
        assertEquals("image/png", get("C/logo.png").mimeType)

        // Relative links resolve against the article URL: "logo.png" from /<id>/C/Alpha → /<id>/C/logo.png.
        val resolved = Uri.parse(ZimWebClient.urlFor(p.id, "C/Alpha")).buildUpon().path("/${p.id}/C/logo.png").build()
        assertEquals(p.id to "C/logo.png", ZimWebClient.parse(resolved))

        // A redirect opened as a page bounces (no JS) to its target's own URL.
        val redirect = get("C/Gamma", main = true).data.readBytes().toString(Charsets.UTF_8)
        assertTrue(redirect, redirect.contains("http-equiv=\"refresh\"") && redirect.contains("/C/Alpha"))

        assertEquals(404, get("C/Missing").statusCode)
        // Nothing else is fetched: other hosts and schemes get an empty 403.
        for (u in listOf("https://example.org/alpha", "http://andy-zim.invalid/${p.id}/C/Alpha", "https://upload.wikimedia.org/x.png")) {
            val r = client.serve(Uri.parse(u))
            assertEquals(u, 403, r.statusCode)
            assertEquals(0, r.data.readBytes().size)
        }
    }

    @Test fun urlsRoundTripAndAreDecoded() {
        for (path in listOf("C/Paris", "C/Café au lait", "C/A/B c", "C/index.html?param=value", "C/100%_juice", "-/s/style.css")) {
            val url = ZimWebClient.urlFor("abc123", path)
            assertEquals(path, "abc123" to path, ZimWebClient.parse(Uri.parse(url)))
        }
        assertNull(ZimWebClient.parse(Uri.parse("https://example.org/abc/C/Paris")))
        assertNull(ZimWebClient.parse(Uri.parse("https://andy-zim.invalid/abc")))
    }

    @Test fun readerCssFollowsTheme() {
        val dark = ZimWebClient.readerCss(0x05070A, 0xE6EDF3, 0x7D8590, 0x00E5FF, dark = true)
        assertTrue(dark.contains("background:#05070a") && dark.contains("color:#e6edf3") && dark.contains("#00e5ff"))
        assertTrue(dark.contains("background-color:transparent"))
        val light = ZimWebClient.readerCss(0xFFFFFF, 0x111111, 0x666666, 0x0055AA, dark = false)
        assertFalse(light.contains("background-color:transparent"))
        assertEquals("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style id=\"andy-reader\">x</style><p>hi</p>", ZimWebClient.inject("<p>hi</p>", "x"))
    }
}
