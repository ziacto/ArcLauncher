package dev.arc.launcher.data.zim

import org.tukaani.xz.BasicArrayCache
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Random-access bytes of one ZIM file. Reads must be safe from several threads at once (positional reads).
 */
interface ZimSource : Closeable {
    val size: Long

    /** Reads exactly [len] bytes at [pos], or throws [EOFException]. */
    fun readFully(pos: Long, dst: ByteArray, off: Int = 0, len: Int = dst.size)

    companion object {
        fun of(file: File): ZimSource = RandomAccessFile(file, "r").let { ChannelSource(it.channel, it) }
    }
}

/** A [ZimSource] over a [FileChannel] (a file, or a ParcelFileDescriptor's stream channel). */
class ChannelSource(private val channel: FileChannel, private val owner: Closeable = channel) : ZimSource {
    override val size: Long = channel.size()

    override fun readFully(pos: Long, dst: ByteArray, off: Int, len: Int) {
        val buf = ByteBuffer.wrap(dst, off, len)
        var at = pos
        while (buf.hasRemaining()) {
            val n = channel.read(buf, at)
            if (n < 0) throw EOFException("ZIM file ends early")
            at += n
        }
    }

    override fun close() = owner.close()
}

/** One directory entry (RFC: openZIM "ZIM file format", Directory Entries). */
data class ZimEntry(
    /** Position in the path-ordered pointer list ("entry number"). */
    val index: Int,
    val namespace: Char,
    /** Path inside the namespace, UTF-8, not URL-encoded. */
    val path: String,
    /** Stored title; empty means "use the path". */
    val rawTitle: String,
    /** MIME type, or null for redirects and deprecated entries. */
    val mimeType: String?,
    val cluster: Int = -1,
    val blob: Int = -1,
    /** Entry number of the target for redirects, else -1. */
    val redirectIndex: Int = -1,
    val deleted: Boolean = false,
) {
    val isRedirect: Boolean get() = redirectIndex >= 0
    val title: String get() = rawTitle.ifEmpty { path }
    /** "C/Foo" — namespace and path, the form used throughout the public API. */
    val fullPath: String get() = "$namespace/$path"
    val isHtml: Boolean get() = mimeType?.startsWith("text/html") == true
}

/**
 * Reads a Kiwix ZIM archive in place, written from the public openZIM specification
 * (https://wiki.openzim.org/wiki/ZIM_file_format plus its "Search indexes", "Metadata", "Well known entries" and
 * "ZIM file format old namespace" pages, read Dec 2026). No code from libzim/libkiwix (GPL) is used.
 *
 * Implemented: header (format 5 and 6.x), MIME list, path and title pointer lists, content / redirect / deprecated
 * directory entries, clusters (uncompressed; LZMA2/XZ via XZ for Java; zstd via [ZstdInputStream]; extended clusters
 * with 64-bit blob offsets), the main page (header field, else W/mainPage), metadata (M/…), the old (A/, I/, -/) and
 * new (C/) namespace layouts, and title search over X/listing/titleOrdered/v1, X/listing/titleOrdered/v0 or the header
 * title pointer list. Not implemented: Xapian full-text / title indexes (X/fulltext/xapian), split archives (.zimaa…),
 * checksum verification.
 *
 * Nothing is loaded whole: lookups binary-search the on-disk pointer lists (O(log n) small reads, so a 100 GB pack opens
 * instantly), decompressed clusters go into an LRU cache capped at [cacheBytes], and clusters too big for the cache are
 * streamed and skipped through to the wanted blob.
 */
class ZimReader(private val source: ZimSource, private val cacheBytes: Long = 24L shl 20) : Closeable {

    val majorVersion: Int
    val minorVersion: Int
    val uuid: ByteArray
    val entryCount: Int
    val clusterCount: Int
    private val pathPtrPos: Long
    private val titlePtrPos: Long
    private val clusterPtrPos: Long
    private val mimeListPos: Long
    private val mainPageIndex: Long
    private val checksumPos: Long
    val mimeTypes: List<String>

