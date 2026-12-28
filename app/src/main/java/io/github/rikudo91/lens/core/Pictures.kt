package io.github.rikudo91.lens.core

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import java.util.zip.ZipFile

/** Plain ARGB picture, reduced to the asked size when larger. */
class Pixels(val w: Int, val h: Int, val argb: IntArray, val fullW: Int, val fullH: Int)

private const val MAX_SIDE = 3000
private fun stepFor(w: Int, h: Int, max: Int) = maxOf(1, (maxOf(w, h) + max - 1) / max)

private fun unpackBits(src: ByteArray, n: Int, dst: ByteArray) {
    var i = 0; var o = 0
    while (i < n && o < dst.size) {
        val c = src[i++].toInt()
        if (c >= 0) { val k = minOf(c + 1, dst.size - o, n - i); System.arraycopy(src, i, dst, o, k); i += c + 1; o += k }
        else if (c != -128 && i < n) { val v = src[i++]; repeat(minOf(1 - c, dst.size - o)) { dst[o++] = v } }
    }
}

/** Reads the flattened picture that Photoshop and most drawing apps save inside a PSD/PSB. */
object Psd {
    fun read(f: File, max: Int = MAX_SIDE): Pixels = DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { d ->
        fun skip(n: Long) { var left = n; while (left > 0) { val k = d.skip(left); if (k <= 0) { d.readByte(); left-- } else left -= k } }
        require(d.readInt() == 0x38425053) { "Not a PSD" }
        val big = d.readUnsignedShort() == 2
        skip(6)
        val ch = d.readUnsignedShort(); val h = d.readInt(); val w = d.readInt()
        val depth = d.readUnsignedShort(); val mode = d.readUnsignedShort()
        require(depth == 8 || depth == 16) { "$depth-bit PSD" }
        require(w in 1..300000 && h in 1..300000)
        val pal = ByteArray(d.readInt()); d.readFully(pal)
        skip(d.readInt().toLong() and 0xffffffffL)
        val layLen = if (big) d.readLong() else d.readInt().toLong() and 0xffffffffL
        var transparent = false
        if (layLen > 0) {
            val head = if (big) 8L else 4L
            val info = if (big) d.readLong() else d.readInt().toLong() and 0xffffffffL
            if (info >= 2) { transparent = d.readShort() < 0; skip(layLen - head - 2) } else skip(layLen - head)
        }
        val color = when (mode) { 3, 9 -> 3; 4 -> 4; 1, 2, 8 -> 1; else -> throw IllegalArgumentException("PSD colour mode $mode") }
        require(mode != 9) { "Lab PSD" }
        val use = if (transparent && ch > color) color + 1 else color
        require(ch >= color)
        val rle = when (d.readUnsignedShort()) { 0 -> false; 1 -> true; else -> throw IllegalArgumentException("PSD compression") }
        val counts = if (rle) IntArray(h * ch) { if (big) d.readInt() else d.readUnsignedShort() } else null
        val step = stepFor(w, h, max); val ow = (w + step - 1) / step; val oh = (h + step - 1) / step
        val bps = depth / 8
        val row = ByteArray(w * bps); var packed = ByteArray(0)
        val planes = Array(use) { ByteArray(ow * oh) }
        for (c in 0 until use) for (y in 0 until h) {
            if (counts != null) {
                val n = counts[c * h + y]
                if (y % step != 0) { skip(n.toLong()); continue }
                if (packed.size < n) packed = ByteArray(n)
                d.readFully(packed, 0, n); unpackBits(packed, n, row)
            } else if (y % step != 0) { skip(row.size.toLong()); continue } else d.readFully(row)
            val o = y / step * ow
            for (x in 0 until ow) planes[c][o + x] = row[x * step * bps]
        }
        val a = if (use > color) planes[color] else null
        val out = IntArray(ow * oh) { i ->
            fun p(c: Int) = planes[c][i].toInt() and 0xff
            val rgb = when {
                mode == 2 -> { val v = p(0); (pal[v].toInt() and 0xff shl 16) or (pal[256 + v].toInt() and 0xff shl 8) or (pal[512 + v].toInt() and 0xff) }
                color == 1 -> p(0) * 0x010101
                color == 3 -> (p(0) shl 16) or (p(1) shl 8) or p(2)
                else -> { val k = p(3); (p(0) * k / 255 shl 16) or (p(1) * k / 255 shl 8) or (p(2) * k / 255) } // stored inverted
            }
            ((a?.get(i)?.toInt() ?: 255) and 0xff shl 24) or rgb
        }
        Pixels(ow, oh, out, w, h)
    }
}

