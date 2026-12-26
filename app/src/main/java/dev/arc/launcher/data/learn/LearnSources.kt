package dev.arc.launcher.data.learn

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/*
 * Small, key-less HTTP clients for the Learn & Help hub: Wikipedia (daily feed, summaries, search), Wikidata SPARQL
 * and NASA (Image and Video Library, optional APOD). No libraries: HttpURLConnection + org.json.
 *
 * Rules every request follows:
 *  - https only, and only to the hosts in [LearnHttp.ALLOWED_HOSTS];
 *  - a descriptive User-Agent (Wikimedia's API etiquette asks for one);
 *  - short timeouts and a hard size cap on the body;
 *  - redirects are followed by hand and only to the SAME host (Wikipedia redirects "UAE" to
 *    "United_Arab_Emirates" that way); any other redirect is an error, never a hop.
 *
 * Licences: Wikipedia text is CC BY-SA 4.0, so every Wikipedia card carries [Attribution] with a link back to the
 * article; Commons pictures carry their own artist and licence; NASA media is generally public domain, but APOD
 * items can carry a "copyright" field, which is shown when present.
 */

// ------------------------------------------------------------------------------------------------ models

/** Where a card came from, and the credit line it must show. */
data class Attribution(
    /** Short source name shown on the card, e.g. "From Wikipedia". */
    val source: String,
    /** Licence or rights line, e.g. "CC BY-SA 4.0", "Public domain (NASA)", "© Jane Doe". */
    val license: String,
    /** Page the credit links to (the article, the Commons file page, the NASA page). */
    val url: String?,
) {
    /** One line for the card footer: "From Wikipedia · CC BY-SA 4.0". */
    val line: String get() = listOf(source, license).filter { it.isNotBlank() }.joinToString(" · ")

    companion object {
        const val WIKIPEDIA = "From Wikipedia"
        const val WIKIPEDIA_LICENSE = "CC BY-SA 4.0"
        fun wikipedia(pageUrl: String?) = Attribution(WIKIPEDIA, WIKIPEDIA_LICENSE, pageUrl)
    }
}

/** A Wikipedia article in short form (title, one-paragraph extract, thumbnail, link). */
data class WikiCard(
    val title: String,
    val extract: String,
    val description: String = "",
    val thumbUrl: String? = null,
    val pageUrl: String? = null,
    /** Wiki language this card came from ("en" when it is an English fallback for another language). */
    val lang: String = "en",
) {
    val attribution: Attribution get() = Attribution.wikipedia(pageUrl)

    /** What "Read aloud" says. */
    val speech: String get() = listOf(title, extract.ifBlank { description }).filter { it.isNotBlank() }.joinToString(". ")
}

/** Wikimedia Commons picture of the day. */
data class PictureOfDay(
    val title: String,
    val caption: String,
    val thumbUrl: String?,
    val filePage: String?,
    val artist: String,
    val license: String,
) {
    val attribution: Attribution
        get() = Attribution("Wikimedia Commons", listOf(artist, license).filter { it.isNotBlank() }.joinToString(" · "), filePage)
}

/** "On this day" event: year, sentence, and the main article it links to. */
data class DayEvent(val year: Int?, val text: String, val page: WikiCard?, val lang: String = "en") {
    val speech: String get() = if (year != null) "In $year, $text" else text
}

/** A short fact sentence (Did you know / In the news), with the article it mentions. */
data class Blurb(val text: String, val page: WikiCard?, val lang: String = "en")

/** Wikipedia's daily featured content for one language. Missing sections are null/empty (Arabic has no tfa/news). */
data class DailyFeed(
    val lang: String,
    /** yyyy-MM-dd the feed is for. */
    val date: String,
    val featured: WikiCard? = null,
    val picture: PictureOfDay? = null,
    val mostRead: List<WikiCard> = emptyList(),
    val news: List<Blurb> = emptyList(),
    val onThisDay: List<DayEvent> = emptyList(),
    val didYouKnow: List<Blurb> = emptyList(),
)

/** A NASA picture: from APOD (may carry a copyright) or from the NASA Image and Video Library (public domain). */
data class SpacePhoto(
    val title: String,
    val description: String,
    val imageUrl: String?,
    val pageUrl: String?,
    /** Non-null when the image is NOT public domain (APOD items credited to a photographer). */
    val copyright: String? = null,
    val source: Source = Source.LIBRARY,
    val date: String = "",
) {
    enum class Source { APOD, LIBRARY }

    val attribution: Attribution
        get() = Attribution(
            if (source == Source.APOD) "NASA Astronomy Picture of the Day" else "NASA Image and Video Library",
            copyright?.let { "© ${it.trim()}" } ?: "Public domain (NASA)",
            pageUrl,
        )

    val speech: String get() = listOf(title, description).filter { it.isNotBlank() }.joinToString(". ")
}

