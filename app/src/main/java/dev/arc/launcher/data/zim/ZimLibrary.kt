package dev.arc.launcher.data.zim

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One ZIM pack the user added to Andy's offline library. */
data class ZimPackInfo(
    /** Stable id: the first 16 hex digits of the ZIM's UUID (the same file added twice is one pack). */
    val id: String,
    /** Where it lives: a content:// document Uri (persisted permission), "download:<DownloadManager id>" or file://. */
    val uri: String,
    /** File name, e.g. "wikipedia_en_top_mini_2026-11.zim". */
    val fileName: String,
    /** M/Title, else the file name without ".zim". */
    val title: String,
    /** M/Language (ISO 639-3, e.g. "eng"), possibly empty. */
    val language: String,
    val description: String,
    val sizeBytes: Long,
    val entryCount: Int,
    /** Cached copy of M/Illustration_48x48@1 (PNG), if the pack has one. */
    val iconPath: String?,
    val addedAt: Long,
)

/** A title-search result: open it with [ZimLibrary.article] or the reader at ([packId], [path]). */
data class ZimHit(val packId: String, val packTitle: String, val title: String, val path: String)

/**
 * Andy's built-in offline library of Kiwix ZIM packs (Wikipedia, Wiktionary, Stack Exchange, …). Works fully offline;
 * packs are read in place with [ZimReader], never copied or loaded whole.
 *
 * Public API for the orchestrator / agent tools (all suspend functions run on [Dispatchers.IO]):
 * ```
 * val lib = ZimLibrary.open(context)          // process-wide instance; cheap
 * lib.packs.value                             // List<ZimPackInfo> the user added
 * lib.search("photosynth", limit = 5)         // List<ZimHit> — title prefix matches across all packs
 * lib.article(hit.packId, hit.path)           // plain text "Title\n\nBody…" (≤ 20,000 chars) or null
 * lib.mainPage(packId)                        // path of the pack's start page, e.g. "C/Main_Page"
 * ```
 * Paths are "<namespace>/<path>" as stored in the ZIM ("C/Paris" on current packs, "A/Paris" on pre-2021 ones); a
 * bare "Paris" means the pack's article namespace. Search is by title prefix only (best-effort case-insensitive); the
 * packs' Xapian full-text index is not supported.
 */
