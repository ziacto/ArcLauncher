package dev.arc.launcher.zim

import dev.arc.launcher.data.zim.ZstdInputStream
import io.airlift.compress.zstd.ZstdCompressor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * The in-house zstd decoder against frames written by the reference zstd CLI 1.6.0 (fixtures in resources/zim, made
 * with `zstd -1`, `-19 --check`, `--ultra -22`, `-3 --no-content-size` from a pipe, and `-5 -B4096`) and by
 * aircompressor's (Apache-2.0) Java compressor on assorted data.
 */
class ZstdInputStreamTest {
    private fun res(name: String): ByteArray = javaClass.classLoader!!.getResourceAsStream("zim/$name")!!.use { it.readBytes() }

    private fun decode(bytes: ByteArray, chunk: Int = 8192): ByteArray {
        val out = ByteArrayOutputStream()
        ZstdInputStream(ByteArrayInputStream(bytes)).use { z ->
            val buf = ByteArray(chunk)
            while (true) {
                val n = z.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun compress(data: ByteArray): ByteArray {
        val c = ZstdCompressor()
        val out = ByteArray(c.maxCompressedLength(data.size))
        val n = c.compress(data, 0, data.size, out, 0, out.size)
        return out.copyOf(n)
    }

    @Test fun referenceCliFrames() {
        val original = res("sample.bin")
        for (f in listOf("sample.l1.zst", "sample.l19.zst", "sample.l22.zst", "sample.stream.zst", "sample.b4k.zst")) {
            assertArrayEquals(f, original, decode(res(f)))
            assertArrayEquals("$f (1-byte reads)", original, decode(res(f), chunk = 1))
        }
    }

    @Test fun concatenatedAndSkippableFrames() {
        val a = "first frame ".repeat(50).toByteArray()
        val b = "second frame ".repeat(70).toByteArray()
        val skippable = byteArrayOf(0x50, 0x2A, 0x4D, 0x18, 3, 0, 0, 0, 9, 9, 9)
        val joined = compress(a) + skippable + compress(b)
        assertArrayEquals(a + b, decode(joined))
    }

    @Test fun javaCompressorRoundTrips() {
        val rnd = Random(7)
        val words = listOf("zim", "cluster", "article", "offline", "wikipedia", "redirect", "title", "the", "of", "and")
        val text = buildString { while (length < 700_000) append(words[rnd.nextInt(words.size)]).append(if (rnd.nextInt(9) == 0) ".\n" else " ") }.toByteArray()
        val cases = mapOf(
            "empty" to ByteArray(0),
            "one byte" to byteArrayOf(42),
            "zeros" to ByteArray(300_000),
            "random" to Random(1).nextBytes(200_000),
            "text" to text,
            "mixed" to text.copyOf(100_000) + Random(2).nextBytes(50_000) + ByteArray(70_000) { 'x'.code.toByte() } + text.copyOfRange(200_000, 400_000),
        )
        for ((name, data) in cases) assertArrayEquals(name, data, decode(compress(data)))
    }

    @Test fun skipThenRead() {
        val data = ByteArray(400_000) { (it * 31 % 251).toByte() }
        ZstdInputStream(ByteArrayInputStream(compress(data))).use { z ->
            assertEquals(300_123L, z.skip(300_123))
            val rest = z.readBytes()
            assertArrayEquals(data.copyOfRange(300_123, data.size), rest)
        }
    }

    @Test fun rejectsGarbage() {
        for (bad in listOf(byteArrayOf(1, 2, 3, 4, 5, 6), compress("hello hello hello hello".toByteArray()).let { it.copyOf(it.size - 3) })) {
            try {
                decode(bad)
                fail("expected an error")
            } catch (_: java.io.IOException) {
            }
        }
    }
}