/** One Wikidata fact, e.g. "Population" → "9,890,400". */
data class Fact(val label: String, val value: String) {
    val speech: String get() = "$label: $value"
}

// ------------------------------------------------------------------------------------------------ http

/** Thrown for any network/HTTP/policy problem; the hub shows the message and falls back to the cache. */
class LearnError(message: String, val code: Int = 0) : IOException(message)

/** Raw GET seam, replaced by fixtures in tests. Returns the body bytes of a 2xx answer or throws [LearnError]. */
fun interface LearnTransport {
    fun get(url: String, accept: String, maxBytes: Int): ByteArray
}

object LearnHttp {
    const val USER_AGENT = "AndyLauncher/0.1 (dev.arc.launcher; Learn & Help hub)"
    private const val CONNECT_MS = 8_000
    private const val READ_MS = 12_000
    private const val MAX_SAME_HOST_REDIRECTS = 3

    /** Every host the hub may contact. Anything else is refused before a socket is opened. */
    val ALLOWED_HOSTS = setOf(
        "api.wikimedia.org", "upload.wikimedia.org", "thumb.wikimedia.org", "commons.wikimedia.org",
        "query.wikidata.org", "www.wikidata.org",
        "images-api.nasa.gov", "images-assets.nasa.gov", "api.nasa.gov", "apod.nasa.gov",
        // Local news (data/nearby/NearbySources.kt): Google News RSS, headlines + source + link only.
        "news.google.com",
        // Nearby help: OpenStreetMap Overpass (main instance + the French mirror as fallback).
        "overpass-api.de", "overpass.openstreetmap.fr",
        // Conditions strip: Open-Meteo weather and air quality, USGS earthquake feeds, Aladhan prayer times.
        "api.open-meteo.com", "air-quality-api.open-meteo.com", "earthquake.usgs.gov", "api.aladhan.com",
        // Kiwix offline-library catalogue (OPDS). library.kiwix.org only 301s to opds.library.kiwix.org.
        "opds.library.kiwix.org", "library.kiwix.org",
        // "For you" rocket launches: Launch Library 2 by The Space Devs (free tier 15 req/h; Andy asks ≤ once a day)
        // and its image CDN for launch thumbnails.
        "ll.thespacedevs.com", "thespacedevs-prod.nyc3.digitaloceanspaces.com",
    )

    /** Hosts a ZIM pack may be downloaded from (handed to DownloadManager, never fetched by this client). */
    val ZIM_DOWNLOAD_HOSTS = setOf("download.kiwix.org", "lb.download.kiwix.org")

    fun isZimDownload(url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        return u.scheme.equals("https", true) && u.userInfo == null && u.host?.lowercase() in ZIM_DOWNLOAD_HOSTS &&
            (u.path ?: "").endsWith(".zim")
    }

    /** Wikipedia language editions: "<lang>.wikipedia.org" (and the mobile ".m." form). */
    private val WIKIPEDIA_HOST = Regex("^[a-z]{2,3}(-[a-z]+)?(\\.m)?\\.wikipedia\\.org$")

    fun isAllowed(url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        if (!u.scheme.equals("https", ignoreCase = true)) return false
        if (u.userInfo != null) return false
        val host = u.host?.lowercase() ?: return false
        return host in ALLOWED_HOSTS || WIKIPEDIA_HOST.matches(host)
    }

    /** Production transport. Blocking: call from Dispatchers.IO. */
    val default = LearnTransport { url, accept, maxBytes -> fetch(url, accept, maxBytes) }

