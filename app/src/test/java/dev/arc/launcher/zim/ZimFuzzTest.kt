package dev.arc.launcher.zim

import dev.arc.launcher.data.zim.ZimReader
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * Corrupt copies of the fixture packs must fail cleanly: a read either works or ends in an [IOException]
 * ([dev.arc.launcher.data.zim.ZimFormatException] is one). Anything else (an index out of bounds, a negative array
 * size, an arithmetic error, running out of memory) is a bug in the reader's bounds checks.
 */
class ZimFuzzTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun exercise(file: File) {
        ZimReader.open(file, cacheBytes = 1L shl 20).use { z ->
            z.mimeTypes; z.title; z.uuidHex
            runCatching { z.mainPage() }.onFailure { if (it !is IOException) throw it }
            runCatching { z.searchTitles("A", 5) }.onFailure { if (it !is IOException) throw it }
            runCatching { z.find("C/Alpha") }.onFailure { if (it !is IOException) throw it }
            for (i in 0 until minOf(z.entryCount, 64)) {
                try {
                    val e = z.entryAt(i)
                    val r = z.resolve(e) ?: continue
                    if (!r.isRedirect) z.readBlob(r, 1 shl 20)
                } catch (e: IOException) {
                    // expected for a broken pack
                }
            }
        }
    }

    private fun fuzz(good: ByteArray, name: String, rounds: Int, flips: Int, seed: Int) {
        val rnd = Random(seed)
        repeat(rounds) { round ->
            val bytes = good.copyOf()
            val hits = ArrayList<Int>()
            repeat(flips) {
                val at = rnd.nextInt(bytes.size)
                bytes[at] = rnd.nextInt(256).toByte()
                hits += at
            }
            // Sometimes also cut the file short.
            val cut = if (rnd.nextInt(5) == 0) rnd.nextInt(bytes.size) else bytes.size
            val f = File(tmp.root, "$name-$round.zim").apply { writeBytes(bytes.copyOf(cut)) }
            try {
                exercise(f)
            } catch (e: IOException) {
                // expected
            } catch (e: Throwable) {
                fail("$name round $round (seed $seed, bytes $hits, cut $cut): ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                f.delete()
            }
        }
    }

    @Test fun mutatedNewLayoutPacksFailCleanly() {
        val good = ZimFixture.newLayout(File(tmp.root, "good-new.zim")).readBytes()
        fuzz(good, "new1", rounds = 150, flips = 1, seed = 11)
        fuzz(good, "new8", rounds = 100, flips = 8, seed = 12)
    }

    @Test fun mutatedExtendedAndOldLayoutPacksFailCleanly() {
        val ext = ZimFixture.newLayout(File(tmp.root, "good-ext.zim"), extended = true).readBytes()
        fuzz(ext, "ext", rounds = 100, flips = 2, seed = 21)
        val old = ZimFixture.oldLayout(File(tmp.root, "good-old.zim")).readBytes()
        fuzz(old, "old", rounds = 100, flips = 2, seed = 31)
    }
}
