package dev.arc.launcher.data.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Picks the voice the phone's speech engine speaks with. Online, Google's network neural voices sound far more natural
 * than the on-device ones, so they win while the phone has a validated connection (in a fixed order, so Andy always
 * sounds like the same person); offline, or after a network voice fails, the best installed on-device voice is used.
 * A voice the user picked in settings beats both.
 */
object SystemVoice {
    /** Google's engine: the one Google Assistant speaks with. Used when installed, the default engine otherwise. */
    const val GOOGLE_ENGINE = "com.google.android.tts"

    /** Network voices in the order Andy prefers them; any other US network voice comes after these. */
    val PREFERRED_NETWORK = listOf("en-us-x-iol-network", "en-us-x-tpd-network")

    /** An engine voice reduced to what choosing and labelling need (plain values, so the rules test on the JVM). */
    data class Option(val name: String, val country: String, val network: Boolean, val quality: Int, val latency: Int, val language: String = "en")

    private fun Voice.option() = Option(name, locale.country, isNetworkConnectionRequired, quality, latency, locale.language)

    /** Installed voices of [tts]'s engine, every language (voices that still need a download are left out). */
    fun installed(tts: TextToSpeech): List<Voice> = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }

    fun options(voices: Collection<Voice>): List<Option> = voices.map { it.option() }

    /** Installed English voices of [tts]'s engine. */
    fun english(tts: TextToSpeech): List<Voice> = installed(tts).filter { it.locale.language == "en" }

    /** Installed voices of [tts]'s engine for [locale]'s language (and its country, when [locale] names one). */
    fun forLocale(tts: TextToSpeech, locale: Locale): List<Voice> = installed(tts).filter {
        it.locale.language == locale.language && (locale.country.isEmpty() || it.locale.country == locale.country)
    }

    /**
     * The voice to speak [locale]'s language with: [chosen] if installed, else (when [network] is allowed) a
     * preferred network voice, else the best on-device voice. [exactAccent]: the user picked [locale]'s country.
     */
    fun best(tts: TextToSpeech, network: Boolean = false, chosen: String? = null, locale: Locale = Locale.getDefault(), exactAccent: Boolean = false): Voice? {
        val voices = installed(tts)
        val name = pick(voices.map { it.option() }, network, chosen, locale, exactAccent) ?: return null
        return voices.firstOrNull { it.name == name }
    }

    /**
     * [best]'s rule on plain [Option]s. Only voices of [locale]'s language count (English when the engine has none
     * for it, so Andy still speaks). English keeps Andy's usual US network voice unless the user picked an accent;
     * other languages prefer [locale]'s country, or the language's main country when the locale names none.
     */
    fun pick(options: List<Option>, network: Boolean, chosen: String?, locale: Locale = Locale.getDefault(), exactAccent: Boolean = false): String? {
        val lang = locale.language.ifEmpty { "en" }
        val pool = options.filter { it.language == lang }.ifEmpty { options.filter { it.language == "en" } }
        if (pool.isEmpty()) return null
        val poolLang = pool.first().language
        chosen?.let { c -> pool.firstOrNull { it.name == c }?.let { return it.name } }
        val country = when {
            poolLang != lang -> "US"
            poolLang == "en" && !exactAccent -> if (network) "US" else locale.country.ifEmpty { "US" }
            else -> locale.country.ifEmpty { MAIN_COUNTRY[lang] ?: lang.uppercase(Locale.ROOT) }
        }
        if (network) {
            val net = pool.filter { it.network }
            val local = net.filter { it.country == country }
            if (poolLang == "en" && country == "US") PREFERRED_NETWORK.firstOrNull { p -> local.any { it.name == p } }?.let { return it }
            // English keeps to the accent (Andy shouldn't change nationality); other languages take any network voice.
            val candidates = local.ifEmpty { if (poolLang == "en") emptyList() else net }
            candidates.sortedBy { it.name }.maxWithOrNull(compareBy<Option>({ it.quality }, { it.country == country }))?.let { return it.name }
        }
        return pool.filter { !it.network }.maxWithOrNull(
            compareBy<Option>(
                { it.country == country && exactAccent }, // an accent the user picked beats quality
                { it.quality },                // neural voices report VERY_HIGH
                { it.country == country },
                { -it.latency },
            ).thenByDescending { it.name }     // stable tie-break: the same voice every time
        )?.name
    }

    /** The country a bare language code most likely means (Spanish → Spain, Portuguese → Brazil). */
    private val MAIN_COUNTRY = mapOf(
        "en" to "US", "es" to "ES", "pt" to "BR", "fr" to "FR", "de" to "DE", "it" to "IT", "ja" to "JP", "zh" to "CN",
        "hi" to "IN", "ko" to "KR", "ar" to "XA", "ur" to "PK", "bn" to "IN", "ta" to "IN", "sv" to "SE", "da" to "DK",
        "nb" to "NO", "cs" to "CZ", "el" to "GR", "uk" to "UA", "vi" to "VN", "fil" to "PH", "ms" to "MY", "he" to "IL",
    )

    /** A language the engine can speak: ISO code and its name in that language's own display ("Español"). */
    data class Language(val code: String, val name: String, val englishName: String)

    /** Languages with at least one voice in [options], sorted by English name. */
    fun languages(options: List<Option>): List<Language> = options.map { it.language }.filter { it.isNotEmpty() }.distinct()
        .map { code ->
            val l = Locale.forLanguageTag(code)
            val english = l.getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
            val own = l.getDisplayLanguage(l).ifBlank { english }.replaceFirstChar { it.titlecase(l) }
            Language(code, own, english)
        }
        .sortedBy { it.englishName.lowercase(Locale.ROOT) }

    /** [languages] whose English or own name (or code) starts a word with [query], ignoring case. */
    fun search(languages: List<Language>, query: String): List<Language> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return languages
        return languages.filter { l ->
            l.code == q || listOf(l.englishName, l.name).any { n -> n.lowercase(Locale.ROOT).split(' ', '(', '-').any { it.startsWith(q) } }
        }
    }

    /** Countries (accents) [language] has voices for, as (country code, display name), sorted by name. */
    fun accents(options: List<Option>, language: String): List<Pair<String, String>> =
        options.filter { it.language == language && it.country.isNotEmpty() }.map { it.country }.distinct()
            .map { it to (Locale.forLanguageTag("$language-$it").getDisplayCountry(Locale.ENGLISH).ifBlank { it }) }
            .sortedBy { it.second }

    /** "es-MX" → "Spanish (Mexico)", "fr" → "French". */
    fun displayName(tag: String): String {
        val l = Locale.forLanguageTag(tag)
        val lang = l.getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }
        return if (l.country.isEmpty()) lang else "$lang (${l.getDisplayCountry(Locale.ENGLISH)})"
    }

    /** True when the phone has a working (validated) internet connection right now. */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Friendly names for a voice picker, in display order: "US voice 3 (online, more natural)". Numbered per
     * country so the user can tell voices apart without seeing engine ids.
     */
    fun labels(options: List<Option>): List<Pair<String, String>> {
        val sorted = options.sortedWith(compareBy<Option>({ it.country != "US" }, { it.country }, { !it.network }, { it.name }))
        val counters = HashMap<String, Int>()
        return sorted.map { o ->
            val region = if (o.language == "en") REGIONS[o.country] ?: o.country.ifBlank { "English" }
                else Locale.forLanguageTag(if (o.country.isEmpty()) o.language else "${o.language}-${o.country}").let { l ->
                    l.getDisplayLanguage(Locale.ENGLISH) + if (o.country.isEmpty()) "" else " (${l.getDisplayCountry(Locale.ENGLISH)})"
                }
            val n = (counters[region] ?: 0) + 1
            counters[region] = n
            o.name to "$region voice $n (${if (o.network) "online, more natural" else "on-device"})"
        }
    }

    fun labels(voices: Collection<Voice>): List<Pair<String, String>> = labels(voices.map { it.option() })

    private val REGIONS = mapOf("US" to "US", "GB" to "UK", "AU" to "Australian", "IN" to "Indian", "NG" to "Nigerian", "CA" to "Canadian", "IE" to "Irish", "ZA" to "South African")

    /** Splits streamed text into sentences that are ready to speak; the unfinished tail is returned separately. */
    fun takeSentences(buffer: String): Pair<List<String>, String> {
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < buffer.length) {
            val c = buffer[i]
            val end = (c == '.' || c == '!' || c == '?' || c == '\n') &&
                (i + 1 == buffer.length || buffer[i + 1].isWhitespace())
            // Wait for the character after the punctuation: "3.5" or "e.g." mustn't end a sentence early.
            if (end && i + 1 < buffer.length) {
                buffer.substring(start, i + 1).trim().takeIf { it.isNotEmpty() }?.let(out::add)
                start = i + 1
            }
            i++
        }
        return out to buffer.substring(start)
    }
}