/** Baseline TIFF: strips or tiles; none, LZW, Deflate or PackBits; 1, 8 and 16 bits. */
object Tiff {
    fun read(f: File, max: Int = MAX_SIDE): Pixels = RandomAccessFile(f, "r").use { raf ->
        val b = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(raf.length(), Int.MAX_VALUE.toLong()))
        b.order(if (b.get(0).toInt() == 'I'.code) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        val ifd = b.getInt(4); val tags = HashMap<Int, IntArray>()
        for (e in 0 until (b.getShort(ifd).toInt() and 0xffff)) {
            val p = ifd + 2 + e * 12
            val type = b.getShort(p + 2).toInt(); val n = b.getInt(p + 4)
            val size = when (type) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9 -> 4; else -> continue }
            if (n < 0 || n > 10_000_000) continue
            val at = if (n * size <= 4) p + 8 else b.getInt(p + 8)
            if (at < 0 || at.toLong() + n.toLong() * size > b.capacity()) continue
            tags[b.getShort(p).toInt() and 0xffff] = IntArray(n) {
                when (size) { 1 -> b.get(at + it).toInt() and 0xff; 2 -> b.getShort(at + it * 2).toInt() and 0xffff; else -> b.getInt(at + it * 4) }
            }
        }
        fun t(id: Int, def: Int) = tags[id]?.firstOrNull() ?: def
        val w = t(256, 0); val h = t(257, 0); val bits = t(258, 1); val comp = t(259, 1); val photo = t(262, 1)
        val spp = t(277, 1); val pred = t(317, 1)
        require(w > 0 && h > 0 && (bits == 1 || bits == 8 || bits == 16) && (spp == 1 || t(284, 1) == 1)) { "TIFF layout" }
        require(photo in 0..3 || photo == 5) { "TIFF colour" }
        val pal = tags[320]
        val tiled = tags[322] != null
        val tw = if (tiled) t(322, w) else w
        val th = if (tiled) t(323, h) else minOf(t(278, h).let { if (it <= 0) h else it }, h)
        val offs = tags[if (tiled) 324 else 273]!!; val lens = tags[if (tiled) 325 else 279]!!
        val across = (w + tw - 1) / tw; val stride = (tw * spp * bits + 7) / 8
        val step = stepFor(w, h, max); val ow = (w + step - 1) / step; val oh = (h + step - 1) / step
        val out = IntArray(ow * oh)
        for (k in offs.indices) {
            val x0 = k % across * tw; val y0 = k / across * th
            val rows = if (tiled) th else minOf(th, h - y0)
            if (rows <= 0) break
            val src = ByteArray(lens[k]); val v = b.duplicate(); v.position(offs[k]); v.get(src)
            val dst = ByteArray(stride * rows)
            when (comp) {
                1 -> System.arraycopy(src, 0, dst, 0, minOf(src.size, dst.size))
                5 -> lzw(src, dst)
                8, 32946 -> Inflater().run { setInput(src); var o = 0; while (o < dst.size) { val n = inflate(dst, o, dst.size - o); if (n <= 0) break; o += n }; end() }
                32773 -> unpackBits(src, src.size, dst)
                else -> throw IllegalArgumentException("TIFF compression $comp")
            }
            val little = b.order() == ByteOrder.LITTLE_ENDIAN
            if (pred == 2 && bits >= 8) for (y in 0 until rows) {
                val o = y * stride
                if (bits == 8) for (i in spp until stride) dst[o + i] = (dst[o + i] + dst[o + i - spp]).toByte()
                else {
                    val r = ByteBuffer.wrap(dst).order(b.order())
                    for (i in spp until tw * spp) r.putShort(o + i * 2, (r.getShort(o + i * 2) + r.getShort(o + (i - spp) * 2)).toShort())
                }
            }
            fun s(y: Int, x: Int, c: Int): Int {
                val i = x * spp + c
                return when (bits) {
                    1 -> if (dst[y * stride + i / 8].toInt() shr (7 - i % 8) and 1 == 1) 255 else 0
                    8 -> dst[y * stride + i].toInt() and 0xff
                    else -> dst[y * stride + i * 2 + (if (little) 1 else 0)].toInt() and 0xff
                }
            }
            for (y in 0 until rows) {
                val fy = y0 + y
                if (fy >= h || fy % step != 0) continue
                var x = (step - x0 % step) % step
                while (x < tw && x0 + x < w) {
                    val rgb = when (photo) {
                        0 -> (255 - s(y, x, 0)) * 0x010101
                        1 -> s(y, x, 0) * 0x010101
                        3 -> { val n = 1 shl bits; val p = if (bits == 1) s(y, x, 0) and 1 else s(y, x, 0); (pal!![p] shr 8 shl 16) or (pal[n + p] shr 8 shl 8) or (pal[2 * n + p] shr 8) }
                        5 -> { val i = 255 - s(y, x, 3); ((255 - s(y, x, 0)) * i / 255 shl 16) or ((255 - s(y, x, 1)) * i / 255 shl 8) or ((255 - s(y, x, 2)) * i / 255) }
                        else -> (s(y, x, 0) shl 16) or (s(y, x, 1) shl 8) or s(y, x, 2)
                    }
                    val alpha = if (photo == 2 && spp == 4) s(y, x, 3) else 255
                    out[fy / step * ow + (x0 + x) / step] = (alpha shl 24) or rgb
                    x += step
                }
            }
        }
        Pixels(ow, oh, out, w, h)
    }

    private fun lzw(src: ByteArray, dst: ByteArray) {
        val prefix = IntArray(4097); val suffix = ByteArray(4097); val len = IntArray(4097)
        for (i in 0..255) { suffix[i] = i.toByte(); len[i] = 1; prefix[i] = -1 }
        var next = 258; var width = 9; var prev = -1; var bit = 0; var o = 0
        fun first(c: Int): Byte { var k = c; while (prefix[k] >= 0) k = prefix[k]; return suffix[k] }
        while (bit + width <= src.size * 8 && o < dst.size) {
            var code = 0
            for (i in 0 until width) { code = (code shl 1) or (src[bit shr 3].toInt() shr (7 - (bit and 7)) and 1); bit++ }
            if (code == 257) break
            if (code == 256) { next = 258; width = 9; prev = -1; continue }
            if (prev >= 0 && next < 4097) {
                suffix[next] = if (code < next) first(code) else first(prev)
                prefix[next] = prev; len[next] = len[prev] + 1; next++
            }
            var k = code; var p = o + len[code] - 1
            while (k >= 0) { if (p < dst.size) dst[p] = suffix[k]; p--; k = prefix[k] }
            o += len[code]; prev = code
            width = when { next >= 2047 -> 12; next >= 1023 -> 11; next >= 511 -> 10; else -> 9 }
        }
    }
}

