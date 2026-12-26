package dev.arc.launcher.data.nearby

import android.content.Context
import android.telephony.TelephonyManager
import dev.arc.launcher.data.learn.Learn
import dev.arc.launcher.data.learn.LearnCache
import dev.arc.launcher.data.learn.LearnHttp
import dev.arc.launcher.data.learn.LearnTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Public API of the hub's local features (also meant for Andy's AI tools). Main-safe (network on IO), key-less,
 * cache-first, and never throws for network trouble: a failed refresh returns the last saved copy with stale = true
 * (and its savedAt, so callers can say how old it is); nothing saved yet → an empty result with [error].
 *
 *  - [localNews]  (country "AE", lang "ar") → top headlines for that country in that language (Google News RSS),
 *                 cached [NEWS_TTL_MS] (1 h). Headline, publisher, time and link only.
 *  - [cityNews]   ("Dubai", lang) → Google News' local section for a city ("near me", only after location consent).
 *  - [nearby]     (lat, lng, categories) → nearest hospitals, pharmacies, police, … from OpenStreetMap, sorted by
 *                 distance; cached a day per ~1 km cell ([NEARBY_TTL_MS]); the query uses the cell centre.
 *                 Default categories: the emergency-help group; [nearbyAll] adds the everyday group (2 queries).
 *  - [topicNews]  (topic, country, lang) → headlines about an interest ("For you"), cached 6 h.
 *  - [aroundYou]  (lat, lng, lang) → Wikipedia articles about places within 10 km (GeoSearch), cached a day.
 *  - [conditions] (lat, lng) → weather + heat level, air quality, M4.5+ quakes within 500 km (past day), prayer
 *                 times; cached [CONDITIONS_TTL_MS] (1 h) per ~5 km cell.
 *
 * Callers must already hold the user's consent for a position: the repository never asks for or reads location.
 */