    /** Recently read directory entries by entry number (binary searches keep re-reading the same top levels). */
    private val direntCache = object : LinkedHashMap<Int, ZimEntry>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ZimEntry>?) = size > 4096
    }

    /** New layout (format 6.1+): user content in C/. Old layout: articles in A/, images in I/, layout in -/. */
    val newNamespaces: Boolean
    /** Namespace of the readable articles: 'C' (new layout) or 'A' (old layout). */
    val contentNamespace: Char

    init {
        val h = ByteArray(80)
        source.readFully(0, h)
        if (le32(h, 0) != MAGIC) throw ZimFormatException("Not a ZIM file")
        majorVersion = le16(h, 4)
        minorVersion = le16(h, 6)
        if (majorVersion !in 5..6) throw ZimFormatException("Unsupported ZIM version $majorVersion.$minorVersion")
        uuid = h.copyOfRange(8, 24)
        entryCount = le32(h, 24)
        clusterCount = le32(h, 28)
        pathPtrPos = le64(h, 32)
        titlePtrPos = le64(h, 40)
        clusterPtrPos = le64(h, 48)
        mimeListPos = le64(h, 56)
        mainPageIndex = le32(h, 64).toLong() and 0xFFFFFFFFL
        checksumPos = le64(h, 72)
        if (entryCount < 0 || clusterCount < 0) throw ZimFormatException("Too many entries")
        checkRange(pathPtrPos, entryCount * 8L, "path pointer list")
        checkRange(clusterPtrPos, clusterCount * 8L, "cluster pointer list")
        mimeTypes = readMimeList()
        // Format 6.1 introduced the C/ layout; some writers in the transition kept the minor at 0, so also probe for C/.
        newNamespaces = (majorVersion == 6 && minorVersion >= 1) ||
            (entryCount > 0 && lowerBound(byteArrayOf('C'.code.toByte())).let { it < entryCount && entryAt(it).namespace == 'C' } &&
                lowerBound(byteArrayOf('A'.code.toByte())).let { it >= entryCount || entryAt(it).namespace != 'A' })
        contentNamespace = if (newNamespaces) 'C' else 'A'
    }

    val uuidHex: String get() = uuid.joinToString("") { "%02x".format(it) }
    val fileSize: Long get() = source.size

    private fun checkRange(pos: Long, len: Long, what: String) {
        if (pos < 0 || len < 0 || pos + len > source.size) throw ZimFormatException("Broken ZIM: $what out of range")
    }

    private fun readMimeList(): List<String> {
        val out = ArrayList<String>()
        var pos = mimeListPos
        val buf = ByteArray(4096)
        val sb = java.io.ByteArrayOutputStream()
        val end = minOf(source.size, mimeListPos + 64 * 1024)
        while (pos < end) {
            val n = minOf(buf.size.toLong(), end - pos).toInt()
            source.readFully(pos, buf, 0, n)
            for (i in 0 until n) {
                val b = buf[i]
                if (b.toInt() == 0) {
                    if (sb.size() == 0) return out
                    out += sb.toString("UTF-8")
                    sb.reset()
                } else sb.write(b.toInt())
            }
            pos += n
        }
        throw ZimFormatException("Broken ZIM: unterminated MIME list")
    }

    // ------------------------------------------------------------------------------------------------ entries

    /** The directory entry at position [index] of the path-ordered list. */
    fun entryAt(index: Int): ZimEntry {
        if (index !in 0 until entryCount) throw ZimFormatException("Entry $index out of range")
        synchronized(direntCache) { direntCache[index]?.let { return it } }
        val ptr = ByteArray(8)
        source.readFully(pathPtrPos + index * 8L, ptr)
        val e = readDirent(index, le64(ptr, 0))
        synchronized(direntCache) { direntCache[index] = e }
        return e
    }

    private fun readDirent(index: Int, pos: Long): ZimEntry {
        if (pos < 0 || pos >= source.size) throw ZimFormatException("Broken ZIM: entry $index out of range")
        var size = 256
        while (true) {
            val n = minOf(size.toLong(), source.size - pos).toInt()
            val b = ByteArray(n)
            source.readFully(pos, b)
            if (n < 12) throw ZimFormatException("Broken ZIM: truncated entry")
            val mime = le16(b, 0)
            val ns = (b[3].toInt() and 0xFF).toChar()
            val redirect = mime == 0xFFFF
            val deleted = mime == 0xFFFE || mime == 0xFFFD
            val strStart = if (redirect) 12 else 16
            val pathEnd = indexOfZero(b, strStart, n)
            val titleEnd = if (pathEnd >= 0) indexOfZero(b, pathEnd + 1, n) else -1
            if (titleEnd < 0) {
                if (n < size || size >= 1 shl 20) throw ZimFormatException("Broken ZIM: unterminated entry")
                size *= 4
                continue
            }
            val path = String(b, strStart, pathEnd - strStart, Charsets.UTF_8)
            val title = String(b, pathEnd + 1, titleEnd - pathEnd - 1, Charsets.UTF_8)
            return when {
                redirect -> ZimEntry(index, ns, path, title, null, redirectIndex = le32(b, 8))
                deleted -> ZimEntry(index, ns, path, title, null, deleted = true)
                else -> ZimEntry(
                    index, ns, path, title, mimeTypes.getOrNull(mime) ?: "application/octet-stream",
                    cluster = le32(b, 8), blob = le32(b, 12),
                )
            }
        }
    }

    /** Sort key of the path-ordered list: namespace byte followed by the UTF-8 path. */
    private fun pathKey(e: ZimEntry): ByteArray = (e.namespace + e.path).toByteArray(Charsets.UTF_8)

    /** First entry number whose path key is >= [key]. */
    private fun lowerBound(key: ByteArray): Int {
        var lo = 0
        var hi = entryCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareBytes(pathKey(entryAt(mid)), key) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The entry at namespace [ns] / [path] (not following redirects), or null. */
    fun find(ns: Char, path: String): ZimEntry? {
        if (entryCount == 0) return null
        val key = (ns + path).toByteArray(Charsets.UTF_8)
        val i = lowerBound(key)
        if (i >= entryCount) return null
        val e = entryAt(i)
        return if (e.namespace == ns && e.path == path) e else null
    }

    /**
     * Looks up "C/Foo", "A/Foo", "-/favicon" or a bare "Foo" (taken as an article in the content namespace). On the new
     * layout an old-style "A/Foo" falls back to C/Foo and C/A/Foo, so links between layouts keep working.
     */
    fun find(fullPath: String): ZimEntry? {
        val p = fullPath.removePrefix("/")
        if (p.length >= 2 && p[1] == '/') {
            find(p[0], p.substring(2))?.let { return it }
            if (newNamespaces) {
                if (p[0] == 'A' || p[0] == 'I' || p[0] == '-') find('C', p.substring(2))?.let { return it }
                find('C', p)?.let { return it }
            }
            return null
        }
        return find(contentNamespace, p)
    }

    /** Follows redirects (at most [maxHops]); null for a broken or looping chain or a deleted entry. */
    fun resolve(entry: ZimEntry, maxHops: Int = 16): ZimEntry? {
        var e = entry
        repeat(maxHops) {
            if (e.deleted) return null
            if (!e.isRedirect) return e
            if (e.redirectIndex !in 0 until entryCount) return null
            e = entryAt(e.redirectIndex)
        }
        return null
    }

    /** The pack's start page, redirects followed. */
    fun mainPage(): ZimEntry? {
        if (mainPageIndex != 0xFFFFFFFFL && mainPageIndex < entryCount) resolve(entryAt(mainPageIndex.toInt()))?.let { return it }
        return find('W', "mainPage")?.let(::resolve)
    }

    // ------------------------------------------------------------------------------------------------ metadata

    fun metadataBytes(key: String, max: Int = 1 shl 20): ByteArray? =
        find('M', key)?.let(::resolve)?.takeIf { !it.isRedirect }?.let { runCatching { readBlob(it, max) }.getOrNull() }

    fun metadata(key: String): String? = metadataBytes(key, 64 * 1024)?.toString(Charsets.UTF_8)?.trim()?.ifEmpty { null }

    val title: String? get() = metadata("Title")
    /** ISO 639-3 code(s), comma separated, e.g. "eng". */
    val language: String? get() = metadata("Language")
    val description: String? get() = metadata("Description")

    /** The 48x48 PNG illustration (M/Illustration_48x48@1), else an old-layout favicon. */
    fun illustration(): ByteArray? =
        metadataBytes("Illustration_48x48@1", 256 * 1024)
            ?: find('-', "favicon")?.let(::resolve)?.let { runCatching { readBlob(it, 256 * 1024) }.getOrNull() }
            ?: find('I', "favicon.png")?.let(::resolve)?.let { runCatching { readBlob(it, 256 * 1024) }.getOrNull() }

    // ------------------------------------------------------------------------------------------------ clusters

    private class ClusterInfo(val offset: Long, val end: Long, val compression: Int, val extended: Boolean)

    private fun clusterInfo(n: Int): ClusterInfo {
        if (n !in 0 until clusterCount) throw ZimFormatException("Cluster $n out of range")
        val b = ByteArray(16)
        val count = if (n + 1 < clusterCount) 16 else 8
        source.readFully(clusterPtrPos + n * 8L, b, 0, count)
        val off = le64(b, 0)
        var end = if (count == 16) le64(b, 8) else source.size
        if (end <= off || end > source.size) end = source.size
        if (off < 0 || off >= source.size) throw ZimFormatException("Broken ZIM: cluster $n out of range")
        val info = ByteArray(1)
        source.readFully(off, info)
        val i = info[0].toInt() and 0xFF
        return ClusterInfo(off, end, i and 0x0F, i and 0x10 != 0)
    }

    private val clusterCache = object : LinkedHashMap<Int, ByteArray>(16, .75f, true) {
        var bytes = 0L
    }

    /** Cache statistics, for tests and diagnostics. */
    @Volatile var cacheHits = 0; private set
    @Volatile var cacheMisses = 0; private set
    val cachedBytes: Long get() = synchronized(clusterCache) { clusterCache.bytes }

    private fun cacheGet(n: Int): ByteArray? = synchronized(clusterCache) { clusterCache[n] }?.also { cacheHits++ }

    private fun cachePut(n: Int, data: ByteArray) = synchronized(clusterCache) {
        clusterCache.put(n, data)?.let { clusterCache.bytes -= it.size }
        clusterCache.bytes += data.size
        val it = clusterCache.entries.iterator()
        while (clusterCache.bytes > cacheBytes && it.hasNext()) {
            val e = it.next()
            if (e.key == n) continue
            clusterCache.bytes -= e.value.size
            it.remove()
        }
    }

    /** Biggest decompressed cluster kept in the cache; bigger ones are streamed. */
    private val maxCachedCluster: Long get() = cacheBytes / 2

    /** Size in bytes of the entry's content (redirects must be resolved first). */
    fun blobSize(entry: ZimEntry): Long = openBlob(entry).use { it.size }

    /** The entry's content as bytes; throws if it is bigger than [max]. */
    fun readBlob(entry: ZimEntry, max: Int = 64 shl 20): ByteArray = openBlob(entry).use { b ->
        if (b.size > max) throw IOException("Entry ${entry.fullPath} is too big (${b.size} bytes)")
        val out = ByteArray(b.size.toInt())
        var n = 0
        while (n < out.size) {
            val r = b.read(out, n, out.size - n)
            if (r < 0) throw EOFException("ZIM entry ends early")
            n += r
        }
        out
    }

    /** A stream over one blob that knows its size. */
    class Blob(input: InputStream, val size: Long) : FilterInputStream(input)

    /** Opens the content of [entry] (a content entry, not a redirect) as a stream; small clusters come from the cache. */
    fun openBlob(entry: ZimEntry): Blob {
        if (entry.isRedirect || entry.deleted || entry.cluster < 0) throw IOException("${entry.fullPath} has no content")
        val n = entry.cluster
        val b = entry.blob
        cacheGet(n)?.let { return sliceBlob(it, b, extended(it)) }
        val ci = clusterInfo(n)
        val os = if (ci.extended) 8 else 4
        when (ci.compression) {
            0, 1 -> {
                // Uncompressed: blob offsets and data are read straight from the file.
                val base = ci.offset + 1
                val first = readOffset(base, os)
                if (first < os || first > MAX_OFFSET_TABLE || first % os != 0L) throw ZimFormatException("Broken ZIM: bad cluster $n")
                val count = first / os - 1
                if (b < 0 || b >= count) throw ZimFormatException("Blob $b out of range in cluster $n")
                val start = readOffset(base + b.toLong() * os, os)
                val stop = readOffset(base + (b + 1L) * os, os)
                // Blobs live after the offset table, in order: anything else points into the table or outside the file.
                if (start < first || stop < start || base + stop > source.size) throw ZimFormatException("Broken ZIM: bad blob offsets")
                return Blob(RangeStream(source, base + start, base + stop), stop - start)
            }
            4, 5 -> {
                cacheMisses++
                val raw = RangeStream(source, ci.offset + 1, ci.end)
                val z = if (ci.compression == 5) ZstdInputStream(raw, ZSTD_MAX_WINDOW) else XZInputStream(raw, XZ_MEMORY_LIMIT_KIB, BasicArrayCache.getInstance())
                try {
                    val head = readN(z, os)
                    val first = offsetAt(head, 0, os)
                    if (first < os || first > MAX_OFFSET_TABLE || first % os != 0L) throw ZimFormatException("Broken ZIM: bad cluster $n")
                    val table = head + readN(z, (first - os).toInt())
                    val count = (first / os - 1).toInt()
                    if (b < 0 || b >= count) throw ZimFormatException("Blob $b out of range in cluster $n")
                    val total = offsetAt(table, count, os)
                    if (total < first) throw ZimFormatException("Broken ZIM: bad cluster $n")
                    if (total <= maxCachedCluster) {
                        val all = ByteArray(total.toInt() + 1)
                        all[0] = if (ci.extended) 1 else 0
                        table.copyInto(all, 1)
                        readInto(z, all, 1 + table.size, total.toInt() - table.size)
                        z.close()
                        cachePut(n, all)
                        return sliceBlob(all, b, ci.extended)
                    }
                    // Too big to cache: stream through to the blob.
                    val start = offsetAt(table, b, os)
                    val stop = offsetAt(table, b + 1, os)
                    if (start < first || stop < start) throw ZimFormatException("Broken ZIM: bad blob offsets")
                    skipN(z, start - table.size)
                    return Blob(LimitStream(z, stop - start), stop - start)
                } catch (e: Throwable) {
                    runCatching { z.close() }
                    throw e
                }
            }
            2, 3 -> throw ZimFormatException("This pack uses zlib/bzip2 clusters (pre-2010), which aren't supported")
            else -> throw ZimFormatException("Unknown cluster compression ${ci.compression}")
        }
    }

    /** Cached clusters store a flag byte (1 = extended) before the decompressed data. */
    private fun extended(cached: ByteArray) = cached[0].toInt() == 1

    private fun sliceBlob(c: ByteArray, b: Int, extended: Boolean): Blob {
        val os = if (extended) 8 else 4
        val first = offsetAt(c, 1, os, raw = true)
        if (first < os || first > MAX_OFFSET_TABLE || first % os != 0L || 1 + first > c.size) throw ZimFormatException("Broken ZIM: bad cluster")
        val count = (first / os - 1).toInt()
        if (b < 0 || b >= count) throw ZimFormatException("Blob $b out of range")
        val start = offsetAt(c, 1 + b * os, os, raw = true)
        val stop = offsetAt(c, 1 + (b + 1) * os, os, raw = true)
        if (start < first || stop < start || 1 + stop > c.size) throw ZimFormatException("Broken ZIM: bad blob offsets")
        return Blob(ByteArrayInputStream(c, 1 + start.toInt(), (stop - start).toInt()), stop - start)
    }

    private fun readOffset(pos: Long, os: Int): Long {
        val b = ByteArray(os)
        source.readFully(pos, b)
        return offsetAt(b, 0, os, raw = true)
    }

    /** Offset number [i] of a blob offset table (or, with [raw], the offset stored at byte [i]). */
    private fun offsetAt(b: ByteArray, i: Int, os: Int, raw: Boolean = false): Long {
        val at = if (raw) i else i * os
        return if (os == 8) le64(b, at) else le32(b, at).toLong() and 0xFFFFFFFFL
    }

    // ------------------------------------------------------------------------------------------------ title search

    /** A list of entry numbers sorted by title; [withNamespace] when the sort key is "<ns><title>". */
    private class TitleList(val pos: Long, val count: Int, val withNamespace: Boolean)

    private val titleList: TitleList? by lazy {
        fun listing(path: String, withNs: Boolean): TitleList? {
            val e = find('X', path)?.let(::resolve) ?: return null
            if (e.isRedirect || e.cluster < 0) return null
            val ci = runCatching { clusterInfo(e.cluster) }.getOrNull() ?: return null
            if (ci.compression > 1) return null // the spec requires listings to be stored uncompressed
            val os = if (ci.extended) 8 else 4
            val base = ci.offset + 1
            val start = readOffset(base + e.blob.toLong() * os, os)
            val stop = readOffset(base + (e.blob + 1L) * os, os)
            if (stop < start || base + stop > source.size) return null
            return TitleList(base + start, ((stop - start) / 4).toInt(), withNs)
        }
        runCatching { listing("listing/titleOrdered/v1", false) }.getOrNull()
            ?: runCatching { listing("listing/titleOrdered/v0", true) }.getOrNull()
            ?: titlePtrPos.takeIf { it > 0 && it + entryCount * 4L <= source.size }?.let { TitleList(it, entryCount, true) }
    }

    /** Which title index search uses: "v1", "v0", "titlePtrPos" or "none" (for tests and diagnostics). */
    val titleIndexKind: String
        get() = titleList?.let { l -> if (!l.withNamespace) "v1" else if (l.pos == titlePtrPos) "titlePtrPos" else "v0" } ?: "none"

    private fun titleEntry(list: TitleList, i: Int): ZimEntry {
        val b = ByteArray(4)
        source.readFully(list.pos + i * 4L, b)
        return entryAt(le32(b, 0))
    }

    private fun titleKey(list: TitleList, e: ZimEntry): ByteArray =
        (if (list.withNamespace) e.namespace + e.title else e.title).toByteArray(Charsets.UTF_8)

    /**
     * Articles whose title starts with [query], best effort case-insensitively: the sorted title list is binary-searched
     * for the query as typed, Capitalised, lower case, UPPER case and Title Case, so a search costs a few dozen small
     * reads whatever the pack size. Redirects are returned resolved (deduplicated, keeping the redirect's title as
     * [ZimHitEntry.title]). Only HTML articles (and redirects to them) in the content namespace are returned.
     */
    fun searchTitles(query: String, limit: Int = 20): List<ZimHitEntry> {
        val q = query.trim()
        val list = titleList ?: return emptyList()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val variants = linkedSetOf(
            q,
            q.replaceFirstChar { it.uppercaseChar() },
            q.lowercase(),
            q.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } },
            q.uppercase(),
            q.replaceFirstChar { it.uppercaseChar() }.let { it.first() + it.drop(1).lowercase() },
        )
        val hits = LinkedHashMap<Int, ZimHitEntry>()
        for (v in variants) {
            if (hits.size >= limit) break
            val prefix = (if (list.withNamespace) contentNamespace + v else v).toByteArray(Charsets.UTF_8)
            var lo = 0
            var hi = list.count
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareBytes(titleKey(list, titleEntry(list, mid)), prefix) < 0) lo = mid + 1 else hi = mid
            }
            var i = lo
            var scanned = 0
            while (i < list.count && hits.size < limit && scanned < limit * 8) {
                val e = titleEntry(list, i++)
                scanned++
                if (!startsWith(titleKey(list, e), prefix)) break
                if (e.namespace != contentNamespace) continue
                val target = resolve(e) ?: continue
                if (!target.isHtml) continue
                if (!e.title.startsWith(q, ignoreCase = true)) continue
                hits.putIfAbsent(target.index, ZimHitEntry(e.title, target))
            }
        }
        return hits.values.sortedWith(
            compareBy<ZimHitEntry> { !it.title.equals(q, ignoreCase = true) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
        )
    }

    override fun close() {
        synchronized(clusterCache) { clusterCache.clear(); clusterCache.bytes = 0 }
        source.close()
    }

    companion object {
        const val MAGIC = 72173914
        /** Decoder memory per cluster: 32 MiB for XZ (an LZMA2 dictionary that big is already rare) and zstd's window. */
        private const val XZ_MEMORY_LIMIT_KIB = 32 * 1024
        private const val ZSTD_MAX_WINDOW = 32 shl 20
        /**
         * Largest blob offset table a cluster may have (16 MiB: two to four million blobs). A broken or hostile
         * header claiming more would make the reader allocate and read gigabytes before finding out.
         */
        private const val MAX_OFFSET_TABLE = 16L shl 20

        fun open(file: File, cacheBytes: Long = 24L shl 20) = ZimReader(ZimSource.of(file), cacheBytes)

        internal fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        internal fun le32(b: ByteArray, i: Int) = le16(b, i) or (le16(b, i + 2) shl 16)
        internal fun le64(b: ByteArray, i: Int) = (le32(b, i).toLong() and 0xFFFFFFFFL) or (le32(b, i + 4).toLong() shl 32)

        private fun indexOfZero(b: ByteArray, from: Int, to: Int): Int {
            for (i in from until to) if (b[i].toInt() == 0) return i
            return -1
        }

        /** Unsigned byte-wise comparison (UTF-8 strings sort this way in ZIM pointer lists). */
        internal fun compareBytes(a: ByteArray, b: ByteArray): Int {
            val n = minOf(a.size, b.size)
            for (i in 0 until n) {
                val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                if (d != 0) return d
            }
            return a.size - b.size
        }

        private fun startsWith(a: ByteArray, prefix: ByteArray): Boolean {
            if (a.size < prefix.size) return false
            for (i in prefix.indices) if (a[i] != prefix[i]) return false
            return true
        }

        private fun readN(input: InputStream, n: Int): ByteArray = ByteArray(n).also { readInto(input, it, 0, n) }

        private fun readInto(input: InputStream, b: ByteArray, off: Int, len: Int) {
            var n = 0
            while (n < len) {
                val r = input.read(b, off + n, len - n)
                if (r < 0) throw EOFException("ZIM cluster ends early")
                n += r
            }
        }

        private fun skipN(input: InputStream, n: Long) {
            var left = n
            val scratch = ByteArray(64 * 1024)
            while (left > 0) {
                val s = input.skip(left)
                if (s > 0) { left -= s; continue }
                val r = input.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
                if (r < 0) throw EOFException("ZIM cluster ends early")
                left -= r
            }
        }
    }
}

