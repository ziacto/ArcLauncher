package dev.arc.launcher.data.learn

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringReader
import java.util.Locale

/*
 * Kiwix's public OPDS catalogue (every ZIM pack in every language), so the user can pick any pack, not only the
 * curated shortlist. Checked live Dec 2026: https://library.kiwix.org/catalog/v2/… answers 301 to
 * https://opds.library.kiwix.org/catalog/v2/… (another host, so Andy calls that host directly):
 *  - /entries?lang=ara&category=wikipedia&q=…&count=60&start=0 → Atom feed, ~1.2 KB per entry, <totalResults>;
 *  - /languages → ~340 languages (ISO 639-3 code, English name, pack count), ~120 KB raw;
 *  - /categories → ~20 categories (wikipedia, wiktionary, wikivoyage, gutenberg, ted, stack_exchange, other, …).
 * The catalogue has no size sort, so pages are fetched on demand (60 at a time) and sorted smallest first on the
 * phone. Parsed, compact pages are cached a day in their own small cache (512 KB cap). Downloads still need the
 * user's explicit confirmation and go through DownloadManager (see [OfflineLibrary.enqueue]).
 */

data class CatalogEntry(
    val id: String,
    /** Pack name without date, e.g. "wikipedia_ar_all". */
    val name: String,
    val title: String,
    val summary: String,
    /** ISO 639-3 codes, e.g. ["ara"] or ["eng","ara","spa"]. */
    val langs: List<String>,
    val category: String,
    /** "maxi", "nopic", "mini", or "". */
    val flavour: String,
    val bytes: Long,
    /** yyyy-MM-dd. */
    val date: String,
    val url: String,
    val articles: Long = 0,
) {
    val flavourLabel: String get() = when (flavour) {
        "maxi" -> "with pictures"
        "nopic" -> "no pictures"
        "mini" -> "intro only"
        else -> flavour
    }

    /** As a pack for the existing confirm/download flow. */
    fun toPack(): ZimPack = ZimPack(
        name = url.substringAfterLast('/').removeSuffix(".zim"),
        lang = KiwixOpds.iso2(langs.firstOrNull().orEmpty()),
        title = title + if (flavourLabel.isNotBlank()) " ($flavourLabel)" else "",
        blurb = summary,
        bytes = bytes,
        full = bytes >= 5L * 1024 * 1024 * 1024,
        downloadUrl = url,
    )
}

/** A catalogue language: ISO 639-3 code, the catalogue's own name for it (usually native, "العربية"), pack count. */
data class CatalogLanguage(val code3: String, val title: String, val count: Int) {
    private val iso2: String get() = KiwixOpds.iso2(code3)

    /** Name in its own language: the catalogue's title, else what Java knows. */
    val nativeName: String get() = title.takeIf { it.isNotBlank() && it != code3 }
        ?: iso2.takeIf { it.length == 2 }?.let { Locale(it).getDisplayLanguage(Locale(it)) }?.takeIf { it.isNotBlank() } ?: code3

    /** English name for searching ("Arabic"), else the title. */
    val englishName: String get() = iso2.takeIf { it.length == 2 }?.let { Locale(it).getDisplayLanguage(Locale.ENGLISH) }
        ?.takeIf { it.isNotBlank() && it != iso2 } ?: title
}

data class CatalogPage(val entries: List<CatalogEntry>, val total: Int, val start: Int)

enum class SizeFilter(val label: String, val maxBytes: Long) {
    UNDER_100MB("< 100 MB", 100L * 1024 * 1024),
    UNDER_1GB("< 1 GB", 1024L * 1024 * 1024),
    UNDER_10GB("< 10 GB", 10L * 1024 * 1024 * 1024),
    ANY("Any size", Long.MAX_VALUE);

    fun accepts(bytes: Long) = bytes <= maxBytes
}

object KiwixOpds {
    const val BASE = "https://opds.library.kiwix.org/catalog/v2"
    const val PAGE = 60

    fun entriesUrl(lang3: String?, category: String?, query: String?, start: Int, count: Int = PAGE): String = buildString {
        append("$BASE/entries?count=$count&start=$start")
        lang3?.takeIf { it.matches(Regex("[a-z]{3}")) }?.let { append("&lang=$it") }
        category?.takeIf { it.matches(Regex("[A-Za-z_-]{2,30}")) }?.let { append("&category=$it") }
        query?.trim()?.takeIf { it.isNotEmpty() }?.let { append("&q=" + LearnHttp.enc(it.take(60))) }
    }

    const val LANGUAGES_URL = "$BASE/languages"
    const val CATEGORIES_URL = "$BASE/categories"

    private val iso3to2: Map<String, String> by lazy {
        Locale.getISOLanguages().mapNotNull { l -> runCatching { Locale(l).isO3Language to l }.getOrNull() }.toMap()
    }

