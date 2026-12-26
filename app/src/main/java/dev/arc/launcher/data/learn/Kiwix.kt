package dev.arc.launcher.data.learn

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.util.Locale

/**
 * Offline Wikipedia through the separately installed Kiwix app (org.kiwix.kiwixmobile).
 *
 * Kiwix's reader (kiwix-android, libkiwix) is GPL-3.0, so nothing of it is embedded here: Andy only detects the app,
 * offers to install it, hands it search queries, and (only when the user explicitly confirms) asks Android's
 * DownloadManager to fetch a ZIM pack into Downloads, where Kiwix finds it.
 *
 * Intents verified against kiwix-android's AndroidManifest.xml / PendingIntentParser (Dec 2026):
 *  - ACTION_PROCESS_TEXT (text/plain, EXTRA_PROCESS_TEXT) → opens Kiwix's search with that query;
 *  - the launcher intent opens the app (its library tab has the built-in downloader);
 *  - there is no public intent that opens the download screen directly or a given article by title.
 *
 * Nothing downloads by default. Sizes are from https://download.kiwix.org/zim/wikipedia/ (Dec 2026) and are shown
 * as "about"; the links are Kiwix's stable "latest" permalinks (download.kiwix.org/zim/<name>.zim).
 */
object Kiwix {
    const val PACKAGE = "org.kiwix.kiwixmobile"
    const val PLAY_URL = "https://play.google.com/store/apps/details?id=$PACKAGE"
    const val FDROID_URL = "https://f-droid.org/packages/$PACKAGE/"
    const val CATALOG_URL = "https://download.kiwix.org/zim/wikipedia/"

    fun isInstalled(ctx: Context): Boolean = ctx.packageManager.getLaunchIntentForPackage(PACKAGE) != null

    fun openApp(ctx: Context): Boolean = ctx.packageManager.getLaunchIntentForPackage(PACKAGE)?.let { start(ctx, it) } ?: false

    /** Kiwix's own search for [query] (in whichever ZIM is open). */
    fun search(ctx: Context, query: String): Boolean = start(
        ctx,
        Intent(Intent.ACTION_PROCESS_TEXT).setPackage(PACKAGE).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, query).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true),
    )

    /** Play Store app (market://), else the Play web page, else F-Droid. */
    fun install(ctx: Context): Boolean =
        start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE"))) ||
            start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(PLAY_URL))) ||
            start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_URL)))

    fun installFromFdroid(ctx: Context): Boolean = start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_URL)))

    fun openUrl(ctx: Context, url: String): Boolean = start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }
}

/** One Kiwix Wikipedia pack. */
data class ZimPack(
    /** File stem, e.g. "wikipedia_en_top_mini". */
    val name: String,
    val lang: String,
    val title: String,
    val blurb: String,
    /** Approximate size in bytes (catalogue, Dec 2026). */
    val bytes: Long,
    /** A complete Wikipedia rather than a selection. */
    val full: Boolean = false,
    /** Exact file from the catalogue (Browse all); null = Kiwix's "latest" permalink for [name]. */
    val downloadUrl: String? = null,
) {
    /** The file to download: the catalogue's link, else Kiwix's permalink to the newest build of this pack. */
    val url: String get() = downloadUrl ?: "https://download.kiwix.org/zim/$name.zim"
    val sizeLabel: String get() = OfflineLibrary.formatBytes(bytes)
}

object OfflineLibrary {
    private const val MB = 1024L * 1024
    private const val GB = 1024L * MB

    private val LANG_NAMES = mapOf(
        "en" to "English", "ar" to "العربية", "fr" to "Français", "es" to "Español", "de" to "Deutsch", "ur" to "اردو",
        "hi" to "हिन्दी", "fa" to "فارسی", "id" to "Bahasa Indonesia", "it" to "Italiano", "ja" to "日本語", "pt" to "Português",
        "ru" to "Русский", "tr" to "Türkçe", "zh" to "中文",
    )

