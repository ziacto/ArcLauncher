package dev.arc.launcher.unit

import dev.arc.launcher.data.ai.ChatMemory
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.voice.CloudVoice
import dev.arc.launcher.data.voice.CloudVoiceHealth
import dev.arc.launcher.data.voice.CloudVoiceKey
import dev.arc.launcher.data.voice.CloudVoices
import dev.arc.launcher.data.voice.SystemVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException
import java.util.Locale

/** Cloud voice choice, key choice, failure memory, and picking phone voices across languages. */
class CloudVoiceTest {

    // ---- Cloud voices by language ----

    @Test fun cloudVoiceFollowsTheLanguage() {
        assertEquals("am_michael", CloudVoices.pick("en", "US", null))
        assertEquals("af_heart", CloudVoices.pick("en", "US", "af_heart"))
        assertEquals("bm_george", CloudVoices.pick("en", "GB", null))
        assertEquals("bf_emma", CloudVoices.pick("en", "GB", "bf_emma"))
        // An English voice can't speak Spanish: the language's own default replaces it.
        assertEquals("em_alex", CloudVoices.pick("es", "MX", "am_michael"))
        assertEquals("ff_siwis", CloudVoices.pick("fr", "", null))
        assertEquals("jf_alpha", CloudVoices.pick("ja", "JP", "jf_alpha"))
        // Kokoro doesn't speak German or Arabic: the phone voice takes over.
        assertNull(CloudVoices.pick("de", "DE", "am_michael"))
        assertNull(CloudVoices.pick("ar", "", null))
        assertEquals(17, CloudVoices.ENGLISH.size)
        assertEquals("Michael (US, male)", CloudVoices.label("am_michael"))
        assertEquals("Emma (UK, female)", CloudVoices.label("bf_emma"))
    }

    // ---- Which key pays ----

    @Test fun openCodeKeyIsReusedOnlyForOpenCodeProviders() {
        assertEquals("oc-ai", CloudVoiceKey.choose(ProviderKind.OPENCODE_GO, true, "oc-ai", "own"))
        assertEquals("oc-ai", CloudVoiceKey.choose(ProviderKind.OPENCODE_ZEN, true, "oc-ai", null))
        assertEquals("own", CloudVoiceKey.choose(ProviderKind.OPENCODE_GO, false, "oc-ai", "own"))
        assertEquals("own", CloudVoiceKey.choose(ProviderKind.CLAUDE, true, "sk-ant", "own"))
        assertNull(CloudVoiceKey.choose(ProviderKind.CLAUDE, true, "sk-ant", null))
        assertNull(CloudVoiceKey.choose(ProviderKind.OPENCODE_GO, true, "  ", "own"))
        assertTrue(CloudVoiceKey.reusable(ProviderKind.OPENCODE_GO))
        assertFalse(CloudVoiceKey.reusable(ProviderKind.OPENAI))
    }

    // ---- Failure memory ----

    @Test fun failureIsRememberedForTenMinutesAndAnnouncedOnce() {
        val h = CloudVoiceHealth()
        assertTrue(h.available(1_000L))
        assertFalse("nothing failed yet", h.shouldAnnounce())
        h.failed(10_000L, "No OpenCode Zen balance — top up at opencode.ai")
        assertFalse(h.available(10_000L + 60_000L))
        assertFalse(h.available(10_000L + CloudVoiceHealth.HOLD_MS - 1))
        assertTrue(h.available(10_000L + CloudVoiceHealth.HOLD_MS))
        assertTrue(h.shouldAnnounce())
        assertFalse(h.shouldAnnounce())
        h.failed(20 * 60_000L, "again")
        assertFalse("said once per session", h.shouldAnnounce())
        h.reset()
        assertTrue(h.available(20 * 60_000L + 1))
        assertNull(h.reason)
    }

    @Test fun failuresReadAsPlainWords() {
        assertEquals("No OpenCode Zen balance — top up at opencode.ai", CloudVoice.explain(CloudVoice.HttpError(402)))
        assertTrue(CloudVoice.explain(CloudVoice.HttpError(401)).startsWith("Key not accepted"))
        assertTrue(CloudVoice.explain(UnknownHostException("opencode.ai")).startsWith("Can't reach"))
    }

    // ---- Phone voices across languages ----

    private fun v(name: String, lang: String, country: String, network: Boolean, quality: Int = 400) =
        SystemVoice.Option(name, country, network, quality, 200, lang)