    fun iso2(code3: String): String = iso3to2[code3] ?: code3
    fun iso3(code2: String): String = runCatching { Locale(code2).isO3Language }.getOrNull()?.takeIf { it.isNotBlank() } ?: code2

    private fun parser(xml: String): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(StringReader(xml))
    }

    /** Acquisition feed → entries (only packs with a kiwix.org .zim link and a size) + totalResults. */
    fun entries(xml: String): CatalogPage {
        val p = parser(xml)
        val out = mutableListOf<CatalogEntry>()
        var total = 0; var start = 0
        var inEntry = false; var inPerson = false
        val f = HashMap<String, String>()
        var url = ""; var bytes = 0L
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val n = p.name
                    when {
                        n == "entry" -> { inEntry = true; f.clear(); url = ""; bytes = 0L }
                        !inEntry && n == "totalResults" -> total = p.nextText().trim().toIntOrNull() ?: 0
                        !inEntry && n == "startIndex" -> start = p.nextText().trim().toIntOrNull() ?: 0
                        inEntry && (n == "author" || n == "publisher") -> inPerson = true
                        inEntry && n == "link" && p.getAttributeValue(null, "rel")?.endsWith("acquisition/open-access") == true -> {
                            url = p.getAttributeValue(null, "href").orEmpty()
                            bytes = p.getAttributeValue(null, "length")?.toLongOrNull() ?: 0L
                        }
                        inEntry && !inPerson && n in FIELDS && n !in f -> f[n] = p.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (p.name == "author" || p.name == "publisher") inPerson = false
                    if (p.name == "entry") {
                        inEntry = false
                        if (LearnHttp.isZimDownload(url) && bytes > 0) out += CatalogEntry(
                            id = f["id"].orEmpty().removePrefix("urn:uuid:"),
                            name = f["name"].orEmpty(),
                            title = f["title"].orEmpty(),
                            summary = f["summary"].orEmpty(),
                            langs = f["language"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
                            category = f["category"].orEmpty(),
                            flavour = f["flavour"].orEmpty(),
                            bytes = bytes,
                            date = (f["dc:issued"] ?: f["updated"]).orEmpty().take(10),
                            url = url,
                            articles = f["articleCount"]?.toLongOrNull() ?: 0,
                        )
                    }
                }
            }
            ev = p.next()
        }
        return CatalogPage(out, total, start)
    }

    private val FIELDS = setOf("id", "title", "summary", "language", "name", "flavour", "category", "articleCount", "updated", "dc:issued")

    fun languages(xml: String): List<CatalogLanguage> {
        val p = parser(xml)
        val out = mutableListOf<CatalogLanguage>()
        var inEntry = false
        var title = ""; var code = ""; var count = 0
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (p.name) {
                "entry" -> { inEntry = true; title = ""; code = ""; count = 0 }
                "title" -> if (inEntry) title = p.nextText().trim()
                "dc:language" -> if (inEntry) code = p.nextText().trim()
                "thr:count" -> if (inEntry) count = p.nextText().trim().toIntOrNull() ?: 0
            } else if (ev == XmlPullParser.END_TAG && p.name == "entry") {
                inEntry = false
                if (code.matches(Regex("[a-z]{3}"))) out += CatalogLanguage(code, title.ifBlank { code }, count)
            }
            ev = p.next()
        }
        return out
    }

    fun categories(xml: String): List<String> {
        val p = parser(xml)
        val out = mutableListOf<String>()
        var inEntry = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                if (p.name == "entry") inEntry = true
                else if (inEntry && p.name == "title") p.nextText().trim().takeIf { it.isNotEmpty() }?.let(out::add)
            } else if (ev == XmlPullParser.END_TAG && p.name == "entry") inEntry = false
            ev = p.next()
        }
        return out
    }

    /** Client-side: size filter, then smallest first. */
    fun arrange(entries: List<CatalogEntry>, size: SizeFilter): List<CatalogEntry> =
        entries.filter { size.accepts(it.bytes) }.distinctBy { it.url }.sortedBy { it.bytes }
}

