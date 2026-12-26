package dev.arc.launcher.data.zim

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * A streaming Zstandard decompressor, written independently from the public format specification
 * (RFC 8878, "Zstandard Compression and the application/zstd Media Type", sections 3 and 4).
 *
 * Why not a library: the obvious pure-Java decoder (io.airlift:aircompressor) calls
 * `sun.misc.Unsafe.copyMemory(Object, long, Object, long, long)`, which Android's Unsafe does not have (checked against
 * the android-36 sources), so it would crash on raw blocks; zstd-jni would add ~1.5 MB of native code. This decoder is
 * small, has no dependencies, and is checked in unit tests against frames written by the reference zstd CLI (levels
 * 1-22, small blocks, unknown content size) and by aircompressor's compressor.
 *
 * Supported: zstd frames (one or more, concatenated), skippable frames, raw/RLE/compressed blocks, raw/RLE/Huffman/
 * treeless literals (1 or 4 streams), predefined/RLE/FSE/repeat sequence tables, repeat offsets. Not supported:
 * dictionaries (ZIM never uses them). The optional content checksum is skipped, not verified.
 *
 * Memory: the output history grows only as far as the frame's window (or its content size) needs, and is capped at
 * [maxWindow].
 */
class ZstdInputStream(private val input: InputStream, private val maxWindow: Int = 32 shl 20) : InputStream() {

    private var hist = ByteArray(1 shl 16)
    private var histLen = 0
    private var readPos = 0
    /** Index in [hist] where the current frame's output starts (back-references may not cross it). */
    private var frameStart = 0

    private var inFrame = false
    private var lastBlock = false
    private var window = 0
    private var hasChecksum = false
    private val rep = IntArray(3)
    private var huf: Huffman? = null
    private var llPrev: Fse? = null
    private var ofPrev: Fse? = null
    private var mlPrev: Fse? = null