class NearbyRepository(
    private val cache: LearnCache,
    private val transport: LearnTransport = LearnHttp.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    /** Last Overpass network query per category set (one query per group, rate-limited separately). */
    private val lastOverpassAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // ------------------------------------------------------------------ news

    fun cachedNews(country: String, lang: String): NewsResult? =
        cache.getText(newsKey(country, lang))?.let { e -> runCatching { NearbyCodec.newsFromJson(e.text).copy(savedAt = e.savedAt) }.getOrNull() }

    suspend fun localNews(country: String, lang: String, force: Boolean = false): NewsResult = withContext(Dispatchers.IO) {
        val cc = country.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "US"
        val l = lang.trim().lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
        val key = newsKey(cc, l)
        val hit = cache.getText(key)
        val age = hit?.let { clock() - it.savedAt } ?: Long.MAX_VALUE
        if (hit != null && (age < NEWS_TTL_MS && !force || force && age < MIN_FORCED_MS)) {
            runCatching { return@withContext NearbyCodec.newsFromJson(hit.text).copy(savedAt = hit.savedAt) }
        }
        runCatching { fetchNews(cc, l) }.fold(
            onSuccess = { r ->
                cache.putText(key, NearbyCodec.newsToJson(r))
                r.copy(savedAt = clock())
            },
            onFailure = { e ->
                hit?.let { runCatching { NearbyCodec.newsFromJson(it.text).copy(savedAt = it.savedAt, stale = true, error = e.message) }.getOrNull() }
                    ?: NewsResult(emptyList(), NewsEdition(l, cc, countryName(cc, l)), 0, stale = true, error = e.message ?: "Network error")
            },
        )
    }

    private fun fetchNews(cc: String, lang: String): NewsResult {
        val name = countryName(cc, lang)
        val noEdition = cache.getText("gn_noed_${lang}_$cc")?.takeIf { clock() - it.savedAt < NO_EDITION_TTL_MS }?.text
        if (noEdition == null) {
            val feed = NearbyParse.rss(get(NearbyUrls.googleTop(lang, cc)))
            if (feed.gl.equals(cc, ignoreCase = true) || feed.gl == null && feed.items.isNotEmpty()) {
                return NewsResult(feed.items, NewsEdition(lang, cc, "Top stories · $name"), clock())
            }
            // Google has no edition for this pair and served another country's front page: search instead.
            val landed = listOf(feed.hl ?: "en-US", feed.gl ?: "US", feed.ceid ?: "US:en").joinToString("|")
            cache.putText("gn_noed_${lang}_$cc", landed)
            return searchNews(cc, landed)
        }
        return searchNews(cc, noEdition)
    }

    private fun searchNews(cc: String, landed: String): NewsResult {
        val (hl, gl, ceid) = landed.split('|').let { Triple(it[0], it.getOrElse(1) { "US" }, it.getOrElse(2) { "US:en" }) }
        val lang = ceid.substringAfter(':', "en").substringBefore('-')
        val name = countryName(cc, lang)
        val feed = NearbyParse.rss(get(NearbyUrls.googleSearch("\"$name\"", hl, gl, ceid)))
        return NewsResult(feed.items, NewsEdition(lang, cc, "Headlines about $name"), clock())
    }

    /**
     * Headlines about [topic] ("rockets") from the past two days in the user's edition (Google News search; a missing
     * edition falls back the same way as [localNews]). Cached [TOPIC_TTL_MS] (6 h) per topic + language + country.
     */
    suspend fun topicNews(topic: String, country: String, lang: String, max: Int = 4): NewsResult = withContext(Dispatchers.IO) {
        val cc = country.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "US"
        val l = lang.trim().lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
        val t = topic.trim().take(60)
        val key = "news_topic_" + LearnCache.sha1("${t.lowercase(Locale.ROOT)}|$cc|$l").take(16)
        val hit = cache.getText(key)
        if (hit != null && clock() - hit.savedAt < TOPIC_TTL_MS) {
            runCatching { return@withContext NearbyCodec.newsFromJson(hit.text).copy(savedAt = hit.savedAt) }
        }
        val landed = cache.getText("gn_noed_${l}_$cc")?.text?.split('|')
        val (hl, gl, ceid) = if (landed != null && landed.size == 3) Triple(landed[0], landed[1], landed[2])
        else Triple(NearbyUrls.googleHl(l, cc), cc, "$cc:$l")
        runCatching {
            val feed = NearbyParse.rss(get(NearbyUrls.googleSearch(t, hl, gl, ceid, window = "2d")), max)
            NewsResult(feed.items, NewsEdition(l, cc, t), clock())
        }.fold(
            onSuccess = { cache.putText(key, NearbyCodec.newsToJson(it)); it },
            onFailure = { e ->
                hit?.let { runCatching { NearbyCodec.newsFromJson(it.text).copy(savedAt = it.savedAt, stale = true, error = e.message) }.getOrNull() }
                    ?: NewsResult(emptyList(), NewsEdition(l, cc, t), 0, stale = true, error = e.message)
            },
        )
    }

    /** Local section for a city, cached like [localNews]. Only call after the user shared their location. */
    suspend fun cityNews(city: String, country: String, lang: String): NewsResult = withContext(Dispatchers.IO) {
        val cc = country.uppercase(Locale.ROOT).ifBlank { "US" }
        val key = "news_city_" + LearnCache.sha1("$city|$cc|$lang").take(16)
        val hit = cache.getText(key)
        if (hit != null && clock() - hit.savedAt < NEWS_TTL_MS) {
            runCatching { return@withContext NearbyCodec.newsFromJson(hit.text).copy(savedAt = hit.savedAt) }
        }
        val hl = NearbyUrls.googleHl(lang, cc)
        runCatching {
            val feed = NearbyParse.rss(get(NearbyUrls.googleGeo(city, hl, cc, "$cc:$lang")))
            NewsResult(feed.items, NewsEdition(lang, cc, "Near you · $city"), clock())
        }.fold(
            onSuccess = { cache.putText(key, NearbyCodec.newsToJson(it)); it },
            onFailure = { e ->
                hit?.let { runCatching { NearbyCodec.newsFromJson(it.text).copy(savedAt = it.savedAt, stale = true, error = e.message) }.getOrNull() }
                    ?: NewsResult(emptyList(), NewsEdition(lang, cc, city), 0, stale = true, error = e.message)
            },
        )
    }

    // ------------------------------------------------------------------ nearby places

    /** The last nearby searches (position + every group's result, merged), for showing offline without asking for location. */
    fun lastNearby(): Pair<Pair<Double, Double>, NearbyResult>? {
        val saved = PlaceGroup.entries.mapNotNull { g ->
            val last = cache.getText(LAST_NEARBY + g.name)?.let { runCatching { JSONObject(it.text) }.getOrNull() } ?: return@mapNotNull null
            val e = cache.getText(last.optString("key")) ?: return@mapNotNull null
            Triple(last.optDouble("lat") to last.optDouble("lng"), e, last)
        }
        if (saved.isEmpty()) return null
        val (lat, lng) = saved.first().first
        val places = saved.flatMap { (_, e, _) -> runCatching { NearbyCodec.placesFromJson(e.text, lat, lng) }.getOrDefault(emptyList()) }
        val savedAt = saved.minOf { it.second.savedAt }
        return (lat to lng) to NearbyResult(NearbyParse.sortAndCap(places), savedAt, stale = clock() - savedAt >= NEARBY_TTL_MS)
    }

    /** Both groups (help first, then everyday), as two separate Overpass queries. */
    suspend fun nearbyAll(lat: Double, lng: Double, force: Boolean = false): NearbyResult {
        val help = nearby(lat, lng, PlaceCategory.of(PlaceGroup.HELP), force)
        val everyday = nearby(lat, lng, PlaceCategory.of(PlaceGroup.EVERYDAY), force)
        return NearbyResult(
            NearbyParse.sortAndCap(help.places + everyday.places),
            listOf(help.savedAt, everyday.savedAt).filter { it > 0 }.minOrNull() ?: 0,
            help.stale || everyday.stale,
            help.error ?: everyday.error,
        )
    }

    /**
     * Nearest places of [categories] (default: the emergency-help group). Each distinct category set is one Overpass
     * query for the ~1 km cell, cached [NEARBY_TTL_MS]; pass [PlaceCategory.of] a group to share the cache with the UI.
     */
    suspend fun nearby(
        lat: Double,
        lng: Double,
        categories: Set<PlaceCategory> = PlaceCategory.of(PlaceGroup.HELP),
        force: Boolean = false,
    ): NearbyResult = withContext(Dispatchers.IO) {
        require(lat in -90.0..90.0 && lng in -180.0..180.0) { "Bad position" }
        val cats = categories.ifEmpty { PlaceCategory.of(PlaceGroup.HELP) }
        val key = nearbyKey(lat, lng, cats)
        val group = PlaceGroup.entries.firstOrNull { PlaceCategory.of(it) == cats }
        if (group != null) cache.putText(LAST_NEARBY + group.name, JSONObject().put("lat", lat).put("lng", lng).put("key", key).toString())
        val hit = cache.getText(key)
        val age = hit?.let { clock() - it.savedAt } ?: Long.MAX_VALUE
        fun fromHit(stale: Boolean, error: String? = null) = hit?.let {
            runCatching { NearbyResult(NearbyCodec.placesFromJson(it.text, lat, lng), it.savedAt, stale, error) }.getOrNull()
        }
        if (age < NEARBY_TTL_MS && !(force && age >= MIN_FORCED_MS)) fromHit(false)?.let { return@withContext it }
        if (clock() - (lastOverpassAt[key] ?: 0L) < NearbyUrls.OVERPASS_MIN_GAP_MS) {
            fromHit(true, "Please wait a few seconds before searching again")?.let { return@withContext it }
        }
        val (cLat, cLng) = Geo.cell(lat, lng)
        val q = NearbyUrls.overpassQuery(cLat, cLng, cats)
        lastOverpassAt[key] = clock()
        val body = runCatching { get(NearbyUrls.overpass(NearbyUrls.OVERPASS, q), max = OVERPASS_MAX) }
            .recoverCatching { get(NearbyUrls.overpass(NearbyUrls.OVERPASS_MIRROR, q), max = OVERPASS_MAX) }
        body.mapCatching { NearbyParse.overpass(it, lat, lng, Learn.deviceLang(), wanted = cats) }.fold(
            onSuccess = { places ->
                cache.putText(key, NearbyCodec.placesToJson(places))
                NearbyResult(places, clock())
            },
            onFailure = { e -> fromHit(true, e.message) ?: NearbyResult(emptyList(), 0, stale = true, error = e.message ?: "Network error") },
        )
    }

    // ------------------------------------------------------------------ around you (Wikipedia GeoSearch)

    /**
     * Wikipedia articles about places within 10 km ("Around you"), nearest first, the first [withSummaries] with
     * their summary + thumbnail. Cached a day per ~1 km cell and language. English fallback when none in [lang].
     */
    suspend fun aroundYou(lat: Double, lng: Double, lang: String, limit: Int = 8, withSummaries: Int = 4): List<GeoArticle> = withContext(Dispatchers.IO) {
        val key = "geo_${lang}_${Geo.cellKey(lat, lng)}"
        val hit = cache.getText(key)
        if (hit != null && clock() - hit.savedAt < NEARBY_TTL_MS) {
            runCatching { return@withContext NearbyCodec.geoFromJson(hit.text, lat, lng) }
        }
        val (cLat, cLng) = Geo.cell(lat, lng)
        fun search(l: String) = runCatching { NearbyParse.geoSearch(get(NearbyUrls.geoSearch(l, cLat, cLng))) }.getOrNull()
        val own = search(lang)
        val (useLang, hits) = if (own.isNullOrEmpty() && lang != "en") "en" to search("en") else lang to own
        if (hits == null) return@withContext hit?.let { runCatching { NearbyCodec.geoFromJson(it.text, lat, lng) }.getOrNull() } ?: emptyList()
        val list = coroutineScope {
            hits.take(limit).mapIndexed { i, (title, _, ll) ->
                async {
                    val card = if (i < withSummaries) runCatching { dev.arc.launcher.data.learn.LearnParse.summary(get(dev.arc.launcher.data.learn.LearnUrls.summary(useLang, title)), useLang) }.getOrNull() else null
                    GeoArticle(title, Geo.distanceM(lat, lng, ll.first, ll.second).toInt(), ll.first, ll.second,
                        card ?: dev.arc.launcher.data.learn.WikiCard(title, "", pageUrl = dev.arc.launcher.data.learn.LearnUrls.article(useLang, title), lang = useLang))
                }
            }.map { it.await() }
        }
        cache.putText(key, NearbyCodec.geoToJson(list))
        list.sortedBy { it.distanceM }
    }

    // ------------------------------------------------------------------ conditions

    fun cachedConditions(lat: Double, lng: Double): Conditions? =
        cache.getText(condKey(lat, lng))?.let { e -> runCatching { NearbyCodec.conditionsFromJson(e.text, e.savedAt) }.getOrNull() }

    suspend fun conditions(
        lat: Double,
        lng: Double,
        country: String = "",
        prayer: Boolean = true,
        force: Boolean = false,
    ): Conditions = withContext(Dispatchers.IO) {
        val key = condKey(lat, lng)
        val hit = cache.getText(key)
        val old = hit?.let { runCatching { NearbyCodec.conditionsFromJson(it.text, it.savedAt) }.getOrNull() }
        val age = hit?.let { clock() - it.savedAt } ?: Long.MAX_VALUE
        if (old != null && (age < CONDITIONS_TTL_MS && !force || age < MIN_FORCED_MS) && (old.prayer != null || !prayer)) {
            return@withContext old
        }
        val (cLat, cLng) = Geo.cell(lat, lng, 0.05)
        val date = today().format(DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT))
        val (w, a, q, p) = coroutineScope {
            val w = async { runCatching { NearbyParse.weather(get(NearbyUrls.forecast(cLat, cLng))) }.getOrNull() }
            val a = async { runCatching { NearbyParse.air(get(NearbyUrls.airQuality(cLat, cLng))) }.getOrNull() }
            val q = async { runCatching { NearbyParse.quakes(get(NearbyUrls.USGS_45_DAY), lat, lng) }.getOrNull() }
            val p = async { if (!prayer) null else runCatching { NearbyParse.prayer(get(NearbyUrls.prayer(cLat, cLng, date, country.uppercase(Locale.ROOT)))) }.getOrNull() }
            Quad(w.await(), a.await(), q.await(), p.await())
        }
        val gotAny = w != null || a != null || q != null || p != null
        if (!gotAny) return@withContext old?.copy(stale = true) ?: Conditions(null, null, emptyList(), null, 0, stale = true)
        val merged = Conditions(w ?: old?.weather, a ?: old?.air, q ?: old?.quakes.orEmpty(), p ?: old?.prayer, clock(), stale = w == null && a == null)
        cache.putText(key, NearbyCodec.conditionsToJson(merged))
        merged
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private fun get(url: String, max: Int = SMALL_MAX): String =
        String(transport.get(url, if (url.contains("news.google.com")) RSS else JSON, max), Charsets.UTF_8)

    companion object {
        const val NEWS_TTL_MS = 60L * 60 * 1000
        const val TOPIC_TTL_MS = 6L * 60 * 60 * 1000
        const val NEARBY_TTL_MS = 24L * 60 * 60 * 1000
        const val CONDITIONS_TTL_MS = 60L * 60 * 1000
        /** A forced refresh still can't re-query more often than this. */
        const val MIN_FORCED_MS = 5L * 60 * 1000
        const val NO_EDITION_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val SMALL_MAX = 512 * 1024
        const val OVERPASS_MAX = 2 * 1024 * 1024
        const val JSON = "application/json"
        const val RSS = "application/rss+xml, application/xml;q=0.9"
        private const val LAST_NEARBY = "nearby_last_"

        fun newsKey(cc: String, lang: String) = "news_${lang}_$cc"

        fun nearbyKey(lat: Double, lng: Double, cats: Set<PlaceCategory>): String =
            "nearby_${Geo.cellKey(lat, lng)}_" + cats.map { it.ordinal }.sorted().joinToString("") { ('a' + it).toString() }

        fun condKey(lat: Double, lng: Double) = "cond_${Geo.cellKey(lat, lng, 0.05)}"

        /** Country name in a language ("AE", "ar" → "الإمارات العربية المتحدة"), English when unknown. */
        fun countryName(cc: String, lang: String): String =
            Locale("", cc).getDisplayCountry(Locale(lang)).ifBlank { Locale("", cc).getDisplayCountry(Locale.ENGLISH) }.ifBlank { cc }
    }
}