class ZimLibrary internal constructor(context: Context, prefsName: String = PREFS) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val iconDir = File(app.filesDir, "zim_icons")

    private val _packs = MutableStateFlow(load())
    val packs: StateFlow<List<ZimPackInfo>> = _packs

    /** Reader text size in percent (WebView textZoom). */
    var textZoom: Int
        get() = sp.getInt("text_zoom", 100)
        set(v) = sp.edit { putInt("text_zoom", v.coerceIn(60, 240)) }

    fun pack(id: String): ZimPackInfo? = _packs.value.firstOrNull { it.id == id }

    // ------------------------------------------------------------------------------------------------ adding packs

    /** Adds a .zim the user picked with ACTION_OPEN_DOCUMENT, keeping read access across restarts. */
    suspend fun addDocument(uri: Uri): ZimPackInfo = io {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "pack.zim"
        register(uri.toString(), name)
    }

    /** Adds a .zim file Andy can read directly (tests, app-private storage). */
    suspend fun addFile(file: File): ZimPackInfo = io { register(Uri.fromFile(file).toString(), file.name) }

    /**
     * Finds .zim packs that Andy itself downloaded with DownloadManager (the Learn hub's offline library) and adds the
     * new ones. No storage permission is needed: DownloadManager lists and opens an app's own downloads.
     */
    suspend fun findDownloads(): List<ZimPackInfo> = io {
        val dm = app.getSystemService(DownloadManager::class.java) ?: return@io emptyList()
        val found = ArrayList<Pair<Long, String>>()
        runCatching {
            dm.query(DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL))?.use { c ->
                val idCol = c.getColumnIndex(DownloadManager.COLUMN_ID)
                val titleCol = c.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val localCol = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                while (c.moveToNext()) {
                    val local = if (localCol >= 0) c.getString(localCol).orEmpty() else ""
                    val title = if (titleCol >= 0) c.getString(titleCol).orEmpty() else ""
                    val name = Uri.decode(local.substringAfterLast('/')).ifEmpty { title }
                    if (name.endsWith(".zim", true) || title.endsWith(".zim", true)) found += c.getLong(idCol) to name
                }
            }
        }
        val known = _packs.value.map { it.uri }.toSet()
        found.filter { "download:${it.first}" !in known }.mapNotNull { (id, name) ->
            runCatching { register("download:$id", name) }.getOrNull()
        }
    }

    fun remove(id: String) {
        val p = pack(id) ?: return
        closeReader(id)
        if (p.uri.startsWith("content:")) {
            runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(p.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        p.iconPath?.let { File(it).delete() }
        save(_packs.value.filter { it.id != id })
    }

    private fun register(uri: String, fileName: String): ZimPackInfo {
        val reader = ZimReader(openSource(uri), cacheBytes = 4L shl 20)
        val info = try {
            val id = reader.uuidHex.take(16)
            val icon = runCatching { reader.illustration() }.getOrNull()?.let { png ->
                iconDir.mkdirs()
                File(iconDir, "$id.png").apply { writeBytes(png) }.path
            }
            ZimPackInfo(
                id = id,
                uri = uri,
                fileName = fileName,
                title = reader.title ?: fileName.removeSuffix(".zim").replace('_', ' '),
                language = reader.language.orEmpty(),
                description = reader.description.orEmpty(),
                sizeBytes = reader.fileSize,
                entryCount = reader.entryCount,
                iconPath = icon,
                addedAt = System.currentTimeMillis(),
            )
        } finally {
            reader.close()
        }
        closeReader(info.id)
        save(_packs.value.filter { it.id != info.id } + info)
        return info
    }

    // ------------------------------------------------------------------------------------------------ readers

    private val readers = object : LinkedHashMap<String, ZimReader>(4, .75f, true) {}

    /** The open reader for [id] (opened on first use; at most [MAX_OPEN] stay open). Blocking: call off the main thread. */
    fun reader(id: String): ZimReader? {
        releaseJob?.cancel() // a page is being served: the readers stay
        synchronized(readers) { readers[id]?.let { return it } }
        val p = pack(id) ?: return null
        val r = runCatching { ZimReader(openSource(p.uri), cacheBytes = READER_CACHE_BYTES) }.getOrNull() ?: return null
        synchronized(readers) {
            readers[id]?.let { r.close(); return it }
            readers[id] = r
            while (readers.size > MAX_OPEN) {
                val eldest = readers.entries.first()
                readers.remove(eldest.key)
                runCatching { eldest.value.close() }
            }
        }
        return r
    }

    private fun closeReader(id: String) {
        synchronized(readers) { readers.remove(id) }?.let { runCatching { it.close() } }
    }

    /**
     * Closes every open reader (their cluster caches and file handles). Nothing is lost: the next [reader] call
     * reopens the pack. Call it when the reader UI goes away; [scheduleRelease] does so a moment later.
     */
    fun releaseReaders() {
        val open = synchronized(readers) { readers.values.toList().also { readers.clear() } }
        open.forEach { runCatching { it.close() } }
    }

    private val releaseScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var releaseJob: Job? = null

    /**
     * Releases the readers after [delayMs] unless one is asked for meanwhile (the WebView may still fetch an image or
     * two as a page closes). The reader UI (ZimNav) should call this when it is disposed.
     */
    fun scheduleRelease(delayMs: Long = RELEASE_DELAY_MS) {
        releaseJob?.cancel()
        releaseJob = releaseScope.launch {
            delay(delayMs)
            releaseReaders()
        }
    }

    private fun openSource(uri: String): ZimSource {
        val source = when {
            uri.startsWith("file:") -> ZimSource.of(File(Uri.parse(uri).path ?: throw IOException("Bad file")))
            uri.startsWith("download:") -> {
                val dm = app.getSystemService(DownloadManager::class.java) ?: throw IOException("No DownloadManager")
                pfdSource(dm.openDownloadedFile(uri.removePrefix("download:").toLong()))
            }
            else -> pfdSource(app.contentResolver.openFileDescriptor(Uri.parse(uri), "r") ?: throw IOException("Can't open the pack"))
        }
        if (source.size < 80) {
            source.close()
            throw IOException("This file can't be read in place. Copy it to the phone's storage and add it again.")
        }
        return source
    }

    private fun pfdSource(pfd: ParcelFileDescriptor): ZimSource {
        val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        return try {
            ChannelSource(stream.channel, stream)
        } catch (e: Exception) {
            stream.close()
            throw IOException("This file can't be read in place.", e)
        }
    }

    // ------------------------------------------------------------------------------------------------ public queries

    /** Title-prefix matches across all added packs, best matches first. */
    suspend fun search(query: String, limit: Int = 10): List<ZimHit> = io {
        if (query.isBlank()) return@io emptyList()
        val all = _packs.value.flatMap { p ->
            val r = reader(p.id) ?: return@flatMap emptyList()
            runCatching { r.searchTitles(query, limit) }.getOrDefault(emptyList()).map { ZimHit(p.id, p.title, it.title, it.entry.fullPath) }
        }
        all.sortedWith(compareBy<ZimHit> { !it.title.equals(query.trim(), true) }.thenBy { it.title.length }).take(limit)
    }

    /** Title suggestions within one pack. */
    suspend fun suggest(packId: String, query: String, limit: Int = 8): List<ZimHit> = io {
        val p = pack(packId) ?: return@io emptyList()
        val r = reader(packId) ?: return@io emptyList()
        runCatching { r.searchTitles(query, limit) }.getOrDefault(emptyList()).map { ZimHit(p.id, p.title, it.title, it.entry.fullPath) }
    }

    /** Display title of the entry at [path] (redirects followed), or null. */
    suspend fun title(packId: String, path: String): String? = io {
        reader(packId)?.let { r -> runCatching { r.find(path)?.let(r::resolve)?.title?.replace('_', ' ') }.getOrNull() }
    }

    /** The pack's start page path ("C/Main_Page"), or null. */
    suspend fun mainPage(packId: String): String? = io { reader(packId)?.let { r -> runCatching { r.mainPage()?.fullPath }.getOrNull() } }

    /**
     * Plain text of the article at [path] in pack [packId] ("Title\n\nBody"), redirects followed, scripts/styles/reference
     * markers removed, clipped to [maxChars]. Null if the pack or article is missing or isn't text.
     */
    suspend fun article(packId: String, path: String, maxChars: Int = 20_000): String? = io {
        val r = reader(packId) ?: return@io null
        runCatching {
            val e = r.find(path)?.let(r::resolve) ?: return@runCatching null
            val mime = e.mimeType.orEmpty()
            if (!mime.startsWith("text/")) return@runCatching null
            val raw = r.readBlob(e, 16 shl 20).toString(Charsets.UTF_8)
            if (e.isHtml) {
                val title = ZimText.titleOf(raw) ?: e.title
                val body = ZimText.htmlToText(raw)
                ZimText.clip(if (body.startsWith(title)) body else "$title\n\n$body", maxChars)
            } else ZimText.clip(raw, maxChars)
        }.getOrNull()
    }

    // ------------------------------------------------------------------------------------------------ storage

    private fun load(): List<ZimPackInfo> = runCatching {
        val arr = JSONArray(sp.getString("packs", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ZimPackInfo(
                o.getString("id"), o.getString("uri"), o.optString("file"), o.optString("title"), o.optString("lang"),
                o.optString("desc"), o.optLong("size"), o.optInt("entries"), o.optString("icon").ifEmpty { null }, o.optLong("added"),
            )
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<ZimPackInfo>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().put("id", p.id).put("uri", p.uri).put("file", p.fileName).put("title", p.title).put("lang", p.language)
                    .put("desc", p.description).put("size", p.sizeBytes).put("entries", p.entryCount).put("icon", p.iconPath ?: "")
                    .put("added", p.addedAt),
            )
        }
        sp.edit { putString("packs", arr.toString()) }
        _packs.value = list
    }

    companion object {
        private const val PREFS = "arc_zim"
        private const val MAX_OPEN = 3
        /** Decompressed-cluster cache per open reader (three readers at most: ~36 MB in all). */
        private const val READER_CACHE_BYTES = 12L shl 20
        /** How long after the reader UI closes its readers are let go. */
        const val RELEASE_DELAY_MS = 1_000L

        @Volatile private var instance: ZimLibrary? = null

        /** The process-wide library (packs persist in SharedPreferences "arc_zim"). */
        fun open(context: Context): ZimLibrary = instance ?: synchronized(this) {
            instance ?: ZimLibrary(context.applicationContext).also { instance = it }
        }

        private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

        fun formatBytes(b: Long): String = when {
            b >= 1L shl 30 -> "%.1f GB".format(b / (1024.0 * 1024 * 1024))
            b >= 1L shl 20 -> "%.0f MB".format(b / (1024.0 * 1024))
            b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
            else -> "$b B"
        }

        /** "eng" → "English" (best effort; ISO 639-3 or 639-1 codes, comma-separated lists use the first). */
        fun languageName(code: String): String {
            val c = code.substringBefore(',').trim()
            if (c.isEmpty()) return ""
            return runCatching { java.util.Locale.forLanguageTag(c).getDisplayLanguage(java.util.Locale.ENGLISH) }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.equals(c, true) } ?: c
        }
    }
}