    private val block = ByteArray(BLOCK_MAX + 8)
    private val lit = ByteArray(BLOCK_MAX + 8)
    private var litLen = 0
    private var finished = false
    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (readPos == histLen) if (!nextBlock()) return -1
        val n = minOf(len, histLen - readPos)
        System.arraycopy(hist, readPos, b, off, n)
        readPos += n
        return n
    }

    override fun skip(n: Long): Long {
        var left = n
        while (left > 0) {
            if (readPos == histLen && !nextBlock()) break
            val k = minOf(left, (histLen - readPos).toLong()).toInt()
            readPos += k
            left -= k
        }
        return n - left
    }

    override fun available(): Int = histLen - readPos

    override fun close() = input.close()

    // ------------------------------------------------------------------------------------------------ frames

    /** Decodes the next block into [hist]; false at the end of the input. */
    private fun nextBlock(): Boolean {
        if (finished) return false
        if (inFrame && lastBlock) {
            if (hasChecksum) readFully(block, 0, 4)
            inFrame = false
        }
        if (!inFrame && !startFrame()) {
            finished = true
            return false
        }
        makeRoom()
        readFully(block, 0, 3)
        val h = u8(block, 0) or (u8(block, 1) shl 8) or (u8(block, 2) shl 16)
        lastBlock = h and 1 != 0
        val type = (h ushr 1) and 3
        val size = h ushr 3
        when (type) {
            0 -> {
                if (size > BLOCK_MAX) throw ZimFormatException("zstd: raw block too large")
                readFully(hist, histLen, size)
                histLen += size
            }
            1 -> {
                if (size > BLOCK_MAX) throw ZimFormatException("zstd: RLE block too large")
                readFully(block, 0, 1)
                java.util.Arrays.fill(hist, histLen, histLen + size, block[0])
                histLen += size
            }
            2 -> {
                if (size > BLOCK_MAX) throw ZimFormatException("zstd: compressed block too large")
                readFully(block, 0, size)
                decodeCompressed(block, size)
            }
            else -> throw ZimFormatException("zstd: reserved block type")
        }
        return true
    }

    private fun startFrame(): Boolean {
        while (true) {
            val first = input.read()
            if (first < 0) return false
            block[0] = first.toByte()
            readFully(block, 1, 3)
            val magic = le32(block, 0)
            if (magic in 0x184D2A50..0x184D2A5F) {
                readFully(block, 0, 4)
                skipFully(le32(block, 0).toLong() and 0xFFFFFFFFL)
                continue
            }
            if (magic != 0xFD2FB528.toInt()) throw ZimFormatException("zstd: bad magic")
            readFully(block, 0, 1)
            val fhd = u8(block, 0)
            val fcsFlag = fhd ushr 6
            val single = fhd and 0x20 != 0
            if (fhd and 0x08 != 0) throw ZimFormatException("zstd: reserved bit set")
            hasChecksum = fhd and 0x04 != 0
            val didSize = intArrayOf(0, 1, 2, 4)[fhd and 3]
            val fcsSize = when (fcsFlag) { 0 -> if (single) 1 else 0; 1 -> 2; 2 -> 4; else -> 8 }
            var win = 0L
            if (!single) {
                readFully(block, 0, 1)
                val wd = u8(block, 0)
                val log = 10 + (wd ushr 3)
                if (log > 31) throw ZimFormatException("zstd: window too large")
                val base = 1L shl log
                win = base + (base / 8) * (wd and 7)
            }
            if (didSize > 0) {
                readFully(block, 0, didSize)
                var did = 0L
                for (i in 0 until didSize) did = did or (u8(block, i).toLong() shl (8 * i))
                if (did != 0L) throw ZimFormatException("zstd: dictionaries are not supported")
            }
            if (fcsSize > 0) {
                readFully(block, 0, fcsSize)
                var fcs = 0L
                for (i in 0 until fcsSize) fcs = fcs or (u8(block, i).toLong() shl (8 * i))
                if (fcsSize == 2) fcs += 256
                if (single) win = fcs
            }
            if (win > maxWindow || win < 0) throw ZimFormatException("zstd: window of $win bytes is too large")
            window = win.toInt()
            // A new frame can't refer back into the previous one: drop the consumed history.
            System.arraycopy(hist, readPos, hist, 0, histLen - readPos)
            histLen -= readPos
            readPos = 0
            frameStart = histLen
            rep[0] = 1; rep[1] = 4; rep[2] = 8
            huf = null; llPrev = null; ofPrev = null; mlPrev = null
            inFrame = true
            lastBlock = false
            return true
        }
    }

    /**
     * Ensures [hist] can take one more block. Called only when everything decoded so far has been read, so it may
     * drop all but the last [window] bytes of the current frame (the furthest a match can reach back).
     */
    private fun makeRoom() {
        if (histLen + BLOCK_MAX <= hist.size) return
        val keepFrom = maxOf(frameStart, histLen - window)
        if (keepFrom > 0) {
            System.arraycopy(hist, keepFrom, hist, 0, histLen - keepFrom)
            histLen -= keepFrom
            readPos -= keepFrom
            frameStart = maxOf(0, frameStart - keepFrom)
        }
        if (histLen + BLOCK_MAX > hist.size) {
            hist = hist.copyOf(maxOf(histLen + BLOCK_MAX, minOf(hist.size * 2L, window.toLong() + 2L * BLOCK_MAX).toInt()))
        }
    }

    // ------------------------------------------------------------------------------------------------ blocks

    private fun decodeCompressed(src: ByteArray, end: Int) {
        var p = decodeLiterals(src, 0, end)
        if (p >= end) throw ZimFormatException("zstd: truncated block")
        val b0 = u8(src, p)
        val nbSeq: Int
        when {
            b0 == 0 -> {
                copyOut(lit, 0, litLen)
                return
            }
            b0 < 128 -> { nbSeq = b0; p += 1 }
            b0 < 255 -> { nbSeq = ((b0 - 128) shl 8) + u8(src, p + 1); p += 2 }
            else -> { nbSeq = u8(src, p + 1) + (u8(src, p + 2) shl 8) + 0x7F00; p += 3 }
        }
        val modes = u8(src, p++)
        if (modes and 3 != 0) throw ZimFormatException("zstd: reserved sequence mode bits")
        val r1 = table((modes ushr 6) and 3, src, p, end, LL_MAX_SYMBOL, 9, PREDEF_LL, llPrev)
        val ll = r1.first
        val r2 = table((modes ushr 4) and 3, src, r1.second, end, OF_MAX_SYMBOL, 8, PREDEF_OF, ofPrev)
        val of = r2.first
        val r3 = table((modes ushr 2) and 3, src, r2.second, end, ML_MAX_SYMBOL, 9, PREDEF_ML, mlPrev)
        val ml = r3.first
        p = r3.second
        if (p >= end) throw ZimFormatException("zstd: missing sequence bitstream")
        llPrev = ll; ofPrev = of; mlPrev = ml

        val br = BackBits(src, p, end)
        var llState = br.read(ll.log)
        var ofState = br.read(of.log)
        var mlState = br.read(ml.log)
        var litPos = 0
        val blockStart = histLen
        for (i in 0 until nbSeq) {
            val llCode = ll.sym[llState]
            val ofCode = of.sym[ofState]
            val mlCode = ml.sym[mlState]
            if (ofCode > 31 || llCode > LL_MAX_SYMBOL || mlCode > ML_MAX_SYMBOL) throw ZimFormatException("zstd: bad code")
            val ofValue = (1L shl ofCode) + br.read(ofCode)
            val matchLen = ML_BASE[mlCode] + br.read(ML_BITS[mlCode])
            val litCount = LL_BASE[llCode] + br.read(LL_BITS[llCode])

            val offset: Long
            if (ofValue > 3) {
                offset = ofValue - 3
                rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = offset.toInt()
            } else {
                when ((ofValue + if (litCount == 0) 1 else 0).toInt()) {
                    1 -> offset = rep[0].toLong()
                    2 -> { offset = rep[1].toLong(); rep[1] = rep[0]; rep[0] = offset.toInt() }
                    3 -> { offset = rep[2].toLong(); rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = offset.toInt() }
                    else -> { offset = rep[0] - 1L; rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = offset.toInt() }
                }
            }

            if (litPos + litCount > litLen) throw ZimFormatException("zstd: literals overrun")
            if (histLen - blockStart + litCount + matchLen > BLOCK_MAX) throw ZimFormatException("zstd: block too large")
            System.arraycopy(lit, litPos, hist, histLen, litCount)
            histLen += litCount
            litPos += litCount
            if (offset <= 0 || offset > histLen - frameStart) throw ZimFormatException("zstd: bad match offset")
            val from = histLen - offset.toInt()
            if (offset >= matchLen) {
                System.arraycopy(hist, from, hist, histLen, matchLen)
            } else {
                for (k in 0 until matchLen) hist[histLen + k] = hist[from + k]
            }
            histLen += matchLen

            if (i != nbSeq - 1) {
                llState = ll.base[llState] + br.read(ll.bits[llState])
                mlState = ml.base[mlState] + br.read(ml.bits[mlState])
                ofState = of.base[ofState] + br.read(of.bits[ofState])
            }
        }
        val rest = litLen - litPos
        if (histLen - blockStart + rest > BLOCK_MAX) throw ZimFormatException("zstd: block too large")
        copyOut(lit, litPos, rest)
    }

    private fun copyOut(src: ByteArray, from: Int, n: Int) {
        System.arraycopy(src, from, hist, histLen, n)
        histLen += n
    }

    /** Sequence table for one symbol type: (table, next position in the block). */
    private fun table(mode: Int, src: ByteArray, p: Int, end: Int, maxSym: Int, maxLog: Int, predef: Fse, prev: Fse?): Pair<Fse, Int> =
        when (mode) {
            0 -> predef to p
            1 -> {
                if (p >= end) throw ZimFormatException("zstd: truncated RLE table")
                Fse.rle(u8(src, p)) to p + 1
            }
            2 -> Fse.read(src, p, end, maxSym, maxLog)
            else -> (prev ?: throw ZimFormatException("zstd: repeat table without a previous one")) to p
        }

    // ------------------------------------------------------------------------------------------------ literals

    private fun decodeLiterals(src: ByteArray, start: Int, end: Int): Int {
        val b0 = u8(src, start)
        val type = b0 and 3
        val sf = (b0 ushr 2) and 3
        if (type < 2) {
            val size: Int
            val hl: Int
            when {
                sf and 1 == 0 -> { size = b0 ushr 3; hl = 1 }
                sf == 1 -> { size = (b0 ushr 4) + (u8(src, start + 1) shl 4); hl = 2 }
                else -> { size = (b0 ushr 4) + (u8(src, start + 1) shl 4) + (u8(src, start + 2) shl 12); hl = 3 }
            }
            if (size > BLOCK_MAX) throw ZimFormatException("zstd: too many literals")
            litLen = size
            val p = start + hl
            return if (type == 0) {
                if (p + size > end) throw ZimFormatException("zstd: truncated literals")
                System.arraycopy(src, p, lit, 0, size)
                p + size
            } else {
                if (p >= end) throw ZimFormatException("zstd: truncated literals")
                java.util.Arrays.fill(lit, 0, size, src[p])
                p + 1
            }
        }
        val regen: Int
        val comp: Int
        val hl: Int
        val streams: Int
        when (sf) {
            0, 1 -> {
                val v = b0 or (u8(src, start + 1) shl 8) or (u8(src, start + 2) shl 16)
                regen = (v ushr 4) and 0x3FF; comp = (v ushr 14) and 0x3FF; hl = 3; streams = if (sf == 0) 1 else 4
            }
            2 -> {
                val v = le32(src, start).toLong() and 0xFFFFFFFFL
                regen = ((v ushr 4) and 0x3FFF).toInt(); comp = ((v ushr 18) and 0x3FFF).toInt(); hl = 4; streams = 4
            }
            else -> {
                val v = (le32(src, start).toLong() and 0xFFFFFFFFL) or (u8(src, start + 4).toLong() shl 32)
                regen = ((v ushr 4) and 0x3FFFF).toInt(); comp = ((v ushr 22) and 0x3FFFF).toInt(); hl = 5; streams = 4
            }
        }
        if (regen > BLOCK_MAX) throw ZimFormatException("zstd: too many literals")
        var p = start + hl
        val litEnd = p + comp
        if (litEnd > end) throw ZimFormatException("zstd: truncated literals")
        if (type == 2) {
            val r = Huffman.read(src, p, litEnd)
            huf = r.first
            p = r.second
        }
        val h = huf ?: throw ZimFormatException("zstd: treeless literals without a table")
        litLen = regen
        if (streams == 1) {
            h.decode(src, p, litEnd, lit, 0, regen)
        } else {
            if (p + 6 > litEnd) throw ZimFormatException("zstd: truncated jump table")
            val s1 = u16(src, p); val s2 = u16(src, p + 2); val s3 = u16(src, p + 4)
            val a = p + 6
            val b = a + s1; val c = b + s2; val d = c + s3
            if (d >= litEnd) throw ZimFormatException("zstd: bad jump table")
            val seg = (regen + 3) / 4
            if (3 * seg > regen) throw ZimFormatException("zstd: bad literal size")
            h.decode(src, a, b, lit, 0, seg)
            h.decode(src, b, c, lit, seg, seg)
            h.decode(src, c, d, lit, 2 * seg, seg)
            h.decode(src, d, litEnd, lit, 3 * seg, regen - 3 * seg)
        }
        return litEnd
    }

    // ------------------------------------------------------------------------------------------------ io

    private fun readFully(b: ByteArray, off: Int, len: Int) {
        var n = 0
        while (n < len) {
            val r = input.read(b, off + n, len - n)
            if (r < 0) throw EOFException("zstd: unexpected end of data")
            n += r
        }
    }

    private fun skipFully(len: Long) {
        var left = len
        while (left > 0) {
            val s = input.skip(left)
            if (s > 0) { left -= s; continue }
            if (input.read() < 0) throw EOFException("zstd: unexpected end of data")
            left--
        }
    }

    // ------------------------------------------------------------------------------------------------ entropy

    /** Canonical Huffman decoding table for literals (RFC 8878 §4.2). */
    internal class Huffman(private val maxBits: Int, private val sym: ByteArray, private val nb: ByteArray) {
        fun decode(src: ByteArray, start: Int, end: Int, out: ByteArray, off: Int, count: Int) {
            if (count == 0) return
            val br = BackBits(src, start, end)
            for (i in 0 until count) {
                val idx = br.peek(maxBits)
                out[off + i] = sym[idx]
                br.skip(nb[idx].toInt())
            }
        }

        companion object {
            fun read(src: ByteArray, start: Int, end: Int): Pair<Huffman, Int> {
                if (start >= end) throw ZimFormatException("zstd: missing Huffman table")
                val hb = u8(src, start)
                var p = start + 1
                val w = IntArray(256)
                var n: Int
                if (hb < 128) {
                    val stop = p + hb
                    if (stop > end) throw ZimFormatException("zstd: truncated Huffman weights")
                    val (fse, used) = Fse.read(src, p, stop, 12, 6)
                    val br = BackBits(src, used, stop)
                    var s1 = br.read(fse.log)
                    var s2 = br.read(fse.log)
                    n = 0
                    // At most 255 weights (the last symbol's is implied), checked before every write, including the
                    // two final ones on the break paths: w has 256 slots and w[n] is written after the loop.
                    while (true) {
                        if (n >= 255) throw ZimFormatException("zstd: too many Huffman weights")
                        w[n++] = fse.sym[s1]
                        s1 = fse.base[s1] + br.read(fse.bits[s1])
                        if (br.overflowed) {
                            if (n >= 255) throw ZimFormatException("zstd: too many Huffman weights")
                            w[n++] = fse.sym[s2]; break
                        }
                        if (n >= 255) throw ZimFormatException("zstd: too many Huffman weights")
                        w[n++] = fse.sym[s2]
                        s2 = fse.base[s2] + br.read(fse.bits[s2])
                        if (br.overflowed) {
                            if (n >= 255) throw ZimFormatException("zstd: too many Huffman weights")
                            w[n++] = fse.sym[s1]; break
                        }
                    }
                    p = stop
                } else {
                    n = hb - 127
                    val bytes = (n + 1) / 2
                    if (p + bytes > end) throw ZimFormatException("zstd: truncated Huffman weights")
                    for (i in 0 until n) {
                        val v = u8(src, p + i / 2)
                        w[i] = if (i % 2 == 0) v ushr 4 else v and 15
                    }
                    p += bytes
                }
                var sum = 0
                for (i in 0 until n) {
                    if (w[i] > 12) throw ZimFormatException("zstd: bad Huffman weight")
                    if (w[i] > 0) sum += 1 shl (w[i] - 1)
                }
                if (sum == 0) throw ZimFormatException("zstd: empty Huffman table")
                val maxBits = highBit(sum) + 1
                if (maxBits > 11) throw ZimFormatException("zstd: Huffman table too deep")
                val rest = (1 shl maxBits) - sum
                if (rest and (rest - 1) != 0) throw ZimFormatException("zstd: bad Huffman weights")
                w[n] = highBit(rest) + 1
                val symbols = n + 1
                val rankCount = IntArray(maxBits + 2)
                for (s in 0 until symbols) rankCount[w[s]]++
                val rankStart = IntArray(maxBits + 2)
                var next = 0
                for (wt in 1..maxBits) { rankStart[wt] = next; next += rankCount[wt] shl (wt - 1) }
                val size = 1 shl maxBits
                val sym = ByteArray(size)
                val nb = ByteArray(size)
                for (s in 0 until symbols) {
                    val wt = w[s]
                    if (wt == 0) continue
                    val len = 1 shl (wt - 1)
                    val at = rankStart[wt]
                    for (k in at until at + len) { sym[k] = s.toByte(); nb[k] = (maxBits + 1 - wt).toByte() }
                    rankStart[wt] = at + len
                }
                return Huffman(maxBits, sym, nb) to p
            }
        }
    }

    /** A finite state entropy decoding table (RFC 8878 §4.1). */
    internal class Fse(val log: Int, val sym: IntArray, val bits: IntArray, val base: IntArray) {
        companion object {
            fun rle(symbol: Int) = Fse(0, intArrayOf(symbol), intArrayOf(0), intArrayOf(0))

            /** Reads a table description at [start]; returns the table and the position after it. */
            fun read(src: ByteArray, start: Int, end: Int, maxSym: Int, maxLog: Int): Pair<Fse, Int> {
                var bit = 0L
                fun peek(n: Int): Int {
                    var v = 0L
                    val byte = start + (bit ushr 3).toInt()
                    val need = ((bit and 7).toInt() + n + 7) ushr 3
                    for (i in 0 until need) {
                        val at = byte + i
                        if (at < end) v = v or ((src[at].toLong() and 0xFF) shl (8 * i))
                    }
                    return ((v ushr (bit and 7).toInt()) and ((1L shl n) - 1)).toInt()
                }
                val log = peek(4) + 5
                bit += 4
                if (log > maxLog) throw ZimFormatException("zstd: FSE accuracy too high")
                var remaining = (1 shl log) + 1
                var threshold = 1 shl log
                var nbBits = log + 1
                val norm = IntArray(maxSym + 2)
                var s = 0
                while (remaining > 1 && s <= maxSym) {
                    val max = (2 * threshold - 1) - remaining
                    val low = peek(nbBits - 1)
                    var count: Int
                    if (low < max) {
                        count = low
                        bit += nbBits - 1
                    } else {
                        count = peek(nbBits)
                        if (count >= threshold) count -= max
                        bit += nbBits
                    }
                    val prob = count - 1
                    remaining -= if (prob < 0) -prob else prob
                    norm[s++] = prob
                    if (prob == 0) {
                        while (true) {
                            val r = peek(2)
                            bit += 2
                            repeat(r) { if (s > maxSym) throw ZimFormatException("zstd: FSE zero run too long"); norm[s++] = 0 }
                            if (r != 3) break
                        }
                    }
                    while (remaining < threshold) { nbBits--; threshold = threshold shr 1 }
                    if (start + (bit ushr 3) > end) throw ZimFormatException("zstd: truncated FSE table")
                }
                if (remaining != 1) throw ZimFormatException("zstd: bad FSE table")
                return build(norm, s, log) to start + ((bit + 7) ushr 3).toInt()
            }

            fun build(norm: IntArray, symbols: Int, log: Int): Fse {
                val size = 1 shl log
                val sym = IntArray(size)
                val next = IntArray(symbols)
                var high = size - 1
                for (s in 0 until symbols) {
                    if (norm[s] == -1) { sym[high--] = s; next[s] = 1 } else next[s] = norm[s]
                }
                val step = (size ushr 1) + (size ushr 3) + 3
                val mask = size - 1
                var pos = 0
                for (s in 0 until symbols) {
                    for (i in 0 until norm[s]) {
                        sym[pos] = s
                        do { pos = (pos + step) and mask } while (pos > high)
                    }
                }
                if (pos != 0) throw ZimFormatException("zstd: bad FSE distribution")
                val bits = IntArray(size)
                val base = IntArray(size)
                for (u in 0 until size) {
                    val s = sym[u]
                    val ns = next[s]++
                    val nb = log - highBit(ns)
                    bits[u] = nb
                    base[u] = (ns shl nb) - size
                }
                return Fse(log, sym, bits, base)
            }
        }
    }

    /** A bitstream read backwards from its end, as zstd writes its entropy-coded streams. */
    internal class BackBits(private val buf: ByteArray, private val start: Int, end: Int) {
        /** Bits not yet read, counted from [start]; negative once the stream is over-read. */
        private var pos: Long

        init {
            if (end <= start) throw ZimFormatException("zstd: empty bitstream")
            val last = buf[end - 1].toInt() and 0xFF
            if (last == 0) throw ZimFormatException("zstd: bitstream without end mark")
            pos = (end - 1 - start) * 8L + highBit(last)
        }

        val overflowed: Boolean get() = pos < 0

        fun read(n: Int): Int {
            if (n == 0) return 0
            pos -= n
            return extract(pos, n)
        }

        fun peek(n: Int): Int = extract(pos - n, n)

        fun skip(n: Int) { pos -= n }

        private fun extract(at: Long, n: Int): Int {
            if (at < 0) {
                val k = (-at).toInt()
                if (k >= n) return 0
                return extract(0, n - k) shl k
            }
            val byte = start + (at ushr 3).toInt()
            val off = (at and 7).toInt()
            val need = (off + n + 7) ushr 3
            var v = 0L
            for (i in 0 until need) v = v or ((buf[byte + i].toLong() and 0xFF) shl (8 * i))
            return ((v ushr off) and ((1L shl n) - 1)).toInt()
        }
    }

    companion object {
        const val BLOCK_MAX = 128 * 1024
        private const val LL_MAX_SYMBOL = 35
        private const val ML_MAX_SYMBOL = 52
        private const val OF_MAX_SYMBOL = 31

        private val LL_BASE = intArrayOf(
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
            16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536,
        )
        private val LL_BITS = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
        )
        private val ML_BASE = IntArray(53).also { b ->
            for (i in 0..31) b[i] = i + 3
            intArrayOf(35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051, 4099, 8195, 16387, 32771, 65539)
                .copyInto(b, 32)
        }
        private val ML_BITS = IntArray(53).also { b ->
            intArrayOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16).copyInto(b, 32)
        }

        private val PREDEF_LL = Fse.build(
            intArrayOf(4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1),
            36, 6,
        )
        private val PREDEF_ML = Fse.build(
            intArrayOf(
                1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
                1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1,
            ),
            53, 6,
        )
        private val PREDEF_OF = Fse.build(
            intArrayOf(1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1),
            29, 5,
        )

        private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
        private fun le32(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16) or (u8(b, i + 3) shl 24)
        private fun highBit(v: Int) = 31 - Integer.numberOfLeadingZeros(v)
    }
}

/** A ZIM file (or a compressed stream inside it) that doesn't follow the format. */
class ZimFormatException(message: String) : IOException(message)
