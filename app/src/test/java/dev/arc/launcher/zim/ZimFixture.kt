package dev.arc.launcher.zim

import io.airlift.compress.zstd.ZstdCompressor
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/**
 * Writes small ZIM archives for tests, straight from the openZIM "ZIM file format" spec: 80-byte header, MIME list,
 * path pointer list (8-byte offsets, sorted by "<ns><path>"), title pointer list (4-byte entry numbers sorted by
 * "<ns><title>"), directory entries (content and redirect), cluster pointer list, clusters (info byte + blob offset
 * table + blobs; uncompressed, zstd or xz; 4- or 8-byte "extended" offsets) and the trailing MD5.
 */
object ZimFixture {
    enum class Comp(val code: Int) { NONE(1), XZ(4), ZSTD(5) }

    class Cluster(val comp: Comp, val extended: Boolean = false)

    class Item(
        val ns: Char,
        val path: String,
        val title: String = "",
        val mime: String? = null,
        val content: ByteArray? = null,
        /** "C/Target" for a redirect entry. */
        val redirectTo: String? = null,
        val cluster: Int = 0,
    ) {
        val key get() = "$ns$path"
        val titleKey get() = "$ns${title.ifEmpty { path }}"
    }

    fun html(title: String, body: String, extraHead: String = "") =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>$title</title>$extraHead</head><body><h1>$title</h1>$body</body></html>"
            .toByteArray()