    private fun fetch(start: String, accept: String, maxBytes: Int): ByteArray {
        var url = start
        repeat(MAX_SAME_HOST_REDIRECTS + 1) {
            if (!isAllowed(url)) throw LearnError("Blocked address")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_MS
                readTimeout = READ_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Api-User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }
            // A fully read response leaves the keep-alive socket in the pool for the next request; only a failure
            // (or an unread redirect) tears the connection down.
            var done = false
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: throw LearnError("Redirect without a target", code)
                    val next = URL(URL(url), loc).toString()
                    // Same host, still https: follow. Anything else is refused.
                    if (URL(next).host != URL(url).host || !isAllowed(next)) throw LearnError("Refused a redirect to another host", code)
                    url = next
                    return@repeat
                }
                if (code !in 200..299) throw LearnError("HTTP $code", code)
                val declared = conn.contentLengthLong
                if (declared > maxBytes) throw LearnError("Response too large")
                return conn.inputStream.use { readCapped(it, maxBytes) }.also { done = true }
            } catch (e: LearnError) {
                throw e
            } catch (e: IOException) {
                throw LearnError(e.message ?: "Network error")
            } finally {
                if (!done) conn.disconnect()
            }
        }
        throw LearnError("Too many redirects")
    }

    internal fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > maxBytes) throw LearnError("Response too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

// ------------------------------------------------------------------------------------------------ endpoints

object LearnUrls {
    fun feed(lang: String, y: Int, m: Int, d: Int) =
        "https://api.wikimedia.org/feed/v1/wikipedia/$lang/featured/$y/${"%02d".format(m)}/${"%02d".format(d)}"

    fun summary(lang: String, title: String) =
        "https://$lang.wikipedia.org/api/rest_v1/page/summary/${LearnHttp.enc(title.trim().replace(' ', '_'))}"

    fun searchTitles(lang: String, q: String, limit: Int) =
        "https://$lang.wikipedia.org/w/rest.php/v1/search/title?q=${LearnHttp.enc(q)}&limit=$limit"

    fun article(lang: String, title: String) = "https://$lang.wikipedia.org/wiki/${LearnHttp.enc(title.replace(' ', '_'))}"

    fun sparql(query: String) = "https://query.wikidata.org/sparql?format=json&query=${LearnHttp.enc(query)}"

    fun nasaSearch(q: String, pageSize: Int) =
        "https://images-api.nasa.gov/search?q=${LearnHttp.enc(q)}&media_type=image&page_size=$pageSize"

    fun nasaDetails(nasaId: String) = "https://images.nasa.gov/details/${LearnHttp.enc(nasaId)}"

    fun apod(key: String) = "https://api.nasa.gov/planetary/apod?api_key=${LearnHttp.enc(key)}&thumbs=true"
}

// ------------------------------------------------------------------------------------------------ parsing

/** Pure JSON → model parsing, shared by the network path, the cache and the fixture tests. */
object LearnParse {

    /** Wikimedia featured feed. Every section is optional; unknown fields are ignored. */
    fun feed(json: String, lang: String, date: String): DailyFeed {
        val o = JSONObject(json)
        return DailyFeed(
            lang = lang,
            date = date,
            featured = o.optJSONObject("tfa")?.let { page(it, lang) },
            picture = o.optJSONObject("image")?.let(::picture),
            mostRead = o.optJSONObject("mostread")?.optJSONArray("articles").objects().take(5).mapNotNull { page(it, lang) },
            news = o.optJSONArray("news").objects().take(4).mapNotNull { n ->
                val text = stripHtml(n.optString("story"))
                if (text.isBlank()) null else Blurb(text, n.optJSONArray("links").objects().firstOrNull()?.let { page(it, lang) }, lang)
            },
            onThisDay = o.optJSONArray("onthisday").objects().take(6).mapNotNull { e ->
                val text = e.optString("text").trim()
                if (text.isBlank()) null
                else DayEvent(
                    e.optInt("year", Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE },
                    text,
                    e.optJSONArray("pages").objects().firstOrNull()?.let { page(it, lang) },
                    lang,
                )
            },
            didYouKnow = o.optJSONArray("dyk").objects().take(5).mapNotNull { d ->
                val text = d.optString("text").ifBlank { stripHtml(d.optString("html")) }.trim()
                if (text.isBlank()) null else Blurb(text, null, lang)
            },
        )
    }

    /** A page summary object (REST /page/summary, or a page inside the feed). */
    fun page(o: JSONObject, lang: String): WikiCard? {
        val title = o.optJSONObject("titles")?.optString("normalized")?.takeIf { it.isNotBlank() }
            ?: o.optString("normalizedtitle").ifBlank { o.optString("title").replace('_', ' ') }
        if (title.isBlank()) return null
        val urls = o.optJSONObject("content_urls")
        val pageUrl = urls?.optJSONObject("mobile")?.optString("page")?.takeIf { it.isNotBlank() }
            ?: urls?.optJSONObject("desktop")?.optString("page")?.takeIf { it.isNotBlank() }
            ?: LearnUrls.article(lang, title)
        return WikiCard(
            title = title,
            extract = o.optString("extract").trim(),
            description = o.optString("description").trim(),
            thumbUrl = o.optJSONObject("thumbnail")?.optString("source")?.let(::httpsUrl),
            pageUrl = pageUrl,
            lang = o.optString("lang").ifBlank { lang },
        )
    }

    fun summary(json: String, lang: String): WikiCard? {
        val o = JSONObject(json)
        if (o.optString("type") == "disambiguation" && o.optString("extract").isBlank()) return null
        return page(o, lang)
    }

    private fun picture(o: JSONObject): PictureOfDay? {
        val thumb = o.optJSONObject("thumbnail")?.optString("source")?.let(::httpsUrl)
            ?: o.optJSONObject("image")?.optString("source")?.let(::httpsUrl)
        val desc = o.optJSONObject("description")
        val caption = desc?.optString("text")?.ifBlank { null } ?: stripHtml(desc?.optString("html").orEmpty())
        val title = o.optString("title").removePrefix("File:").substringBeforeLast('.').replace('_', ' ')
        return PictureOfDay(
            title = title,
            caption = caption.trim(),
            thumbUrl = thumb,
            filePage = o.optString("file_page").ifBlank { null },
            artist = o.optJSONObject("artist")?.optString("text").orEmpty().trim(),
            license = o.optJSONObject("license")?.optString("type").orEmpty().trim(),
        )
    }

    /** Wikipedia REST title search: [WikiCard]s with title, description and thumbnail (no extract yet). */
    fun search(json: String, lang: String): List<WikiCard> =
        JSONObject(json).optJSONArray("pages").objects().mapNotNull { p ->
            val title = p.optString("title").ifBlank { return@mapNotNull null }
            WikiCard(
                title = title,
                extract = "",
                description = p.optString("description").trim(),
                thumbUrl = p.optJSONObject("thumbnail")?.optString("url")?.let(::httpsUrl),
                pageUrl = LearnUrls.article(lang, p.optString("key").ifBlank { title }),
                lang = lang,
            )
        }

    /** NASA Image and Video Library search. */
    fun nasaSearch(json: String): List<SpacePhoto> =
        JSONObject(json).optJSONObject("collection")?.optJSONArray("items").objects().mapNotNull { item ->
            val data = item.optJSONArray("data").objects().firstOrNull() ?: return@mapNotNull null
            if (data.optString("media_type", "image") != "image") return@mapNotNull null
            val links = item.optJSONArray("links").objects()
            val img = (links.firstOrNull { it.optString("rel") == "preview" } ?: links.firstOrNull())?.optString("href")
            val id = data.optString("nasa_id")
            SpacePhoto(
                title = data.optString("title").trim(),
                description = stripHtml(data.optString("description")).take(600),
                imageUrl = img?.let(::httpsUrl),
                pageUrl = if (id.isNotBlank()) LearnUrls.nasaDetails(id) else null,
                copyright = null,
                source = SpacePhoto.Source.LIBRARY,
                date = data.optString("date_created").take(10),
            )
        }

    /** APOD answer. Video days use their thumbnail when there is one, else null (the library fallback is used). */
    fun apod(json: String): SpacePhoto? {
        val o = JSONObject(json)
        val image = when (o.optString("media_type")) {
            "image" -> o.optString("url").ifBlank { null }
            else -> o.optString("thumbnail_url").ifBlank { null }
        }?.let(::httpsUrl) ?: return null
        val date = o.optString("date")
        val page = if (date.length == 10) "https://apod.nasa.gov/apod/ap${date.substring(2, 4)}${date.substring(5, 7)}${date.substring(8, 10)}.html" else null
        return SpacePhoto(
            title = o.optString("title").trim(),
            description = o.optString("explanation").trim(),
            imageUrl = image,
            pageUrl = page,
            copyright = o.optString("copyright").replace('\n', ' ').trim().ifBlank { null },
            source = SpacePhoto.Source.APOD,
            date = date,
        )
    }

    /** SPARQL JSON results → rows of variable → value. */
    fun sparql(json: String): List<Map<String, String>> {
        val o = JSONObject(json)
        val vars = o.optJSONObject("head")?.optJSONArray("vars").strings()
        return o.optJSONObject("results")?.optJSONArray("bindings").objects().map { b ->
            vars.mapNotNull { v -> b.optJSONObject(v)?.optString("value")?.let { v to it } }.toMap()
        }
    }

    /** Drops tags and decodes the handful of entities the feeds use. */
    fun stripHtml(html: String): String =
        html.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Protocol-relative "//thumb…" → https; plain http is upgraded (all these hosts serve https). */
    fun httpsUrl(u: String): String? {
        val s = u.trim()
        return when {
            s.isEmpty() -> null
            s.startsWith("//") -> "https:$s"
            s.startsWith("http://") -> "https://" + s.removePrefix("http://")
            s.startsWith("https://") -> s
            else -> null
        }
    }

    internal fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }
}