/** One title-search result: the title that matched (perhaps a redirect's) and the article it leads to. */
data class ZimHitEntry(val title: String, val entry: ZimEntry)

/** Buffered stream over bytes [from, to) of a [ZimSource]. */
private class RangeStream(private val src: ZimSource, private var pos: Long, private val end: Long) : InputStream() {
    private val buf = ByteArray(64 * 1024)
    private var bufPos = 0
    private var bufLen = 0

    private fun fill(): Boolean {
        if (pos >= end) return false
        val n = minOf(buf.size.toLong(), end - pos).toInt()
        src.readFully(pos, buf, 0, n)
        pos += n
        bufPos = 0
        bufLen = n
        return true
    }

    override fun read(): Int {
        if (bufPos == bufLen && !fill()) return -1
        return buf[bufPos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (bufPos == bufLen) {
            // Large reads go straight to the file.
            if (len >= buf.size && pos < end) {
                val n = minOf(len.toLong(), end - pos).toInt()
                src.readFully(pos, b, off, n)
                pos += n
                return n
            }
            if (!fill()) return -1
        }
        val n = minOf(len, bufLen - bufPos)
        System.arraycopy(buf, bufPos, b, off, n)
        bufPos += n
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0) return 0
        val inBuf = minOf(n, (bufLen - bufPos).toLong())
        bufPos += inBuf.toInt()
        val rest = minOf(n - inBuf, end - pos)
        pos += rest
        return inBuf + rest
    }

    override fun available(): Int = (bufLen - bufPos) + minOf(Int.MAX_VALUE.toLong(), end - pos).toInt().coerceAtLeast(0)
}

/** At most [left] bytes of [input]. */
private class LimitStream(input: InputStream, private var left: Long) : FilterInputStream(input) {
    override fun read(): Int {
        if (left <= 0) return -1
        val r = super.read()
        if (r >= 0) left--
        return r
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val r = super.read(b, off, minOf(len.toLong(), left).toInt())
        if (r > 0) left -= r
        return r
    }

    override fun skip(n: Long): Long {
        val s = super.skip(minOf(n, left))
        left -= s
        return s
    }

    override fun available(): Int = minOf(super.available().toLong(), left).toInt()
}
