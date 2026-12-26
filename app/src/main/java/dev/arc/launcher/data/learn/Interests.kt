package dev.arc.launcher.data.learn

import android.content.Context
import androidx.core.content.edit
import dev.arc.launcher.data.nearby.Nearby
import dev.arc.launcher.data.nearby.NearbyRepository
import dev.arc.launcher.data.nearby.NewsItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/*
 * "For you": daily picks for the user's interests (opt-in; none by default, a few suggested on first open).
 *
 * Per interest, at most: [InterestsRepository.NEWS_PER_TOPIC] headlines (Google News search, same terms as the News
 * tab: headline + publisher + link only), [InterestsRepository.ARTICLES_PER_TOPIC] Wikipedia articles (rotated daily
 * so they don't repeat — the titles shown are remembered), NASA images when the topic is about space, and the next
 * rocket launches from Launch Library 2 (The Space Devs) for rocket/launch topics.
 *
 * Launch Library 2 (https://ll.thespacedevs.com/2.3.0/, checked Dec 2026): free, key-less, 15 requests/hour on the
 * free tier (api-throttle endpoint); Andy asks at most once a day (list mode, ~1 KB a launch) and caches it.
 */

/** One upcoming rocket launch. */
data class Launch(
    val name: String,
    val rocket: String,
    val mission: String,
    /** "NET" (no earlier than) T-0, epoch ms. */
    val netMs: Long,
    /** "Go", "TBD", "TBC", … */
    val status: String,
    /** Hour/Day/Month: how exact the time is. */
    val precision: String,
    val imageUrl: String? = null,
    val url: String? = null,
)

/** Everything "For you" shows for one interest. */
data class TopicPicks(
    val topic: String,
    val news: List<NewsItem> = emptyList(),
    val articles: List<WikiCard> = emptyList(),
    val images: List<SpacePhoto> = emptyList(),
    val launches: List<Launch> = emptyList(),
) {
    val isEmpty: Boolean get() = news.isEmpty() && articles.isEmpty() && images.isEmpty() && launches.isEmpty()
}

