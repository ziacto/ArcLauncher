package dev.arc.launcher.data.learn

import android.content.Context
import androidx.core.content.edit
import dev.arc.launcher.data.ai.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/** Sections of the hub the user can switch on or off. */
enum class LearnSource(val title: String, val subtitle: String, val defaultOn: Boolean = true) {
    FEATURED("Featured article", "Wikipedia's article of the day"),
    PICTURE("Picture of the day", "Wikimedia Commons"),
    SPACE("Space photo", "NASA (public domain unless credited)"),
    ON_THIS_DAY("On this day", "Events from history"),
    DID_YOU_KNOW("Did you know", "Short facts from new articles"),
    NEWS("In the news", "Wikipedia's current events"),
    MOST_READ("Most read", "What people read yesterday (unfiltered)"),
    FACTS("Quick facts", "Wikidata facts about your country"),
}

/** Hub preferences: chosen sources, content language and the Wi-Fi-only rule for offline packs. */
class LearnSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _sources = MutableStateFlow(readSources())
    val sources: StateFlow<Set<LearnSource>> = _sources

    private val _lang = MutableStateFlow(sp.getString(KEY_LANG, "").orEmpty())
    /** "" = follow the phone's language. */
    val lang: StateFlow<String> = _lang

    private val _wifiOnly = MutableStateFlow(sp.getBoolean(KEY_WIFI, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    fun setSource(s: LearnSource, on: Boolean) {
        val next = if (on) _sources.value + s else _sources.value - s
        sp.edit { putStringSet(KEY_SOURCES, next.map { it.name }.toSet()) }
        _sources.value = next
    }

    fun setLang(code: String) {
        sp.edit { putString(KEY_LANG, code) }
        _lang.value = code
    }

    fun setWifiOnly(on: Boolean) {
        sp.edit { putBoolean(KEY_WIFI, on) }
        _wifiOnly.value = on
    }

    private val _newsOn = MutableStateFlow(sp.getBoolean(KEY_NEWS, true))
    /** The News tab (Google News headlines for the user's country). */
    val newsOn: StateFlow<Boolean> = _newsOn

    fun setNewsOn(on: Boolean) { sp.edit { putBoolean(KEY_NEWS, on) }; _newsOn.value = on }

    private val _prefetchWifiOnly = MutableStateFlow(sp.getBoolean(KEY_PREFETCH_WIFI, false))
    /** Background refresh of Today only on unmetered networks. Off by default: the refresh is ~350 KB. */
    val prefetchWifiOnly: StateFlow<Boolean> = _prefetchWifiOnly

    fun setPrefetchWifiOnly(on: Boolean) { sp.edit { putBoolean(KEY_PREFETCH_WIFI, on) }; _prefetchWifiOnly.value = on }

    private val _prayerOn = MutableStateFlow(sp.getBoolean(KEY_PRAYER, true))
    /** Prayer times in the Nearby tab's conditions strip (fetched only together with the user's location). */
    val prayerOn: StateFlow<Boolean> = _prayerOn

    fun setPrayerOn(on: Boolean) { sp.edit { putBoolean(KEY_PRAYER, on) }; _prayerOn.value = on }

    private val _marketsOn = MutableStateFlow(sp.getBoolean(KEY_MARKETS, true))
    /** The small Markets card (gold, silver, FX) on Today. On by default. */
    val marketsOn: StateFlow<Boolean> = _marketsOn

    fun setMarketsOn(on: Boolean) { sp.edit { putBoolean(KEY_MARKETS, on) }; _marketsOn.value = on }

    /** Last background prefetch (epoch ms) and the day it ran for. */
    var prefetchLastAt: Long
        get() = sp.getLong(KEY_PREFETCH_AT, 0L)
        set(v) = sp.edit { putLong(KEY_PREFETCH_AT, v) }
    var prefetchLastDay: String
        get() = sp.getString(KEY_PREFETCH_DAY, "").orEmpty()
        set(v) = sp.edit { putString(KEY_PREFETCH_DAY, v) }

    /** The wiki language to use: the override, else the phone's language. */
    fun effectiveLang(): String = _lang.value.ifBlank { Learn.deviceLang() }

    private fun readSources(): Set<LearnSource> {
        val saved = sp.getStringSet(KEY_SOURCES, null) ?: return LearnSource.entries.filter { it.defaultOn }.toSet()
        return saved.mapNotNull { n -> LearnSource.entries.firstOrNull { it.name == n } }.toSet()
    }

    companion object {
        const val FILE = "arc_learn"
        private const val KEY_SOURCES = "sources"
        private const val KEY_LANG = "lang"
        private const val KEY_WIFI = "packs_wifi_only"
        private const val KEY_NEWS = "news_on"
        private const val KEY_PREFETCH_WIFI = "prefetch_wifi_only"
        private const val KEY_PRAYER = "prayer_on"
        private const val KEY_MARKETS = "markets_on"
        private const val KEY_PREFETCH_AT = "prefetch_at"
        private const val KEY_PREFETCH_DAY = "prefetch_day"
    }
}

/** Wikidata properties the question-shaped helper understands. */
enum class WikidataProperty(val id: String, val label: String, val unit: String = "") {
    POPULATION("P1082", "Population"),
    CAPITAL("P36", "Capital"),
    AREA("P2046", "Area", " km²"),
    CURRENCY("P38", "Currency"),
    OFFICIAL_LANGUAGE("P37", "Official language"),
    HEAD_OF_STATE("P35", "Head of state"),
    HEAD_OF_GOVERNMENT("P6", "Head of government"),
    INCEPTION("P571", "Founded"),
    CALLING_CODE("P474", "Calling code"),
    COUNTRY("P17", "Country"),
    BIRTH_DATE("P569", "Born"),
    ELEVATION("P2044", "Elevation", " m"),
    HIGHEST_POINT("P610", "Highest point"),
}

/** Result of [LearnRepository.today]: the feed (possibly from cache) and whether a refresh failed. */
data class TodayResult(val feed: DailyFeed?, val stale: Boolean, val error: String? = null)

/**
 * Public API of the Learn & Help hub (also meant for Andy's AI tools). Every call is main-safe (network on IO),
 * key-less, and returns null/empty instead of throwing when offline, except where noted.
 *
 *  - [today]          Wikipedia's featured content for a language, cache-first, English fallback for missing sections.
 *  - [wikiSummary]    "Tell me about X": one-paragraph Wikipedia summary (search fallback when the title is not exact).
 *  - [wikiSearch]     Title search → short cards; the top results carry their extract.
 *  - [wikidataFact]   Question-shaped: wikidataFact("Mount Everest", ELEVATION) → ["8,849 m"].
 *  - [wikidataValues] Same by ids: wikidataValues("Q878", "P36") → ["Abu Dhabi"].
 *  - [sparql]         Raw Wikidata SPARQL (rows of var → value) for anything else.
 *  - [countryFacts]   A handful of facts for an ISO-3166 country code.
 *  - [nasaImages]     NASA Image and Video Library search (public domain).
 *  - [spacePhoto]     NASA photo of the day: APOD with the user's key (or DEMO_KEY), library fallback.
 *  - AI summaries live in [LearnSummarizer] (Learn.summarizer(ctx).summarize(card, lang)).
 *
 * Every Wikipedia result carries [WikiCard.attribution] ("From Wikipedia · CC BY-SA 4.0" + link): show it.
 */
class LearnRepository(
    private val cache: LearnCache,
    private val transport: LearnTransport = LearnHttp.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val nasaKey: () -> String? = { null },
) {
    /** Today's cached feed for [lang] (merged with the English fallback), without touching the network. */
    fun cachedToday(lang: String): DailyFeed? {
        val date = today().toString()
        val own = cachedFeed(lang, date) ?: latestCachedFeed(lang)
        val en = if (lang == "en") null else cachedFeed("en", date) ?: latestCachedFeed("en")
        return merge(own, en, lang)
    }

    /**
     * Today's feed: served from cache when it is fresher than [REFRESH_MS] (so at most ~4 network fetches a day),
     * otherwise fetched; on failure the newest cached copy is returned with stale = true.
     */
    suspend fun today(lang: String, force: Boolean = false): TodayResult = withContext(Dispatchers.IO) {
        val d = today()
        val date = d.toString()
        var error: String? = null
        val own = feedFor(lang, d, force).onFailure { error = it.message }.getOrNull()
        val needsEnglish = lang != "en" && (own == null || own.featured == null || own.news.isEmpty() || own.didYouKnow.isEmpty() || own.onThisDay.isEmpty())
        val en = if (needsEnglish) feedFor("en", d, force).onFailure { if (own == null) error = it.message }.getOrNull() else null
        cache.trim(date)
        val merged = merge(own ?: latestCachedFeed(lang), en ?: if (needsEnglish) latestCachedFeed("en") else null, lang)
        TodayResult(merged, stale = own == null || merged?.date != date, error)
    }

    private fun feedFor(lang: String, d: LocalDate, force: Boolean): Result<DailyFeed> {
        val key = feedKey(lang, d.toString())
        val hit = cache.getText(key)
        if (hit != null && !force && clock() - hit.savedAt < REFRESH_MS) {
            return runCatching { LearnCodec.feedFromJson(hit.text) }
        }
        if (hit != null && force && clock() - hit.savedAt < MIN_FORCED_MS) {
            return runCatching { LearnCodec.feedFromJson(hit.text) }
        }
        return runCatching {
            val body = get(LearnUrls.feed(lang, d.year, d.monthValue, d.dayOfMonth), JSON, FEED_MAX)
            val feed = LearnParse.feed(body, lang, d.toString())
            cache.putText(key, LearnCodec.feedToJson(feed))
            feed
        } // on failure the caller falls back to the newest saved copy and marks it stale
    }

    private fun cachedFeed(lang: String, date: String): DailyFeed? =
        cache.getText(feedKey(lang, date))?.let { runCatching { LearnCodec.feedFromJson(it.text) }.getOrNull() }

    private fun latestCachedFeed(lang: String): DailyFeed? {
        var d = today()
        repeat(LearnCache.KEEP_DAYS) {
            cachedFeed(lang, d.toString())?.let { return it }
            d = d.minusDays(1)
        }
        return null
    }

    suspend fun wikiSummary(query: String, lang: String = Learn.deviceLang()): WikiCard? = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext null
        val direct = runCatching { LearnParse.summary(get(LearnUrls.summary(lang, q), JSON, SMALL_MAX), lang) }.getOrNull()
        if (direct != null && direct.extract.isNotBlank()) return@withContext direct
        val first = runCatching { LearnParse.search(get(LearnUrls.searchTitles(lang, q, 1), JSON, SMALL_MAX), lang) }.getOrNull()?.firstOrNull()
        val viaSearch = first?.let { runCatching { LearnParse.summary(get(LearnUrls.summary(lang, it.title), JSON, SMALL_MAX), lang) }.getOrNull() }
        viaSearch ?: direct ?: if (lang != "en") wikiSummary(q, "en") else null
    }

    /** Title search; the first [withExtracts] results are completed with their summary (in parallel). */
    suspend fun wikiSearch(query: String, lang: String = Learn.deviceLang(), limit: Int = 6, withExtracts: Int = 3): List<WikiCard> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext emptyList()
            val hits = LearnParse.search(get(LearnUrls.searchTitles(lang, q, limit), JSON, SMALL_MAX), lang)
            coroutineScope {
                hits.mapIndexed { i, card ->
                    async {
                        if (i >= withExtracts) card
                        else runCatching { LearnParse.summary(get(LearnUrls.summary(lang, card.title), JSON, SMALL_MAX), lang) }
                            .getOrNull()?.let { it.copy(thumbUrl = it.thumbUrl ?: card.thumbUrl) } ?: card
                    }
                }.awaitAll()
            }
        }

    /** Raw SPARQL against query.wikidata.org. Throws [LearnError] on failure (callers decide how to show it). */
    suspend fun sparql(query: String): List<Map<String, String>> = withContext(Dispatchers.IO) {
        LearnParse.sparql(get(LearnUrls.sparql(query), SPARQL_JSON, SMALL_MAX))
    }

    /** Values of [property] (e.g. "P36") on [entity] (e.g. "Q878"), labels in [lang] with English fallback. */
    suspend fun wikidataValues(entity: String, property: String, lang: String = Learn.deviceLang()): List<String> {
        require(Regex("Q\\d+").matches(entity) && Regex("P\\d+").matches(property)) { "Use Wikidata ids like Q878 and P36" }
        val langs = if (lang == "en") "en" else "$lang,en"
        val rows = runCatching {
            sparql("SELECT ?v ?vLabel WHERE { wd:$entity wdt:$property ?v . SERVICE wikibase:label { bd:serviceParam wikibase:language \"$langs\". } } LIMIT 10")
        }.getOrElse { return emptyList() }
        val unit = WikidataProperty.entries.firstOrNull { it.id == property }?.unit.orEmpty()
        return rows.mapNotNull { r -> (r["vLabel"] ?: r["v"])?.let { formatValue(it) + unit } }.distinct()
    }

    /** "What is the [property] of [subject]?" Resolves the subject with Wikidata's search, then reads the property. */
    suspend fun wikidataFact(subject: String, property: WikidataProperty, lang: String = Learn.deviceLang()): List<String> {
        val id = withContext(Dispatchers.IO) {
            runCatching {
                val url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&format=json&limit=1" +
                    "&language=${LearnHttp.enc(lang)}&uselang=${LearnHttp.enc(lang)}&search=${LearnHttp.enc(subject.trim())}"
                JSONObject(get(url, JSON, SMALL_MAX)).optJSONArray("search")?.optJSONObject(0)?.optString("id")
            }.getOrNull()
        }?.takeIf { it.matches(Regex("Q\\d+")) } ?: return emptyList()
        return wikidataValues(id, property.id, lang)
    }

    /** A few facts about a country by ISO-3166 alpha-2 code ("AE"), cached per day. */
    suspend fun countryFacts(iso2: String, lang: String = Learn.deviceLang()): List<Fact> = withContext(Dispatchers.IO) {
        val code = iso2.trim().uppercase(Locale.ROOT)
        if (!code.matches(Regex("[A-Z]{2}"))) return@withContext emptyList()
        val key = "facts_${code}_${lang}_${today()}"
        cache.getText(key)?.let { return@withContext runCatching { LearnCodec.factsFromJson(it.text) }.getOrDefault(emptyList()) }
        val langs = if (lang == "en") "en" else "$lang,en"
        val q = "SELECT ?c ?cLabel ?pop ?capitalLabel ?area ?currencyLabel ?languageLabel ?inception ?callingCode ?headLabel WHERE { " +
            "?c wdt:P297 \"$code\" . OPTIONAL { ?c wdt:P1082 ?pop } OPTIONAL { ?c wdt:P36 ?capital } OPTIONAL { ?c wdt:P2046 ?area } " +
            "OPTIONAL { ?c wdt:P38 ?currency } OPTIONAL { ?c wdt:P37 ?language } OPTIONAL { ?c wdt:P571 ?inception } " +
            "OPTIONAL { ?c wdt:P474 ?callingCode } OPTIONAL { ?c wdt:P35 ?head } " +
            "SERVICE wikibase:label { bd:serviceParam wikibase:language \"$langs\". } } LIMIT 40"
        val rows = runCatching { LearnParse.sparql(get(LearnUrls.sparql(q), SPARQL_JSON, SMALL_MAX)) }.getOrElse { return@withContext emptyList() }
        val facts = countryFactsFrom(rows)
        if (facts.isNotEmpty()) cache.putText(key, LearnCodec.factsToJson(facts))
        facts
    }

    suspend fun nasaImages(query: String, limit: Int = 6): List<SpacePhoto> = withContext(Dispatchers.IO) {
        runCatching { LearnParse.nasaSearch(get(LearnUrls.nasaSearch(query, limit.coerceIn(1, 20)), JSON, SMALL_MAX)) }
            .getOrDefault(emptyList()).take(limit)
    }

    /** NASA photo of the day, cached for the day. APOD first (user's key, else DEMO_KEY), then the image library. */
    suspend fun spacePhoto(force: Boolean = false): SpacePhoto? = withContext(Dispatchers.IO) {
        val key = "space_${today()}"
        val hit = cache.getText(key)
        if (hit != null && (!force || clock() - hit.savedAt < MIN_FORCED_MS)) return@withContext runCatching { LearnCodec.photoFromJson(hit.text) }.getOrNull()
        val apod = runCatching { LearnParse.apod(get(LearnUrls.apod(nasaKey()?.takeIf { it.isNotBlank() } ?: "DEMO_KEY"), JSON, SMALL_MAX)) }.getOrNull()
        val photo = apod ?: run {
            val topic = SPACE_TOPICS[(today().dayOfYear) % SPACE_TOPICS.size]
            nasaImages(topic, 10).filter { it.imageUrl != null }.let { list -> list.getOrNull(today().dayOfMonth % list.size.coerceAtLeast(1)) }
        }
        photo?.also { cache.putText(key, LearnCodec.photoToJson(it)) }
            ?: hit?.let { runCatching { LearnCodec.photoFromJson(it.text) }.getOrNull() }
    }

    /** Image bytes for a thumbnail the hub is about to show: disk cache first, then the network (capped at 1.5 MB). */
    suspend fun imageBytes(url: String, maxBytes: Int = IMAGE_MAX): ByteArray? = withContext(Dispatchers.IO) {
        val key = LearnCache.imageKey(url)
        cache.getBytes(key) ?: runCatching { transport.get(url, "image/*", maxBytes) }.getOrNull()?.also { cache.putBytes(key, it) }
    }

    /** Whether a thumbnail is already on disk (the prefetcher skips those). */
    fun hasImage(url: String): Boolean = cache.hasBytes(LearnCache.imageKey(url))

    fun cacheBytes(): Long = cache.sizeBytes()

    fun clearCache() = cache.clear()

    private fun get(url: String, accept: String, max: Int): String = String(transport.get(url, accept, max), Charsets.UTF_8)

    companion object {
        /** A day's feed is re-fetched at most every 6 hours (≤ 4 times a day). */
        const val REFRESH_MS = 6L * 60 * 60 * 1000
        /** Pull-to-refresh can't hammer the APIs: at most once every 15 minutes. */
        const val MIN_FORCED_MS = 15L * 60 * 1000
        const val JSON = "application/json"
        const val SPARQL_JSON = "application/sparql-results+json"
        const val FEED_MAX = 2 * 1024 * 1024
        const val SMALL_MAX = 512 * 1024
        const val IMAGE_MAX = 1536 * 1024
        private val SPACE_TOPICS = listOf("nebula", "galaxy", "Saturn", "Jupiter", "aurora from space", "Mars surface", "Earth from ISS", "star cluster", "Moon", "comet")

        fun feedKey(lang: String, date: String) = "feed_${lang}_$date"

        /** Fills sections missing in [own] (another language) from the English feed [en]. */
        fun merge(own: DailyFeed?, en: DailyFeed?, lang: String): DailyFeed? {
            if (own == null) return en
            if (en == null || lang == "en") return own
            return own.copy(
                featured = own.featured ?: en.featured,
                picture = own.picture ?: en.picture,
                news = own.news.ifEmpty { en.news },
                onThisDay = own.onThisDay.ifEmpty { en.onThisDay },
                didYouKnow = own.didYouKnow.ifEmpty { en.didYouKnow },
                mostRead = own.mostRead.ifEmpty { en.mostRead },
            )
        }

        /** Collapses the SPARQL cross-product rows into one fact per field (multi-valued fields joined). */
        fun countryFactsFrom(rows: List<Map<String, String>>): List<Fact> {
            fun all(k: String) = rows.mapNotNull { it[k] }.filter { it.isNotBlank() }.distinct()
            val out = mutableListOf<Fact>()
            all("cLabel").firstOrNull()?.let { out += Fact("Country", it) }
            all("capitalLabel").takeIf { it.isNotEmpty() }?.let { out += Fact("Capital", it.joinToString(", ")) }
            all("pop").maxByOrNull { it.toDoubleOrNull() ?: 0.0 }?.let { out += Fact("Population", formatValue(it)) }
            all("area").firstOrNull()?.let { out += Fact("Area", formatValue(it) + " km²") }
            all("languageLabel").takeIf { it.isNotEmpty() }?.let { out += Fact("Official language", it.joinToString(", ")) }
            all("currencyLabel").takeIf { it.isNotEmpty() }?.let { out += Fact("Currency", it.joinToString(", ")) }
            all("headLabel").takeIf { it.isNotEmpty() }?.let { out += Fact("Head of state", it.joinToString(", ")) }
            all("inception").firstOrNull()?.let { out += Fact("Founded", formatValue(it)) }
            all("callingCode").firstOrNull()?.let { out += Fact("Calling code", it) }
            return out
        }

        /** "9890400" → "9,890,400"; "1971-12-02T00:00:00Z" → "1971-12-02"; "1971-01-01T…" → "1971". */
        fun formatValue(v: String): String {
            val t = Regex("^([+-]?\\d{4})-(\\d{2})-(\\d{2})T").find(v)
            if (t != null) {
                val (y, m, d) = t.destructured
                return if (m == "01" && d == "01") y.trimStart('+') else "${y.trimStart('+')}-$m-$d"
            }
            val n = v.toDoubleOrNull() ?: return v
            if (v.contains("e", ignoreCase = true) && !v.startsWith("http")) return v
            return NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }.format(n)
        }
    }
}