/** Cache-first catalogue client (a day per page, compact JSON, its own 512 KB cache). */
class KiwixCatalog(
    private val cache: LearnCache,
    private val transport: LearnTransport = LearnHttp.default,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun languages(): List<CatalogLanguage> = cached("kx_langs", { KiwixOpds.languages(fetch(KiwixOpds.LANGUAGES_URL)) },
        { l -> JSONArray(l.map { JSONArray().put(it.code3).put(it.title).put(it.count) }).toString() },
        { s -> JSONArray(s).let { a -> (0 until a.length()).map { a.getJSONArray(it) }.map { CatalogLanguage(it.getString(0), it.getString(1), it.optInt(2)) } } },
    ).sortedByDescending { it.count }

    suspend fun categories(): List<String> = cached("kx_cats", { KiwixOpds.categories(fetch(KiwixOpds.CATEGORIES_URL)) },
        { JSONArray(it).toString() }, { s -> JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } } })

    suspend fun page(lang3: String?, category: String?, query: String?, start: Int = 0): CatalogPage {
        val url = KiwixOpds.entriesUrl(lang3, category, query, start)
        return cached("kx_p_" + LearnCache.sha1(url).take(16), { KiwixOpds.entries(fetch(url)) }, ::pageToJson, ::pageFromJson)
    }

    private suspend fun <T> cached(key: String, load: () -> T, enc: (T) -> String, dec: (String) -> T): T = withContext(Dispatchers.IO) {
        val hit = cache.getText(key)
        if (hit != null && clock() - hit.savedAt < TTL_MS) runCatching { return@withContext dec(hit.text) }
        runCatching(load).onSuccess { cache.putText(key, enc(it)) }.getOrElse { e ->
            hit?.let { runCatching { dec(it.text) }.getOrNull() } ?: throw e
        }
    }

    private fun fetch(url: String) = String(transport.get(url, "application/atom+xml, application/xml", MAX_BYTES), Charsets.UTF_8)

    fun clear() = cache.clear()

    companion object {
        const val TTL_MS = 24L * 60 * 60 * 1000
        const val MAX_BYTES = 384 * 1024
        const val CACHE_BYTES = 512L * 1024

        fun pageToJson(p: CatalogPage): String = JSONObject().put("total", p.total).put("start", p.start).put("e", JSONArray(p.entries.map { e ->
            JSONObject().put("id", e.id).put("n", e.name).put("t", e.title).put("s", e.summary.take(200)).put("l", e.langs.joinToString(","))
                .put("c", e.category).put("f", e.flavour).put("b", e.bytes).put("d", e.date).put("u", e.url).put("a", e.articles)
        })).toString()

        fun pageFromJson(s: String): CatalogPage {
            val o = JSONObject(s); val a = o.getJSONArray("e")
            return CatalogPage((0 until a.length()).map { a.getJSONObject(it) }.map {
                CatalogEntry(it.optString("id"), it.optString("n"), it.optString("t"), it.optString("s"),
                    it.optString("l").split(',').filter { x -> x.isNotBlank() }, it.optString("c"), it.optString("f"),
                    it.optLong("b"), it.optString("d"), it.optString("u"), it.optLong("a"))
            }, o.optInt("total"), o.optInt("start"))
        }

        @Volatile private var instance: KiwixCatalog? = null
        fun get(context: Context): KiwixCatalog = instance ?: synchronized(this) {
            instance ?: KiwixCatalog(LearnCache(File(context.applicationContext.cacheDir, "kiwix_catalog"), CACHE_BYTES)).also { instance = it }
        }
    }
}

/** A pack this app asked DownloadManager to fetch. */
data class DownloadedPack(val id: Long, val title: String, val fileName: String, val status: Int, val done: Long, val total: Long) {
    val complete: Boolean get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed: Boolean get() = status == DownloadManager.STATUS_FAILED
    val statusLabel: String get() = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Downloaded"
        DownloadManager.STATUS_RUNNING -> if (total > 0) "Downloading ${done * 100 / total}%" else "Downloading"
        DownloadManager.STATUS_PENDING -> "Waiting"
        DownloadManager.STATUS_PAUSED -> "Paused (waiting for Wi-Fi?)"
        else -> "Failed"
    }
}

/** Packs downloaded through this app (DownloadManager only lists its caller's own downloads). */
object OfflineDownloads {
    fun list(ctx: Context): List<DownloadedPack> = runCatching {
        val dm = ctx.getSystemService(DownloadManager::class.java) ?: return emptyList()
        dm.query(DownloadManager.Query()).use { c ->
            val out = mutableListOf<DownloadedPack>()
            while (c.moveToNext()) {
                val uri = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)).orEmpty()
                if (!uri.endsWith(".zim")) continue
                out += DownloadedPack(
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),
                    c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)).orEmpty(),
                    uri.substringAfterLast('/'),
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                )
            }
            out
        }
    }.getOrDefault(emptyList())

    /** Cancels or deletes (DownloadManager removes the file too). */
    fun delete(ctx: Context, id: Long): Boolean = runCatching { ctx.getSystemService(DownloadManager::class.java).remove(id) > 0 }.getOrDefault(false)

    /** Opens the pack in Kiwix (VIEW on the downloaded file), else just opens Kiwix, which scans Downloads. */
    fun open(ctx: Context, id: Long): Boolean {
        val uri = runCatching { ctx.getSystemService(DownloadManager::class.java).getUriForDownloadedFile(id) }.getOrNull()
        if (uri != null) {
            val ok = runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream").setPackage(Kiwix.PACKAGE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }
        return Kiwix.openApp(ctx)
    }
}