/** Compact JSON for the saved local results. */
object NearbyCodec {
    fun newsToJson(r: NewsResult): String = JSONObject()
        .put("lang", r.edition.lang).put("cc", r.edition.country).put("label", r.edition.label)
        .put("items", JSONArray(r.items.map { i ->
            JSONObject().put("t", i.title).put("s", i.source).put("l", i.link).putOpt("d", i.publishedAt).put("x", i.snippet).putOpt("u", i.sourceUrl)
        })).toString()

    fun newsFromJson(s: String): NewsResult {
        val o = JSONObject(s)
        val items = o.optJSONArray("items") ?: JSONArray()
        return NewsResult(
            (0 until items.length()).mapNotNull { items.optJSONObject(it) }.map { i ->
                NewsItem(i.optString("t"), i.optString("s"), i.optString("l"), if (i.has("d")) i.optLong("d") else null, i.optString("x"), i.optString("u").ifBlank { null })
            },
            NewsEdition(o.optString("lang"), o.optString("cc"), o.optString("label")),
            savedAt = 0,
        )
    }

    fun placesToJson(places: List<Place>): String = JSONArray(places.map { p ->
        JSONObject().put("id", p.id).put("c", p.category.name).put("n", p.name).put("nm", p.named).put("k", p.kind)
            .put("la", p.lat).put("lo", p.lng).putOpt("h", p.openingHours).putOpt("p", p.phone)
    }).toString()