    private val voices = listOf(
        v("en-us-x-tpf-local", "en", "US", false), v("en-us-x-iol-network", "en", "US", true),
        v("en-gb-x-gba-network", "en", "GB", true), v("en-gb-x-rjs-local", "en", "GB", false),
        v("es-es-x-eea-local", "es", "ES", false), v("es-es-x-eed-network", "es", "ES", true),
        v("es-us-x-esd-local", "es", "US", false), v("es-us-x-esc-network", "es", "US", true),
        v("fr-fr-x-frb-local", "fr", "FR", false), v("fr-ca-x-caa-network", "fr", "CA", true),
        v("hi-in-x-hia-local", "hi", "IN", false),
    )

    @Test fun voicePickingFollowsLanguageAndAccent() {
        // English: Andy's usual US network voice unless the user picked an accent.
        assertEquals("en-us-x-iol-network", SystemVoice.pick(voices, true, null, Locale.UK))
        assertEquals("en-gb-x-gba-network", SystemVoice.pick(voices, true, null, Locale.UK, exactAccent = true))
        assertEquals("en-gb-x-rjs-local", SystemVoice.pick(voices, false, null, Locale.UK, exactAccent = true))
        // Spanish: the bare language means Spain; an accent picks its country.
        assertEquals("es-es-x-eed-network", SystemVoice.pick(voices, true, null, Locale.forLanguageTag("es")))
        assertEquals("es-us-x-esc-network", SystemVoice.pick(voices, true, null, Locale.forLanguageTag("es-US"), true))
        assertEquals("es-us-x-esd-local", SystemVoice.pick(voices, false, null, Locale.forLanguageTag("es-US"), true))
        assertEquals("es-es-x-eea-local", SystemVoice.pick(voices, false, null, Locale.forLanguageTag("es")))
        // French: no network voice for France, so another French network voice beats an English one.
        assertEquals("fr-ca-x-caa-network", SystemVoice.pick(voices, true, null, Locale.FRANCE))
        assertEquals("fr-fr-x-frb-local", SystemVoice.pick(voices, false, null, Locale.FRANCE))
        // Hindi has only an on-device voice: used even when network voices are preferred.
        assertEquals("hi-in-x-hia-local", SystemVoice.pick(voices, true, null, Locale.forLanguageTag("hi")))
        // A picked voice wins only within the language; a language with no voices falls back to English.
        assertEquals("es-us-x-esd-local", SystemVoice.pick(voices, true, "es-us-x-esd-local", Locale.forLanguageTag("es")))
        assertEquals("es-es-x-eed-network", SystemVoice.pick(voices, true, "en-us-x-tpf-local", Locale.forLanguageTag("es")))
        assertEquals("en-us-x-iol-network", SystemVoice.pick(voices, true, null, Locale.GERMANY))
    }

    @Test fun languagesAreListedSearchedAndSplitByAccent() {
        val langs = SystemVoice.languages(voices)
        assertEquals(listOf("en", "fr", "hi", "es"), langs.map { it.code }) // by English name
        assertEquals("Español", langs.first { it.code == "es" }.name)
        assertEquals(listOf("es"), SystemVoice.search(langs, "spa").map { it.code })
        assertEquals(listOf("es"), SystemVoice.search(langs, "españ").map { it.code })
        assertEquals(listOf("fr"), SystemVoice.search(langs, "FR").map { it.code })
        assertEquals(langs, SystemVoice.search(langs, " "))
        assertEquals(listOf("ES" to "Spain", "US" to "United States"), SystemVoice.accents(voices, "es"))
        assertEquals("Spanish (Mexico)", SystemVoice.displayName("es-MX"))
        assertEquals("French", SystemVoice.displayName("fr"))
        val labels = SystemVoice.labels(voices.filter { it.language == "es" }).toMap()
        assertEquals("Spanish (United States) voice 1 (online, more natural)", labels["es-us-x-esc-network"])
    }

    // ---- Reply language (per-turn note, never the system prompt) ----

    @Test fun replyLanguageGoesInTheTurnNote() {
        assertEquals("Reply in the language the user speaks.", ChatMemory.replyNote(null))
        assertEquals("Reply in Spanish.", ChatMemory.replyNote("es-MX"))
        assertEquals("", ChatMemory.replyNote("en-GB"))
        val turn = ChatMemory.userTurn("hola", "Today is X.", emptyList(), null, ChatMemory.replyNote("es"))
        assertEquals("hola\n\n(Context: Today is X. Reply in Spanish.)", turn)
        assertEquals("hola", ChatMemory.stripContext(turn))
    }
}