    // name → approx size, from the Kiwix mirror listing (latest build of each, Dec 2026).
    private val SIZES: Map<String, Long> = mapOf(
        "en_medicine_mini" to 166 * MB, "en_top_mini" to 283 * MB, "en_top_nopic" to (3.2 * GB).toLong(),
        "en_all_mini" to 13 * GB, "en_all_nopic" to 49 * GB, "en_all_maxi" to 119 * GB,
        "ar_medicine_mini" to 88 * MB, "ar_top_mini" to 238 * MB, "ar_top_nopic" to 955 * MB,
        "ar_all_mini" to (5.1 * GB).toLong(), "ar_all_nopic" to (8.4 * GB).toLong(), "ar_all_maxi" to 18 * GB,
        "fr_top_mini" to 146 * MB, "fr_all_mini" to (5.3 * GB).toLong(), "fr_all_nopic" to 12 * GB, "fr_all_maxi" to 52 * GB,
        "es_top_mini" to 207 * MB, "es_all_mini" to (3.8 * GB).toLong(), "es_all_nopic" to 12 * GB, "es_all_maxi" to 34 * GB,
        "de_top_mini" to 130 * MB, "de_all_mini" to (5.4 * GB).toLong(), "de_all_nopic" to 19 * GB, "de_all_maxi" to 47 * GB,
        "ur_top_mini" to 214 * MB, "ur_all_mini" to (1.3 * GB).toLong(), "ur_all_nopic" to (2.1 * GB).toLong(), "ur_all_maxi" to (6.1 * GB).toLong(),
        "hi_top_mini" to 211 * MB, "hi_all_mini" to 418 * MB, "hi_all_nopic" to 875 * MB, "hi_all_maxi" to (1.8 * GB).toLong(),
        "fa_top_mini" to 212 * MB, "fa_all_mini" to (3.5 * GB).toLong(), "fa_all_nopic" to (7.4 * GB).toLong(), "fa_all_maxi" to 14 * GB,
        "id_top_mini" to 261 * MB, "id_all_mini" to (1.7 * GB).toLong(), "id_all_nopic" to (4.5 * GB).toLong(), "id_all_maxi" to (9.5 * GB).toLong(),
        "it_top_mini" to 114 * MB, "it_all_mini" to (3.3 * GB).toLong(), "it_all_nopic" to 10 * GB, "it_all_maxi" to 25 * GB,
        "ja_top_mini" to 182 * MB, "ja_all_mini" to (3.8 * GB).toLong(), "ja_all_nopic" to 17 * GB, "ja_all_maxi" to 28 * GB,
        "pt_top_mini" to 146 * MB, "pt_all_mini" to (1.6 * GB).toLong(), "pt_all_nopic" to (6.6 * GB).toLong(), "pt_all_maxi" to 19 * GB,
        "ru_top_mini" to 221 * MB, "ru_all_mini" to (5.6 * GB).toLong(), "ru_all_nopic" to 17 * GB, "ru_all_maxi" to 35 * GB,
        "tr_top_mini" to 144 * MB, "tr_all_mini" to (1.1 * GB).toLong(), "tr_all_nopic" to (3.5 * GB).toLong(), "tr_all_maxi" to (8.3 * GB).toLong(),
        "zh_top_mini" to 517 * MB, "zh_all_mini" to (3.3 * GB).toLong(), "zh_all_nopic" to 14 * GB, "zh_all_maxi" to 25 * GB,
    )

    fun languageName(lang: String): String = LANG_NAMES[lang] ?: Locale(lang).getDisplayLanguage(Locale(lang)).ifBlank { lang }

    fun hasPacks(lang: String) = SIZES.keys.any { it.startsWith("${lang}_") }

    private fun pack(lang: String, sel: String): ZimPack? {
        val bytes = SIZES["${lang}_$sel"] ?: return null
        val language = languageName(lang)
        val (title, blurb, full) = when (sel) {
            "medicine_mini" -> Triple("$language · Medicine (mini)", "Health and medical articles, intro sections only", false)
            "top_mini" -> Triple("$language · Top articles (mini)", "The most-read articles, intro sections only", false)
            "top_nopic" -> Triple("$language · Top articles (no pictures)", "The most-read articles in full, without images", false)
            "all_mini" -> Triple("$language · FULL Wikipedia (mini)", "Every article, intro sections only", true)
            "all_nopic" -> Triple("$language · FULL Wikipedia (no pictures)", "Every article in full, without images", true)
            "all_maxi" -> Triple("$language · FULL Wikipedia (with pictures)", "Every article in full, with images", true)
            else -> return null
        }
        return ZimPack("wikipedia_${lang}_$sel", lang, title, blurb, bytes, full)
    }