/** The user's interests (ordered, at most [MAX]) and which Wikipedia articles were already shown per interest. */
class InterestSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(LearnSettings.FILE, Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(read())
    val list: StateFlow<List<String>> = _list

    /** Adds [topic] (trimmed, ≤ 40 chars, case-insensitive duplicate check). False when full or blank. */
    fun follow(topic: String): Boolean {
        val t = normalize(topic) ?: return false
        if (_list.value.any { it.equals(t, ignoreCase = true) }) return true
        if (_list.value.size >= MAX) return false
        save(_list.value + t)
        return true
    }

    fun unfollow(topic: String) = save(_list.value.filterNot { it.equals(topic, ignoreCase = true) })

    fun isFollowing(topic: String) = _list.value.any { it.equals(topic, ignoreCase = true) }

    fun shown(topic: String): Set<String> = runCatching {
        val a = JSONArray(sp.getString(shownKey(topic), "[]"))
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrDefault(emptySet())

    fun markShown(topic: String, titles: Collection<String>) {
        val next = (shown(topic).toList() + titles).distinct().takeLast(SHOWN_MEMORY)
        sp.edit { putString(shownKey(topic), JSONArray(next).toString()) }
    }

    fun resetShown(topic: String) = sp.edit { remove(shownKey(topic)) }

    private fun shownKey(t: String) = "interest_shown_" + LearnCache.sha1(t.lowercase(Locale.ROOT)).take(12)

    private fun save(l: List<String>) {
        sp.edit { putString(KEY, JSONArray(l).toString()) }
        _list.value = l
    }

    private fun read(): List<String> = runCatching {
        val a = JSONArray(sp.getString(KEY, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    companion object {
        const val MAX = 5
        const val SHOWN_MEMORY = 60
        private const val KEY = "interests"
        val SUGGESTED = listOf("Rockets", "Space", "AI", "Football", "Cooking", "Islamic history", "Cars", "Health")

        fun normalize(topic: String): String? = topic.trim().replace(Regex("\\s+"), " ").take(40).takeIf { it.length >= 2 }
    }
}

/** Fetches and caches the picks; see the file comment for sources and caps. */
class InterestsRepository(
    private val learn: LearnRepository,
    private val nearby: NearbyRepository,
    private val cache: LearnCache,
    private val transport: LearnTransport = LearnHttp.default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    /** Today's saved picks for [topic], without network. */
    fun cached(topic: String, lang: String): TopicPicks? =
        cache.getText(dayKey(topic, lang))?.let { runCatching { InterestsCodec.fromJson(it.text) }.getOrNull() }

    /** Picks for every interest (in parallel), cache-first per day. */
    suspend fun forYou(topics: List<String>, country: String, lang: String, settings: InterestSettings? = null): List<TopicPicks> =
        coroutineScope { topics.take(InterestSettings.MAX).map { t -> async { picks(t, country, lang, settings) } }.awaitAll() }

    suspend fun picks(topic: String, country: String, lang: String, settings: InterestSettings? = null): TopicPicks = withContext(Dispatchers.IO) {
        val key = dayKey(topic, lang)
        cache.getText(key)?.let { hit -> runCatching { InterestsCodec.fromJson(hit.text) }.getOrNull()?.takeIf { !it.isEmpty }?.let { return@withContext it } }
        coroutineScope {
            val news = async { runCatching { nearby.topicNews(newsQuery(topic), country, lang, NEWS_PER_TOPIC).items }.getOrDefault(emptyList()) }
            val articles = async { articles(topic, lang, settings) }
            val images = async { if (isSpace(topic)) runCatching { learn.nasaImages(topic, IMAGES_PER_TOPIC) }.getOrDefault(emptyList()) else emptyList() }
            val launches = async { if (isLaunches(topic)) upcomingLaunches().take(LAUNCHES_SHOWN) else emptyList() }
            TopicPicks(topic, news.await(), articles.await(), images.await().filter { it.imageUrl != null }.take(IMAGES_PER_TOPIC), launches.await())
        }.also { if (!it.isEmpty) cache.putText(key, InterestsCodec.toJson(it)) }
    }

    /** 1–2 Wikipedia articles not shown before (rotates through the top search hits; starts over when all were shown). */
    private suspend fun articles(topic: String, lang: String, settings: InterestSettings?): List<WikiCard> {
        val hits = runCatching { learn.wikiSearch(topic, lang, limit = 12, withExtracts = 0) }.getOrDefault(emptyList())
            .ifEmpty { if (lang != "en") runCatching { learn.wikiSearch(topic, "en", limit = 12, withExtracts = 0) }.getOrDefault(emptyList()) else emptyList() }
        val shown = settings?.shown(topic).orEmpty()
        val picked = pickDaily(hits.map { it.title }.filterNot { it.contains("(disambiguation)") }, shown, ARTICLES_PER_TOPIC)
        if (settings != null && picked.isNotEmpty() && picked.all { it in shown }) settings.resetShown(topic)
        val cards = picked.mapNotNull { title ->
            val base = hits.first { it.title == title }
            runCatching { learn.wikiSummary(title, base.lang) }.getOrNull()?.let { it.copy(thumbUrl = it.thumbUrl ?: base.thumbUrl) } ?: base
        }
        settings?.markShown(topic, cards.map { it.title })
        return cards
    }

    /** Upcoming launches, fetched at most once a day. */
    suspend fun upcomingLaunches(): List<Launch> = withContext(Dispatchers.IO) {
        val key = "launches_${today()}"
        cache.getText(key)?.let { hit -> runCatching { InterestsCodec.launchesFromJson(hit.text) }.getOrNull()?.let { return@withContext it.filter { l -> l.netMs > clock() - 3_600_000 } } }
        val list = runCatching { parseLaunches(String(transport.get(LL2_UPCOMING, "application/json", LL2_MAX), Charsets.UTF_8)) }.getOrNull()
            ?: return@withContext emptyList()
        cache.putText(key, InterestsCodec.launchesToJson(list))
        list
    }

    private fun dayKey(topic: String, lang: String) = "foryou_${LearnCache.sha1(topic.lowercase(Locale.ROOT) + "|" + lang).take(12)}_${today()}"

    companion object {
        const val NEWS_PER_TOPIC = 3
        const val ARTICLES_PER_TOPIC = 2
        const val IMAGES_PER_TOPIC = 2
        const val LAUNCHES_SHOWN = 4
        const val LL2_UPCOMING = "https://ll.thespacedevs.com/2.3.0/launches/upcoming/?limit=8&mode=list"
        const val LL2_MAX = 128 * 1024

        private val SPACE_WORDS = listOf("space", "rocket", "nasa", "astronom", "planet", "mars", "moon", "satellite", "launch",
            "galax", "star", "orbit", "cosmo", "spacex", "telescope", "فضاء", "صاروخ", "صواريخ", "كواكب")
        private val LAUNCH_WORDS = listOf("rocket", "launch", "spacex", "nasa", "space", "صاروخ", "صواريخ", "فضاء")

        /**
         * The news search for an interest. Space topics get context, since a bare "rockets" is mostly the Houston
         * Rockets (checked live): "rockets (space OR launch OR NASA)".
         */
        fun newsQuery(topic: String): String {
            val t = topic.trim()
            return if (isSpace(t) && !t.contains(' ') && t.all { it.code < 128 }) "$t (space OR launch OR NASA)" else t
        }

        fun isSpace(topic: String): Boolean = topic.lowercase(Locale.ROOT).let { t -> SPACE_WORDS.any { it in t } }
        fun isLaunches(topic: String): Boolean = topic.lowercase(Locale.ROOT).let { t -> LAUNCH_WORDS.any { it in t } }

        /** The first [n] candidates not in [shown]; when fewer remain, tops up from the start (a new rotation). */
        fun pickDaily(candidates: List<String>, shown: Set<String>, n: Int): List<String> {
            val fresh = candidates.filter { it !in shown }
            return (fresh + candidates.filter { it in shown }).distinct().take(n)
        }

        /** Launch Library 2 list → launches ("Falcon 9 Block 5 | Starlink Group 15-21" → rocket + mission). */
        fun parseLaunches(json: String): List<Launch> {
            val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
                val name = o.optString("name").trim().ifBlank { return@mapNotNull null }
                val net = runCatching { Instant.parse(o.optString("net")).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
                val parts = name.split(" | ", limit = 2)
                Launch(
                    name = name,
                    rocket = parts[0].trim(),
                    mission = parts.getOrNull(1)?.trim().orEmpty(),
                    netMs = net,
                    status = o.optJSONObject("status")?.optString("abbrev").orEmpty(),
                    precision = o.optJSONObject("net_precision")?.optString("name").orEmpty(),
                    imageUrl = o.optJSONObject("image")?.let { it.optString("thumbnail_url").ifBlank { it.optString("image_url") } }?.let(LearnParse::httpsUrl),
                )
            }.sortedBy { it.netMs }
        }

        /** "T-1d 04:12" style countdown, or "launched / slipped" once past. */
        fun countdown(netMs: Long, now: Long): String {
            val s = (netMs - now) / 1000
            if (s <= 0) return "T-0 passed"
            val d = s / 86_400; val h = (s % 86_400) / 3600; val m = (s % 3600) / 60
            return if (d > 0) "T-${d}d ${h}h" else "T-${h}h ${"%02d".format(m)}m"
        }
    }
}

object InterestsCodec {
    fun toJson(p: TopicPicks): String = JSONObject()
        .put("t", p.topic)
        .put("news", JSONArray(p.news.map { JSONObject().put("t", it.title).put("s", it.source).put("l", it.link).putOpt("d", it.publishedAt).put("x", it.snippet) }))
        .put("art", JSONArray(p.articles.map { JSONObject().put("title", it.title).put("extract", it.extract).put("desc", it.description).putOpt("thumb", it.thumbUrl).putOpt("url", it.pageUrl).put("lang", it.lang) }))
        .put("img", JSONArray(p.images.map { JSONObject(LearnCodec.photoToJson(it)) }))
        .put("ll", JSONArray(launchesToJson(p.launches)))
        .toString()

    fun fromJson(s: String): TopicPicks {
        val o = JSONObject(s)
        fun arr(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        return TopicPicks(
            o.optString("t"),
            arr("news").map { NewsItem(it.optString("t"), it.optString("s"), it.optString("l"), if (it.has("d")) it.optLong("d") else null, it.optString("x")) },
            arr("art").map { WikiCard(it.optString("title"), it.optString("extract"), it.optString("desc"), it.optString("thumb").ifBlank { null }, it.optString("url").ifBlank { null }, it.optString("lang", "en")) },
            arr("img").map { LearnCodec.photoFromJson(it.toString()) },
            launchesFromJson(o.optJSONArray("ll")?.toString() ?: "[]"),
        )
    }

    fun launchesToJson(l: List<Launch>): String = JSONArray(l.map {
        JSONObject().put("n", it.name).put("r", it.rocket).put("m", it.mission).put("t", it.netMs).put("s", it.status).put("p", it.precision).putOpt("i", it.imageUrl)
    }).toString()

    fun launchesFromJson(s: String): List<Launch> {
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Launch(it.optString("n"), it.optString("r"), it.optString("m"), it.optLong("t"), it.optString("s"), it.optString("p"), it.optString("i").ifBlank { null })
        }
    }
}

/** Process-wide access (shares Learn's caches). */
object Interests {
    @Volatile private var repo: InterestsRepository? = null
    @Volatile private var settings: InterestSettings? = null

    fun settings(context: Context): InterestSettings = settings ?: synchronized(this) {
        settings ?: InterestSettings(context).also { settings = it }
    }

    fun get(context: Context): InterestsRepository = repo ?: synchronized(this) {
        repo ?: run {
            val app = context.applicationContext
            InterestsRepository(Learn.get(app), Nearby.get(app), Learn.cacheFor(app)).also { repo = it }
        }
    }
}