    /** Distances are recomputed from the current position (the saved list may be from a nearby spot). */
    fun placesFromJson(s: String, lat: Double, lng: Double): List<Place> {
        val a = JSONArray(s)
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val cat = runCatching { PlaceCategory.valueOf(o.optString("c")) }.getOrNull() ?: return@mapNotNull null
            val pl = o.optDouble("la"); val pg = o.optDouble("lo")
            Place(o.optString("id"), cat, o.optString("n"), o.optBoolean("nm"), o.optString("k"), pl, pg,
                Geo.distanceM(lat, lng, pl, pg).toInt(), o.optString("h").ifBlank { null }, o.optString("p").ifBlank { null })
        }
        return NearbyParse.sortAndCap(list)
    }

    fun geoToJson(l: List<GeoArticle>): String = JSONArray(l.map { g ->
        JSONObject().put("t", g.title).put("la", g.lat).put("lo", g.lng).put("x", g.card.extract.take(600)).put("d", g.card.description)
            .putOpt("th", g.card.thumbUrl).putOpt("u", g.card.pageUrl).put("l", g.card.lang)
    }).toString()

    fun geoFromJson(s: String, lat: Double, lng: Double): List<GeoArticle> {
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            val la = o.optDouble("la"); val lo = o.optDouble("lo")
            GeoArticle(o.optString("t"), Geo.distanceM(lat, lng, la, lo).toInt(), la, lo,
                dev.arc.launcher.data.learn.WikiCard(o.optString("t"), o.optString("x"), o.optString("d"), o.optString("th").ifBlank { null }, o.optString("u").ifBlank { null }, o.optString("l", "en")))
        }.sortedBy { it.distanceM }
    }

    fun conditionsToJson(c: Conditions): String = JSONObject()
        .putOpt("w", c.weather?.let { w ->
            JSONObject().put("t", w.tempC).put("f", w.feelsC).put("h", w.humidity).put("c", w.code).put("wi", w.windKmh)
                .putOpt("mf", w.maxFeelsC).putOpt("uv", w.uvMax).put("d", w.isDay)
                .putOpt("sr", w.sunrise).putOpt("ss", w.sunset).putOpt("uvn", w.uvNow)
        })
        .putOpt("a", c.air?.let { a -> JSONObject().put("aqi", a.usAqi).putOpt("p25", a.pm25).putOpt("p10", a.pm10).putOpt("du", a.dust) })
        .put("q", JSONArray(c.quakes.map { q ->
            JSONObject().put("m", q.magnitude).put("p", q.place).put("t", q.timeMs).put("la", q.lat).put("lo", q.lng).put("km", q.distanceKm).putOpt("u", q.url)
        }))
        .putOpt("p", c.prayer?.let { p ->
            JSONObject().put("times", JSONArray(p.times.map { JSONArray().put(it.first).put(it.second) })).put("hijri", p.hijri).put("method", p.method)
        })
        .toString()

    fun conditionsFromJson(s: String, savedAt: Long): Conditions {
        val o = JSONObject(s)
        fun JSONObject.d(k: String) = if (has(k)) optDouble(k).takeIf { !it.isNaN() } else null
        val w = o.optJSONObject("w")?.let {
            Weather(it.optDouble("t"), it.optDouble("f"), it.optInt("h"), it.optInt("c"), it.optDouble("wi"), it.d("mf"), it.d("uv"), it.optBoolean("d", true),
                it.optString("sr").ifBlank { null }, it.optString("ss").ifBlank { null }, it.d("uvn"))
        }
        val a = o.optJSONObject("a")?.let { AirQuality(it.optInt("aqi"), it.d("p25"), it.d("p10"), it.d("du")) }
        val qa = o.optJSONArray("q") ?: JSONArray()
        val q = (0 until qa.length()).mapNotNull { qa.optJSONObject(it) }.map {
            Quake(it.optDouble("m"), it.optString("p"), it.optLong("t"), it.optDouble("la"), it.optDouble("lo"), it.optInt("km"), it.optString("u").ifBlank { null })
        }
        val p = o.optJSONObject("p")?.let { po ->
            val ta = po.optJSONArray("times") ?: JSONArray()
            PrayerTimes((0 until ta.length()).mapNotNull { ta.optJSONArray(it) }.map { it.optString(0) to it.optString(1) }, po.optString("hijri"), po.optString("method"))
        }
        return Conditions(w, a, q, p, savedAt)
    }
}

/** Process-wide entry point: `Nearby.get(context).nearby(lat, lng, setOf(PlaceCategory.PHARMACY))`. */
object Nearby {
    /** Separate small cache (2 MB) so local results never push today's feed or thumbnails out. */
    const val CACHE_MAX_BYTES = 2L * 1024 * 1024

    @Volatile private var repo: NearbyRepository? = null

    fun get(context: Context): NearbyRepository = repo ?: synchronized(this) {
        repo ?: NearbyRepository(LearnCache(File(context.applicationContext.cacheDir, "learn_local"), CACHE_MAX_BYTES)).also { repo = it }
    }

    /**
     * The user's country without any location permission: the mobile network's country, else the SIM's, else the
     * phone's locale; "" when none is known.
     */
    fun country(context: Context): String {
        val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val candidates = listOf(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            Learn.deviceCountry(),
        )
        return candidates.firstOrNull { it != null && it.length == 2 }?.uppercase(Locale.ROOT).orEmpty()
    }
}