    /** A real 48x48 PNG: a rounded tile in [rgb] with a white dot (encoded by hand: IHDR, zlib IDAT, IEND). */
    fun png(rgb: Int = 0x3A7BD5): ByteArray {
        val w = 48
        val raw = ByteArrayOutputStream()
        for (y in 0 until w) {
            raw.write(0) // filter: none
            for (x in 0 until w) {
                val dx = x - 23.5; val dy = y - 23.5
                val corner = (minOf(x, w - 1 - x) < 6 && minOf(y, w - 1 - y) < 6) &&
                    Math.hypot(minOf(x, w - 1 - x) - 6.0, minOf(y, w - 1 - y) - 6.0) > 6
                val dot = dx * dx + dy * dy < 100
                val c = if (dot) 0xFFFFFF else rgb
                raw.write(c shr 16 and 0xFF); raw.write(c shr 8 and 0xFF); raw.write(c and 0xFF); raw.write(if (corner) 0 else 255)
            }
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        fun chunk(type: String, data: ByteArray) {
            val len = data.size
            out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            val td = type.toByteArray() + data
            out.write(td)
            val crc = CRC32().apply { update(td) }.value
            out.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
        }
        chunk("IHDR", byteArrayOf(0, 0, 0, w.toByte(), 0, 0, 0, w.toByte(), 8, 6, 0, 0, 0))
        val z = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(raw.toByteArray()) } }.toByteArray()
        chunk("IDAT", z)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    fun write(
        file: File,
        items: List<Item>,
        clusters: List<Cluster>,
        major: Int = 6,
        minor: Int = 1,
        /** Full path ("W/mainPage", "A/Alpha") of the entry the header's mainPage points to. */
        mainPage: String? = null,
        /** Adds X/listing/titleOrdered/v1 (article entries in C/ sorted by title) into [listingCluster] (uncompressed). */
        titleListingV1: Boolean = false,
        listingCluster: Int = 0,
        /** Header titlePtrPos; false writes 0 (only the v1 listing can then be used). */
        titlePointerList: Boolean = true,
    ): File {
        val all = items.toMutableList()
        val listing = if (titleListingV1) Item('X', "listing/titleOrdered/v1", mime = "application/octet-stream+zimlisting", content = ByteArray(0), cluster = listingCluster) else null
        listing?.let { all += it }
        val sorted = all.sortedWith { a, b -> cmp(a.key.toByteArray(), b.key.toByteArray()) }
        val indexOf = sorted.withIndex().associate { (i, it) -> it.key to i }

        var listingBytes = ByteArray(0)
        if (listing != null) {
            val articles = sorted.withIndex().filter { (_, it) -> it.ns == 'C' && (it.redirectTo != null || it.mime == "text/html") }
                .sortedWith { a, b -> cmp(a.value.title.ifEmpty { a.value.path }.toByteArray(), b.value.title.ifEmpty { b.value.path }.toByteArray()) }
            listingBytes = ByteArray(articles.size * 4).also { b -> articles.forEachIndexed { k, (i, _) -> putLe(b, k * 4, i.toLong(), 4) } }
        }
        fun contentOf(it: Item) = if (it === listing) listingBytes else it.content!!

        val mimes = sorted.mapNotNull { it.mime }.distinct()
        // Blob numbers in each cluster, in path order.
        val blobs = HashMap<Item, Int>()
        val clusterItems = clusters.indices.map { c -> sorted.filter { it.redirectTo == null && it.cluster == c } }
        clusterItems.forEach { list -> list.forEachIndexed { b, it -> blobs[it] = b } }

        val clusterBytes = clusters.mapIndexed { c, spec ->
            val os = if (spec.extended) 8 else 4
            val data = clusterItems[c].map(::contentOf)
            val table = ByteArray((data.size + 1) * os)
            var off = table.size.toLong()
            data.forEachIndexed { i, d -> putLe(table, i * os, off, os); off += d.size }
            putLe(table, data.size * os, off, os)
            val raw = ByteArrayOutputStream().apply { write(table); data.forEach { write(it) } }.toByteArray()
            val body = when (spec.comp) {
                Comp.NONE -> raw
                Comp.ZSTD -> ZstdCompressor().let { z -> val o = ByteArray(z.maxCompressedLength(raw.size)); o.copyOf(z.compress(raw, 0, raw.size, o, 0, o.size)) }
                Comp.XZ -> ByteArrayOutputStream().also { o -> XZOutputStream(o, LZMA2Options(6)).use { it.write(raw) } }.toByteArray()
            }
            byteArrayOf((spec.comp.code or if (spec.extended) 0x10 else 0).toByte()) + body
        }

        val dirents = sorted.map { it ->
            val o = ByteArrayOutputStream()
            fun le(v: Long, n: Int) { for (k in 0 until n) o.write(((v ushr (8 * k)) and 0xFF).toInt()) }
            if (it.redirectTo != null) {
                le(0xFFFF, 2); o.write(0); o.write(it.ns.code); le(0, 4)
                le(indexOf.getValue(it.redirectTo.replaceFirst("/", "")).toLong(), 4)
            } else {
                le(mimes.indexOf(it.mime).toLong(), 2); o.write(0); o.write(it.ns.code); le(0, 4)
                le(it.cluster.toLong(), 4); le(blobs.getValue(it).toLong(), 4)
            }
            o.write(it.path.toByteArray()); o.write(0); o.write(it.title.toByteArray()); o.write(0)
            o.toByteArray()
        }

        val mimeList = ByteArrayOutputStream().apply { mimes.forEach { write(it.toByteArray()); write(0) }; write(0) }.toByteArray()
        val n = sorted.size
        val mimePos = 80L
        val pathPtrPos = mimePos + mimeList.size
        val titlePtrPos = pathPtrPos + 8L * n
        var direntPos = titlePtrPos + 4L * n
        val direntOffsets = dirents.map { d -> direntPos.also { direntPos += d.size } }
        val clusterPtrPos = direntPos
        var clusterPos = clusterPtrPos + 8L * clusters.size
        val clusterOffsets = clusterBytes.map { b -> clusterPos.also { clusterPos += b.size } }
        val checksumPos = clusterPos

        val out = ByteArrayOutputStream()
        val header = ByteArray(80)
        putLe(header, 0, 72173914, 4)
        putLe(header, 4, major.toLong(), 2)
        putLe(header, 6, minor.toLong(), 2)
        for (i in 0 until 16) header[8 + i] = (file.name.hashCode() * 31 + i * 17).toByte()
        putLe(header, 24, n.toLong(), 4)
        putLe(header, 28, clusters.size.toLong(), 4)
        putLe(header, 32, pathPtrPos, 8)
        putLe(header, 40, if (titlePointerList) titlePtrPos else 0, 8)
        putLe(header, 48, clusterPtrPos, 8)
        putLe(header, 56, mimePos, 8)
        putLe(header, 64, mainPage?.let { indexOf.getValue(it.replaceFirst("/", "")).toLong() } ?: 0xFFFFFFFFL, 4)
        putLe(header, 68, 0xFFFFFFFFL, 4)
        putLe(header, 72, checksumPos, 8)
        out.write(header)
        out.write(mimeList)
        val ptrs = ByteArray(8 * n).also { b -> direntOffsets.forEachIndexed { i, p -> putLe(b, i * 8, p, 8) } }
        out.write(ptrs)
        val byTitle = sorted.indices.sortedWith { a, b -> cmp(sorted[a].titleKey.toByteArray(), sorted[b].titleKey.toByteArray()) }
        out.write(ByteArray(4 * n).also { b -> byTitle.forEachIndexed { k, i -> putLe(b, k * 4, i.toLong(), 4) } })
        dirents.forEach { out.write(it) }
        out.write(ByteArray(8 * clusters.size).also { b -> clusterOffsets.forEachIndexed { i, p -> putLe(b, i * 8, p, 8) } })
        clusterBytes.forEach { out.write(it) }
        val body = out.toByteArray()
        file.writeBytes(body + MessageDigest.getInstance("MD5").digest(body))
        return file
    }

