package dev.arc.launcher.data.learn

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Small on-disk cache for the hub (app cache dir, so the system may also clear it). Holds today's compact feed per
 * language, the space photo of the day, and the thumbnails Today shows (fetched when shown, or ahead of time by the
 * small background refresh in [LearnPrefetch]).
 *
 * The whole directory is capped at [maxBytes] (5 MB by default): after each write the oldest entries are evicted
 * until it fits, and day-keyed entries older than [keepDays] are dropped. The raw feed (~300 KB) is never stored;
 * only the fields the hub shows, re-serialised (~10–20 KB a day).
 */
class LearnCache(
    private val dir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Entry(val text: String, val savedAt: Long)

    init { dir.mkdirs() }

    // Reads take no lock: files are written atomically (tmp + rename), so the main thread never waits behind a write.
    fun getText(key: String): Entry? {
        val f = file(key, "json")
        if (!f.isFile) return null
        return runCatching {
            val o = JSONObject(f.readText())
            Entry(o.getString("v"), o.getLong("t"))
        }.getOrNull() ?: run { f.delete(); null }
    }

    @Synchronized
    fun putText(key: String, text: String) {
        val o = JSONObject().put("t", clock()).put("v", text)
        writeAtomic(file(key, "json"), o.toString().toByteArray())
        trim()
    }

    fun getBytes(key: String): ByteArray? = file(key, "bin").takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

    fun hasBytes(key: String): Boolean = file(key, "bin").isFile

    @Synchronized
    fun putBytes(key: String, bytes: ByteArray) {
        if (bytes.size > maxBytes / 4) return // never let one picture push everything else out
        writeAtomic(file(key, "bin"), bytes)
        trim()
    }

    /** Total bytes on disk (for tests and the settings line). */
    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    @Synchronized
    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /** Drops day-stamped entries (key contains _yyyy-MM-dd) older than [keepDays], then the oldest files over the cap. */
    @Synchronized
    fun trim(today: String? = null, keepDays: Int = KEEP_DAYS) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        if (today != null) {
            val cutoff = runCatching { java.time.LocalDate.parse(today).minusDays(keepDays.toLong() - 1) }.getOrNull()
            files.forEach { f ->
                val day = DAY.find(f.name)?.value?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                if (day != null && cutoff != null && day.isBefore(cutoff)) f.delete()
            }
        }
        var left = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = left.sumOf { it.length() }
        while (total > maxBytes && left.isNotEmpty()) {
            val f = left.first()
            total -= f.length()
            f.delete()
            left = left.drop(1)
        }
    }

    private fun file(key: String, ext: String): File {
        val safe = key.replace(UNSAFE, "_")
        val name = if (safe.length <= 80) safe else safe.take(40) + "_" + sha1(key).take(16)
        return File(dir, "$name.$ext")
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        target.setLastModified(clock())
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 5L * 1024 * 1024
        const val KEEP_DAYS = 3
        private val DAY = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val UNSAFE = Regex("[^A-Za-z0-9_.-]")

        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        fun imageKey(url: String) = "img_" + sha1(url)
    }
}

/** Compact JSON for the cached models (only what the hub shows). */
object LearnCodec {

    fun feedToJson(f: DailyFeed): String = JSONObject()
        .put("lang", f.lang).put("date", f.date)
        .putOpt("featured", f.featured?.let(::card))
        .putOpt("picture", f.picture?.let { p ->
            JSONObject().put("title", p.title).put("caption", p.caption).putOpt("thumb", p.thumbUrl)
                .putOpt("file", p.filePage).put("artist", p.artist).put("license", p.license)
        })
        .put("mostRead", JSONArray(f.mostRead.map(::card)))
        .put("news", JSONArray(f.news.map(::blurb)))
        .put("otd", JSONArray(f.onThisDay.map { e ->
            JSONObject().putOpt("year", e.year).put("text", e.text).putOpt("page", e.page?.let(::card)).put("lang", e.lang)
        }))
        .put("dyk", JSONArray(f.didYouKnow.map(::blurb)))
        .toString()

    fun feedFromJson(s: String): DailyFeed {
        val o = JSONObject(s)
        val lang = o.getString("lang")
        return DailyFeed(
            lang = lang,
            date = o.getString("date"),
            featured = o.optJSONObject("featured")?.let(::cardOf),
            picture = o.optJSONObject("picture")?.let { p ->
                PictureOfDay(
                    p.optString("title"), p.optString("caption"), p.optString("thumb").ifBlank { null },
                    p.optString("file").ifBlank { null }, p.optString("artist"), p.optString("license"),
                )
            },
            mostRead = o.optJSONArray("mostRead").objs().map(::cardOf),
            news = o.optJSONArray("news").objs().map(::blurbOf),
            onThisDay = o.optJSONArray("otd").objs().map { e ->
                DayEvent(if (e.has("year")) e.getInt("year") else null, e.optString("text"), e.optJSONObject("page")?.let(::cardOf), e.optString("lang", lang))
            },
            didYouKnow = o.optJSONArray("dyk").objs().map(::blurbOf),
        )
    }

    fun photoToJson(p: SpacePhoto): String = JSONObject()
        .put("title", p.title).put("desc", p.description).putOpt("img", p.imageUrl).putOpt("page", p.pageUrl)
        .putOpt("copyright", p.copyright).put("source", p.source.name).put("date", p.date).toString()

    fun photoFromJson(s: String): SpacePhoto {
        val o = JSONObject(s)
        return SpacePhoto(
            o.optString("title"), o.optString("desc"), o.optString("img").ifBlank { null }, o.optString("page").ifBlank { null },
            o.optString("copyright").ifBlank { null },
            runCatching { SpacePhoto.Source.valueOf(o.optString("source")) }.getOrDefault(SpacePhoto.Source.LIBRARY),
            o.optString("date"),
        )
    }

    fun factsToJson(facts: List<Fact>): String = JSONArray(facts.map { JSONObject().put("l", it.label).put("v", it.value) }).toString()

    fun factsFromJson(s: String): List<Fact> = JSONArray(s).objs().map { Fact(it.optString("l"), it.optString("v")) }

    private fun card(c: WikiCard) = JSONObject().put("title", c.title).put("extract", c.extract).put("desc", c.description)
        .putOpt("thumb", c.thumbUrl).putOpt("url", c.pageUrl).put("lang", c.lang)

    private fun cardOf(o: JSONObject) = WikiCard(
        o.optString("title"), o.optString("extract"), o.optString("desc"),
        o.optString("thumb").ifBlank { null }, o.optString("url").ifBlank { null }, o.optString("lang", "en"),
    )

    private fun blurb(b: Blurb) = JSONObject().put("text", b.text).putOpt("page", b.page?.let(::card)).put("lang", b.lang)

    private fun blurbOf(o: JSONObject) = Blurb(o.optString("text"), o.optJSONObject("page")?.let(::cardOf), o.optString("lang", "en"))

    private fun JSONArray?.objs(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