/** Many design files carry a ready-made PNG or JPEG preview. */
object Embedded {
    private val image = Regex(".*\\.(png|jpe?g|webp|bmp)$", RegexOption.IGNORE_CASE)
    private val hint = Regex("merged|preview|thumb|quicklook|cover", RegexOption.IGNORE_CASE)

    fun find(f: File): ByteArray? = runCatching {
        val zip = f.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        if (zip) fromZip(f) else scan(f)
    }.getOrNull()

    private fun fromZip(f: File): ByteArray? = ZipFile(f).use { z ->
        val best = z.entries().asSequence().filter { image.matches(it.name) && hint.containsMatchIn(it.name) }.maxByOrNull { it.size } ?: return null
        z.getInputStream(best).readBytes()
    }

    private fun scan(f: File): ByteArray? = RandomAccessFile(f, "r").use { raf ->
        val b = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(raf.length(), 200L shl 20))
        var at = -1; var size = 0; var i = 0; val n = b.capacity()
        val block = ByteArray(1 shl 16)
        while (i < n - 8) {
            // Look for the first byte in bulk; single reads from a mapped file are slow.
            val got = minOf(block.size, n - i)
            val v = b.duplicate(); v.position(i); v.get(block, 0, got)
            var j = 0; var jump = -1
            while (j < got) {
                val c = block[j].toInt() and 0xff
                if (c == 0x89 || c == 0xff) {
                    val p = i + j
                    val end = if (c == 0x89) png(b, p) else jpeg(b, p)
                    if (end > 0) { if (end - p > size) { at = p; size = end - p }; jump = end; break }
                }
                j++
            }
            i = if (jump > 0) jump else i + got
        }
        if (at < 0 || size < 200) null else ByteArray(size).also { val v = b.duplicate(); v.position(at); v.get(it) }
    }

    private fun png(b: ByteBuffer, p: Int): Int {
        if (p + 8 > b.capacity() || b.getInt(p) != 0x89504E47.toInt() || b.getInt(p + 4) != 0x0D0A1A0A) return -1
        var o = p + 8
        while (o + 12 <= b.capacity()) {
            val len = b.getInt(o); val type = b.getInt(o + 4)
            if (len < 0 || len > b.capacity() - o - 12) return -1
            o += len + 12
            if (type == 0x49454E44) return o
        }
        return -1
    }

    private fun jpeg(b: ByteBuffer, p: Int): Int {
        val n = b.capacity(); fun u(i: Int) = b.get(i).toInt() and 0xff
        if (p + 4 > n || u(p + 1) != 0xD8 || u(p + 2) != 0xFF) return -1
        var o = p + 2
        while (o + 4 <= n) {
            if (u(o) != 0xFF) return -1
            val m = u(o + 1)
            if (m == 0xD9) return o + 2
            if (m == 0xFF) { o++; continue }
            if (m < 0xC0) return -1
            o += 2 + (b.getShort(o + 2).toInt() and 0xffff)
            if (m == 0xDA) { // compressed data runs until a real marker
                while (o + 1 < n && !(u(o) == 0xFF && u(o + 1) != 0 && u(o + 1) !in 0xD0..0xD7)) o++
            }
        }
        return -1
    }

    /** Clip Studio keeps its preview inside a database at the end of the file. */
    fun clipDatabase(f: File, out: File): Boolean = RandomAccessFile(f, "r").use { r ->
        r.seek(24)
        try {
            while (true) {
                val tag = ByteArray(8); r.readFully(tag); val len = r.readLong()
                if (len < 0) return false
                if (String(tag, Charsets.ISO_8859_1) == "CHNKSQLi") {
                    out.outputStream().use { o ->
                        val buf = ByteArray(1 shl 16); var left = len
                        while (left > 0) { val k = r.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (k < 0) break; o.write(buf, 0, k); left -= k }
                    }
                    return true
                }
                r.seek(r.filePointer + len)
            }
            @Suppress("UNREACHABLE_CODE") false
        } catch (_: EOFException) { false }
    }
}