    /** Languages most people in [country] read, besides the phone's language (shortlist only). */
    private val COUNTRY_LANGS = mapOf(
        "AE" to listOf("ar", "ur", "hi"), "SA" to listOf("ar", "ur"), "QA" to listOf("ar", "ur", "hi"), "KW" to listOf("ar", "hi"),
        "BH" to listOf("ar", "ur"), "OM" to listOf("ar", "ur"), "EG" to listOf("ar"), "JO" to listOf("ar"), "PK" to listOf("ur"),
        "IN" to listOf("hi"), "IR" to listOf("fa"), "TR" to listOf("tr"), "ID" to listOf("id"),
    )

    /** Small curated packs for [lang], the [country]'s common languages, and English; smallest first. */
    fun recommended(lang: String, country: String = ""): List<ZimPack> {
        val langs = (listOf(lang) + COUNTRY_LANGS[country.uppercase(Locale.ROOT)].orEmpty() + "en").distinct().filter { hasPacks(it) }
        return langs.flatMap { l -> listOf("medicine_mini", "top_mini", "top_nopic").mapNotNull { pack(l, it) } }.sortedBy { it.bytes }
    }

    /** Complete Wikipedia databases for [lang] (and English), smallest first. */
    fun full(lang: String): List<ZimPack> {
        val langs = listOf(lang, "en").distinct().filter { hasPacks(it) }
        return langs.flatMap { l -> listOf("all_mini", "all_nopic", "all_maxi").mapNotNull { pack(l, it) } }.sortedBy { it.bytes }
    }

    fun formatBytes(b: Long): String = when {
        b >= GB -> String.format(Locale.US, if (b >= 10 * GB) "%.0f GB" else "%.1f GB", b.toDouble() / GB)
        b >= MB -> String.format(Locale.US, "%.0f MB", b.toDouble() / MB)
        else -> String.format(Locale.US, "%.0f KB", b / 1024.0)
    }

    /** Free bytes where downloads land (shared storage). */
    fun freeBytes(): Long = runCatching {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).takeIf { it.exists() }
            ?: Environment.getExternalStorageDirectory()
        StatFs(dir.path).availableBytes
    }.getOrDefault(0L)

    /** True when the pack plus a 1 GB safety margin fits. */
    fun fits(pack: ZimPack, free: Long = freeBytes()): Boolean = free - pack.bytes > 1 * GB

    /** Whether Andy can hand the download to DownloadManager (shared Downloads needs no permission from API 29). */
    val canEnqueue: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /**
     * Starts the download the user just confirmed: DownloadManager into Downloads (Kiwix scans it), Wi-Fi only unless
     * [wifiOnly] is false. Returns the download id, or null if it fell back to opening the link in the browser.
     */
    fun enqueue(ctx: Context, pack: ZimPack, wifiOnly: Boolean): Long? {
        // Only ever Kiwix's own download servers (the catalogue's links are checked again here).
        if (!LearnHttp.isZimDownload(pack.url)) return null
        if (!canEnqueue) {
            Kiwix.openUrl(ctx, pack.url)
            return null
        }
        return runCatching {
            val dm = ctx.getSystemService(DownloadManager::class.java)
            val req = DownloadManager.Request(Uri.parse(pack.url))
                .setTitle("${pack.title} (${pack.sizeLabel})")
                .setDescription("Offline Wikipedia for Kiwix")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, pack.url.substringAfterLast('/'))
                .setAllowedOverMetered(!wifiOnly)
                .setAllowedOverRoaming(false)
            if (wifiOnly) req.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
            dm.enqueue(req)
        }.getOrElse {
            Kiwix.openUrl(ctx, pack.url)
            null
        }
    }
}