    // ------------------------------------------------------------------------------------------------ ready-made packs

    val alphaHtml = html(
        "Alpha",
        "<p>Alpha is the first letter of the Greek alphabet.<sup class=\"reference\">[1]</sup> It comes before " +
            "<a href=\"Beta\">Beta</a>.</p><p><img src=\"logo.png\" alt=\"logo\"></p><script>document.write('tracking')</script>" +
            "<p>External: <a href=\"https://example.org/alpha\">example.org</a>.</p>",
        extraHead = "<link rel=\"stylesheet\" href=\"style.css\">",
    )
    val betaHtml = html("Beta", "<p>Beta is the second letter of the Greek alphabet; it follows <a href=\"Alpha\">Alpha</a>.</p>")
    val css = "h1{font-weight:bold}".toByteArray()

    /**
     * New layout (format 6.1): C/Alpha (zstd), C/Beta (zstd), C/Gamma → C/Alpha redirect, C/style.css and C/logo.png
     * (uncompressed), metadata and W/mainPage → C/Alpha. Cluster 0 is uncompressed, cluster 1 zstd.
     */
    fun newLayout(file: File, titleListingV1: Boolean = false, extended: Boolean = false, title: String = "Test Wikipedia", lang: String = "eng") = write(
        file,
        listOf(
            Item('C', "Alpha", "Alpha", "text/html", alphaHtml, cluster = 1),
            Item('C', "Beta", "Beta", "text/html", betaHtml, cluster = 1),
            Item('C', "Gamma", "Gamma", redirectTo = "C/Alpha"),
            Item('C', "style.css", mime = "text/css", content = css, cluster = 0),
            Item('C', "logo.png", mime = "image/png", content = png(0xD0603A), cluster = 0),
            Item('M', "Title", mime = "text/plain", content = title.toByteArray(), cluster = 0),
            Item('M', "Language", mime = "text/plain", content = lang.toByteArray(), cluster = 0),
            Item('M', "Description", mime = "text/plain", content = "Three tiny articles about Greek letters".toByteArray(), cluster = 0),
            Item('M', "Illustration_48x48@1", mime = "image/png", content = png(), cluster = 0),
            Item('W', "mainPage", redirectTo = "C/Alpha"),
        ),
        listOf(Cluster(Comp.NONE, extended), Cluster(Comp.ZSTD, extended)),
        mainPage = "W/mainPage",
        titleListingV1 = titleListingV1,
    )

    /** Old layout (format 5): A/ articles (xz cluster), I/ image, -/favicon, M/ metadata, header mainPage → A/Alpha. */
    fun oldLayout(file: File) = write(
        file,
        listOf(
            Item('A', "Alpha", "Alpha", "text/html", alphaHtml.toString(Charsets.UTF_8).replace("logo.png", "../I/logo.png").replace("style.css", "../-/style.css").toByteArray(), cluster = 1),
            Item('A', "Beta", "Beta", "text/html", betaHtml, cluster = 1),
            Item('A', "Gamma", "Gamma", redirectTo = "A/Alpha"),
            Item('I', "logo.png", mime = "image/png", content = png(0xD0603A), cluster = 0),
            Item('-', "style.css", mime = "text/css", content = css, cluster = 0),
            Item('-', "favicon", mime = "image/png", content = png(0x2E9E5B), cluster = 0),
            Item('M', "Title", mime = "text/plain", content = "Old Layout Pack".toByteArray(), cluster = 0),
            Item('M', "Language", mime = "text/plain", content = "fra".toByteArray(), cluster = 0),
        ),
        listOf(Cluster(Comp.NONE), Cluster(Comp.XZ)),
        major = 5,
        minor = 0,
        mainPage = "A/Alpha",
    )

    private fun putLe(b: ByteArray, at: Int, v: Long, n: Int) {
        for (k in 0 until n) b[at + k] = ((v ushr (8 * k)) and 0xFF).toByte()
    }

    private fun cmp(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