/** Process-wide entry point: `Learn.get(context).wikiSummary("Dubai")`. */
object Learn {
    /** SecureStore named slot holding the user's own free NASA API key (api.nasa.gov). */
    const val NASA_KEY_SLOT = "nasa_api_key"

    @Volatile private var repo: LearnRepository? = null
    @Volatile private var settings: LearnSettings? = null
    @Volatile private var cache: LearnCache? = null
    @Volatile private var summarizer: LearnSummarizer? = null

    private fun cache(context: Context): LearnCache = cache ?: synchronized(this) {
        cache ?: LearnCache(File(context.applicationContext.cacheDir, "learn")).also { cache = it }
    }

    /** The hub's shared capped cache (also used by "For you"). */
    fun cacheFor(context: Context): LearnCache = cache(context)

    fun get(context: Context): LearnRepository = repo ?: synchronized(this) {
        repo ?: run {
            val app = context.applicationContext
            val secure = SecureStore(app)
            LearnRepository(
                cache(app),
                nasaKey = { runCatching { secure.getNamed(NASA_KEY_SLOT) }.getOrNull() },
            ).also { repo = it }
        }
    }

    /** "AI summary" helper using the user's configured AI; check [LearnSummarizer.isAvailable] before offering it. */
    fun summarizer(context: Context): LearnSummarizer = summarizer ?: synchronized(this) {
        summarizer ?: LearnSummarizer.create(context, cache(context)).also { summarizer = it }
    }

    fun settings(context: Context): LearnSettings = settings ?: synchronized(this) {
        settings ?: LearnSettings(context).also { settings = it }
    }

    /** Wiki language for the phone's language ("ar", "en", …); legacy Java codes mapped to Wikipedia's. */
    fun deviceLang(locale: Locale = Locale.getDefault()): String = when (val l = locale.language.lowercase(Locale.ROOT)) {
        "", "und" -> "en"
        "in" -> "id"
        "iw" -> "he"
        "ji" -> "yi"
        "nb", "nn" -> "no"
        else -> l
    }

    /** ISO country of the phone's locale, or "" when unknown. */
    fun deviceCountry(locale: Locale = Locale.getDefault()): String = locale.country.takeIf { it.length == 2 }.orEmpty()
}
