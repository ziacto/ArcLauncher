package dev.arc.launcher.zim

import dev.arc.launcher.data.zim.ZimFormatException
import dev.arc.launcher.data.zim.ZimReader
import dev.arc.launcher.data.zim.ZimSource
import dev.arc.launcher.data.zim.ZimText
import dev.arc.launcher.zim.ZimFixture.Cluster
import dev.arc.launcher.zim.ZimFixture.Comp
import dev.arc.launcher.zim.ZimFixture.Item
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** ZimReader against archives written by [ZimFixture] from the spec. Plain JVM tests (no Android needed). */
class ZimReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun newPack(name: String = "new.zim", v1: Boolean = false, extended: Boolean = false) =
        ZimReader.open(ZimFixture.newLayout(File(tmp.root, name), titleListingV1 = v1, extended = extended))

    @Test fun parsesHeaderMimeListAndMetadata() = newPack().use { z ->
        assertEquals(6, z.majorVersion)
        assertEquals(1, z.minorVersion)
        assertTrue(z.newNamespaces)
        assertEquals('C', z.contentNamespace)
        assertEquals(10, z.entryCount)
        assertEquals(2, z.clusterCount)
        assertEquals(listOf("text/html", "image/png", "text/css", "text/plain"), z.mimeTypes)
        assertEquals("Test Wikipedia", z.title)
        assertEquals("eng", z.language)
        assertEquals("Three tiny articles about Greek letters", z.description)
        val png = z.illustration()!!
        assertArrayEquals(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()), png.copyOf(4))
        assertEquals(32, z.uuidHex.length)
    }

    @Test fun entriesAreSortedAndFoundByPath() = newPack().use { z ->
        val paths = (0 until z.entryCount).map { z.entryAt(it).fullPath }
        assertEquals(paths.sortedWith { a, b -> ZimReaderTestSupport.cmp(a.replaceFirst("/", ""), b.replaceFirst("/", "")) }, paths)
        assertEquals("Alpha", z.find('C', "Alpha")!!.title)
        assertEquals("C/Beta", z.find("C/Beta")!!.fullPath)
        assertEquals("C/Beta", z.find("Beta")!!.fullPath) // bare path → content namespace
        assertEquals("C/Beta", z.find("A/Beta")!!.fullPath) // old-style link on a new-layout pack
        assertNull(z.find("C/Delta"))
        assertNull(z.find('M', "Nope"))
    }

    @Test fun followsRedirectsAndMainPage() = newPack().use { z ->
        val gamma = z.find("C/Gamma")!!
        assertTrue(gamma.isRedirect)
        assertNull(gamma.mimeType)
        val target = z.resolve(gamma)!!
        assertEquals("C/Alpha", target.fullPath)
        assertArrayEquals(ZimFixture.alphaHtml, z.readBlob(target))
        // Header mainPage → W/mainPage (a redirect) → C/Alpha.
        assertEquals("C/Alpha", z.mainPage()!!.fullPath)
    }

    @Test fun readsUncompressedAndZstdClusters() = newPack().use { z ->
        assertArrayEquals(ZimFixture.css, z.readBlob(z.find("C/style.css")!!))
        assertEquals("image/png", z.find("C/logo.png")!!.mimeType)
        assertArrayEquals(ZimFixture.alphaHtml, z.readBlob(z.find("C/Alpha")!!))
        assertArrayEquals(ZimFixture.betaHtml, z.readBlob(z.find("C/Beta")!!))
        assertEquals(ZimFixture.betaHtml.size.toLong(), z.blobSize(z.find("C/Beta")!!))
    }

    @Test fun readsExtendedClusters() = newPack("ext.zim", extended = true).use { z ->
        assertArrayEquals(ZimFixture.css, z.readBlob(z.find("C/style.css")!!))
        assertArrayEquals(ZimFixture.betaHtml, z.readBlob(z.find("C/Beta")!!))
        assertEquals("Test Wikipedia", z.title)
    }

    @Test fun clusterCacheHitsAndEviction() {
        newPack().use { z ->
            z.readBlob(z.find("C/Alpha")!!)
            assertEquals(1, z.cacheMisses)
            z.readBlob(z.find("C/Beta")!!) // same zstd cluster: served from the cache
            assertEquals(1, z.cacheMisses)
            assertEquals(1, z.cacheHits)
            assertTrue(z.cachedBytes > 0)
        }
        // Three ~40 KB zstd clusters and a 90 KB cache that holds two: reading 0, 1, 2 evicts 0, so 0 is decompressed again.
        val big = Random(3).let { r -> List(3) { i -> ByteArray(40_000) { (r.nextInt(26) + 'a'.code).toByte() } + "end$i".toByteArray() } }
        val file = ZimFixture.write(
            File(tmp.root, "lru.zim"),
            big.mapIndexed { i, b -> Item('C', "P$i", mime = "text/html", content = b, cluster = i) },
            List(3) { Cluster(Comp.ZSTD) },
        )
        ZimReader(ZimSource.of(file), cacheBytes = 90_000).use { z ->
            for (i in listOf(0, 1, 2, 0)) assertArrayEquals(big[i], z.readBlob(z.find("C/P$i")!!))
            assertEquals(4, z.cacheMisses)
            z.readBlob(z.find("C/P2")!!)
            assertEquals(4, z.cacheMisses) // 2 was used more recently than 1, so it stayed
            assertTrue(z.cachedBytes <= 90_000)
        }
        // A cluster bigger than half the cache is streamed, never cached, and still reads correctly.
        ZimReader(ZimSource.of(file), cacheBytes = 20_000).use { z ->
            assertArrayEquals(big[2], z.readBlob(z.find("C/P2")!!))
            assertEquals(0L, z.cachedBytes)
        }
    }

    @Test fun streamsBlobsFromLargeClusters() {
        val blobs = List(5) { i -> ByteArray(300_000 + i) { ((it * (i + 3)) % 97).toByte() } }
        val file = ZimFixture.write(
            File(tmp.root, "large.zim"),
            blobs.mapIndexed { i, b -> Item('C', "B$i", mime = "application/octet-stream", content = b, cluster = 0) },
            listOf(Cluster(Comp.ZSTD)),
        )
        ZimReader(ZimSource.of(file), cacheBytes = 1L shl 20).use { z ->
            for (i in listOf(4, 0, 3)) {
                val e = z.find("C/B$i")!!
                assertArrayEquals(blobs[i], z.readBlob(e))
            }
            assertEquals(0L, z.cachedBytes) // 1.5 MB cluster > half the 1 MB cache
        }
    }

    @Test fun titleSearchOverTitlePointerList() = newPack().use { z ->
        assertEquals("titlePtrPos", z.titleIndexKind)
        assertEquals(listOf("Alpha"), z.searchTitles("Al").map { it.title })
        assertEquals(listOf("Alpha"), z.searchTitles("al").map { it.title }) // case-insensitive best effort
        assertEquals(listOf("Beta"), z.searchTitles("BETA").map { it.title })
        // The redirect matches by its own title and leads to its target.
        val g = z.searchTitles("gam").single()
        assertEquals("Gamma", g.title)
        assertEquals("C/Alpha", g.entry.fullPath)
        // Images, CSS and metadata never come back.
        assertTrue(z.searchTitles("logo").isEmpty())
        assertTrue(z.searchTitles("Title").isEmpty())
        assertTrue(z.searchTitles("zzz").isEmpty())
    }

    @Test fun titleSearchPrefersV1Listing() {
        val f = ZimFixture.newLayout(File(tmp.root, "v1.zim"), titleListingV1 = true)
        ZimReader.open(f).use { z ->
            assertEquals("v1", z.titleIndexKind)
            assertEquals(listOf("Alpha"), z.searchTitles("a", 5).map { it.title })
            assertEquals(listOf("Beta"), z.searchTitles("B").map { it.title })
            assertEquals("C/Alpha", z.searchTitles("Gamma").single().entry.fullPath)
        }
    }

    @Test fun oldNamespaceLayout() {
        ZimReader.open(ZimFixture.oldLayout(File(tmp.root, "old.zim"))).use { z ->
            assertEquals(5, z.majorVersion)
            assertFalse(z.newNamespaces)
            assertEquals('A', z.contentNamespace)
            assertEquals("Old Layout Pack", z.title)
            assertEquals("fra", z.language)
            assertEquals("A/Alpha", z.mainPage()!!.fullPath) // header mainPage points straight at the article
            assertEquals("A/Alpha", z.resolve(z.find("A/Gamma")!!)!!.fullPath)
            assertEquals("A/Beta", z.find("Beta")!!.fullPath)
            assertTrue(String(z.readBlob(z.find("A/Alpha")!!)).contains("../I/logo.png")) // xz cluster
            assertArrayEquals(ZimFixture.betaHtml, z.readBlob(z.find("A/Beta")!!))
            assertNotNull(z.find("I/logo.png"))
            assertNotNull(z.illustration()) // -/favicon
            assertEquals(listOf("Beta"), z.searchTitles("be").map { it.title })
        }
    }

    @Test fun largePackSearchReadsLittle() {
        val names = (0 until 30_000).map { "Article %05d %s".format(it, listOf("river", "mountain", "city", "song")[it % 4]) } + listOf("Zebra", "zebrafish", "Zeppelin")
        val items = names.mapIndexed { i, n ->
            Item('C', n.replace(' ', '_'), n, "text/html", "<p>$n</p>".toByteArray(), cluster = i % 4)
        }
        val file = ZimFixture.write(File(tmp.root, "big.zim"), items, List(4) { Cluster(Comp.ZSTD) })
        val reads = AtomicInteger()
        val src = ZimSource.of(file)
        val counting = object : ZimSource by src {
            override fun readFully(pos: Long, dst: ByteArray, off: Int, len: Int) {
                reads.incrementAndGet(); src.readFully(pos, dst, off, len)
            }
        }
        ZimReader(counting).use { z ->
            reads.set(0)
            val t0 = System.nanoTime()
            val hits = z.searchTitles("zeb", 10)
            val ms = (System.nanoTime() - t0) / 1e6
            assertEquals(listOf("Zebra", "zebrafish"), hits.map { it.title })
            assertTrue("search took ${reads.get()} reads", reads.get() < 400)
            assertTrue("search took $ms ms", ms < 2_000)
            assertEquals("Article 12345 mountain", z.find("C/Article_12345_mountain")!!.title)
        }
    }

    @Test fun rejectsNonZimAndBrokenFiles() {
        val junk = File(tmp.root, "junk.zim").apply { writeBytes(Random(5).nextBytes(4096)) }
        try { ZimReader.open(junk).close(); fail() } catch (_: ZimFormatException) {}
        val good = ZimFixture.newLayout(File(tmp.root, "t.zim")).readBytes()
        val truncated = File(tmp.root, "trunc.zim").apply { writeBytes(good.copyOf(200)) }
        try {
            ZimReader.open(truncated).use { z -> z.readBlob(z.find("C/Alpha")!!) }
            fail()
        } catch (_: java.io.IOException) {}
    }

    @Test fun htmlToTextDropsScriptsAndReferences() {
        val text = ZimText.htmlToText(ZimFixture.alphaHtml.toString(Charsets.UTF_8))
        assertTrue(text, text.startsWith("Alpha"))
        assertTrue(text, text.contains("Alpha is the first letter of the Greek alphabet. It comes before Beta."))
        assertFalse(text, text.contains("tracking"))
        assertFalse(text, text.contains("[1]"))
        assertEquals("Alpha", ZimText.titleOf(ZimFixture.alphaHtml.toString(Charsets.UTF_8)))
        assertEquals("a & b — “c” é", ZimText.decodeEntities("a &amp; b &mdash; &ldquo;c&rdquo; &#233;"))
    }
}

internal object ZimReaderTestSupport {
    fun cmp(a: String, b: String): Int {
        val x = a.toByteArray(); val y = b.toByteArray()
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return x.size - y.size
    }
}
