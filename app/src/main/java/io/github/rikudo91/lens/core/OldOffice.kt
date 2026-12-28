package io.github.rikudo91.lens.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun le(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(i: Int) = getShort(i).toInt() and 0xffff
private fun ByteBuffer.u8(i: Int) = get(i).toInt() and 0xff

/** The little file system inside Word, Excel and PowerPoint files from before 2007. */
class Ole(f: File) {
    private val b = le(f.readBytes())
    private val sec = 1 shl b.u16(30); private val mini = 1 shl b.u16(32); private val cutoff = b.getInt(56)
    private val fat: IntArray
    private val streams = HashMap<String, Pair<Int, Int>>()
    private val miniFat: IntArray; private val miniData: ByteArray

    init {
        require(b.getInt(0) == 0xE011CFD0.toInt()) { "Not an old Office file" }
        val fatSecs = ArrayList<Int>()
        for (i in 0 until 109) b.getInt(76 + i * 4).let { if (it >= 0) fatSecs.add(it) }
        var d = b.getInt(68); var guard = 0
        while (d >= 0 && guard++ < 10000) { for (i in 0 until sec / 4 - 1) b.getInt(at(d) + i * 4).let { if (it >= 0) fatSecs.add(it) }; d = b.getInt(at(d) + sec - 4) }
        fat = IntArray(fatSecs.size * (sec / 4)) { i -> at(fatSecs[i / (sec / 4)]).let { o -> if (o + sec <= b.capacity()) b.getInt(o + i % (sec / 4) * 4) else -1 } }
        val dir = le(chain(b.getInt(48), Int.MAX_VALUE)); var root = 0 to 0
        for (e in 0 until dir.capacity() / 128) {
            val o = e * 128; val n = dir.u16(o + 64); val type = dir.u8(o + 66)
            if (type == 0 || n < 2 || n > 64) continue
            val name = String(dir.array(), o, n - 2, Charsets.UTF_16LE); val v = dir.getInt(o + 116) to dir.getInt(o + 120)
            if (type == 5) root = v else if (type == 2) streams.putIfAbsent(name, v)
        }
        miniData = if (root.first >= 0) chain(root.first, root.second) else ByteArray(0)
        val mf = b.getInt(60); miniFat = if (mf >= 0) le(chain(mf, Int.MAX_VALUE)).let { m -> IntArray(m.capacity() / 4) { m.getInt(it * 4) } } else IntArray(0)
    }

    private fun at(s: Int) = (s + 1) * sec
    private fun chain(start: Int, size: Int): ByteArray {
        val o = ByteArrayOutputStream(); var s = start; var n = 0
        while (s >= 0 && s < fat.size && o.size() < size && n++ <= fat.size) { val p = at(s); if (p >= b.capacity()) break; o.write(b.array(), p, minOf(sec, b.capacity() - p)); s = fat[s] }
        return o.toByteArray().let { if (it.size > size) it.copyOf(size) else it }
    }

    fun has(n: String) = n in streams
    fun read(n: String): ByteArray {
        val (start, size) = streams[n] ?: error("No $n")
        if (size >= cutoff) return chain(start, size)
        val o = ByteArrayOutputStream(); var s = start; var k = 0
        while (s >= 0 && s < miniFat.size && o.size() < size && k++ <= miniFat.size) { if ((s + 1) * mini > miniData.size) break; o.write(miniData, s * mini, mini); s = miniFat[s] }
        return o.toByteArray().let { if (it.size > size) it.copyOf(size) else it }
    }
}

object OldOffice {
    // ---- Word 97-2003 ----

    fun doc(f: File): String {
        val ole = Ole(f); val w = le(ole.read("WordDocument"))
        val flags = w.u16(10)
        require(flags and 0x100 == 0) { "Locked with a password" }
        require(w.u16(2) >= 105) { "Word 95 or older" }
        val t = le(ole.read(if (flags and 0x200 != 0) "1Table" else "0Table"))
        var p = w.getInt(0x1A2); val end = p + w.getInt(0x1A6)
        while (p < end && t.u8(p) == 1) p += 3 + t.u16(p + 1)
        require(t.u8(p) == 2)
        val n = (t.getInt(p + 1) - 4) / 12; val cps = p + 5; val pcd = cps + (n + 1) * 4
        val out = StringBuilder(); val total = w.getInt(0x4C)
        for (i in 0 until n) {
            val from = t.getInt(cps + i * 4); val len = minOf(t.getInt(cps + i * 4 + 4), total) - from
            if (len <= 0) break
            val fc = t.getInt(pcd + i * 8 + 2)
            if (fc and 0x40000000 != 0) out.append(String(w.array(), (fc and 0x3fffffff) / 2, len, charset("windows-1252")))
            else out.append(String(w.array(), fc, len * 2, Charsets.UTF_16LE))
        }
        return clean(out)
    }

    /** Word marks table cells, page breaks and field codes with control characters. */
    private fun clean(s: CharSequence): String {
        val out = StringBuilder(s.length); val fields = ArrayList<Boolean>()
        for (i in s.indices) when (val c = s[i]) {
            '\u0013' -> fields.add(true)
            '\u0014' -> if (fields.isNotEmpty()) fields[fields.size - 1] = false
            '\u0015' -> if (fields.isNotEmpty()) fields.removeAt(fields.size - 1)
            else -> if (fields.none { it }) when (c) {
                '\u0007' -> out.append(if (i > 0 && s[i - 1] == '\u0007') '\n' else '\t')
                '\r', '\u000b', '\u000c' -> out.append('\n')
                '\u001e' -> out.append('-')
                else -> if (c >= ' ' || c == '\t') out.append(c)
            }
        }
        return out.toString().trimEnd()
    }

    // ---- PowerPoint 97-2003 ----

    /** The words on each slide, in order. */
    fun ppt(f: File): List<List<String>> {
        val ole = Ole(f); val b = le(ole.read("PowerPoint Document")); val cur = le(ole.read("Current User"))
        require(cur.getInt(12) != 0xF3D1C4DF.toInt()) { "Locked with a password" }
        fun type(o: Int) = b.u16(o + 2)
        fun len(o: Int) = b.getInt(o + 4)
        val places = HashMap<Int, Int>(); var edit = cur.getInt(16); var docId = 0; var guard = 0
        while (edit > 0 && guard++ < 1000) { // newest save first
            if (docId == 0) docId = b.getInt(edit + 24)
            val dir = b.getInt(edit + 20); var p = dir + 8; val e = p + len(dir)
            while (p < e) { val v = b.getInt(p); p += 4; for (k in 0 until (v ushr 20)) { places.putIfAbsent((v and 0xfffff) + k, b.getInt(p)); p += 4 } }
            edit = b.getInt(edit + 16)
        }
        fun walk(o: Int, visit: (Int) -> Boolean) {
            if (!visit(o) || b.u16(o) and 15 != 15) return
            var p = o + 8; val e = minOf(p + len(o), b.capacity())
            while (p + 8 <= e) { if (len(p) < 0) return; walk(p, visit); p += 8 + len(p) }
        }
        fun words(o: Int): String? = when (type(o)) {
            4000 -> String(b.array(), o + 8, len(o), Charsets.UTF_16LE)
            4008 -> String(b.array(), o + 8, len(o), charset("windows-1252"))
            else -> null
        }?.replace('\r', '\n')?.replace('\u000b', '\n')
        val slides = ArrayList<Pair<Int, ArrayList<String>>>()
        walk(places[docId] ?: error("Damaged")) { o ->
            if (type(o) == 4080 && b.u16(o) ushr 4 == 0) { walk(o) { k -> if (type(k) == 1011) slides.add(b.getInt(k + 8) to ArrayList()) else words(k)?.let { slides.lastOrNull()?.second?.add(it) }; true }; false }
            else type(o) == 1000
        }
        return slides.map { (id, outline) ->
            val own = ArrayList<String>()
            places[id]?.let { s -> walk(s) { o -> words(o)?.let(own::add); true } }
            (outline + own).map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    // ---- Excel 97-2003 ----

    fun xls(f: File): List<Sheet> {
        val ole = Ole(f); val b = le(ole.read("Workbook"))
        class Rec(val id: Int, val at: Int, val len: Int)
        val shared = ArrayList<String>(); val names = ArrayList<Pair<String, Int>>(); val formats = HashMap<Int, String>(); val xfs = ArrayList<Int>(); var y1904 = false
        fun next(p: Int) = if (p + 4 <= b.capacity()) Rec(b.u16(p), p + 4, b.u16(p + 2)) else null
        fun str(at: Int, n: Int, wide: Boolean) = if (wide) String(b.array(), at, n * 2, Charsets.UTF_16LE) else String(b.array(), at, n, Charsets.ISO_8859_1)

        var r = next(0); require(r != null && r.id == 0x809 && b.u16(r.at) == 0x600) { "Excel 95 or older" }
        while (r != null && r.id != 0x0A) {
            val a = r.at; var end = a + r.len
            when (r.id) {
                0x2F -> error("Locked with a password")
                0x22 -> y1904 = b.u16(a) == 1
                0x85 -> if (b.u8(a + 5) == 0) names.add(str(a + 8, b.u8(a + 6), b.u8(a + 7) and 1 == 1) to b.getInt(a))
                0x41E -> formats[b.u16(a)] = str(a + 5, b.u16(a + 2), b.u8(a + 4) and 1 == 1)
                0xE0 -> xfs.add(b.u16(a + 2))
                0xFC -> { // shared strings, spilling over into "continue" records
                    val parts = arrayListOf(a to end)
                    while (true) { val c = next(end) ?: break; if (c.id != 0x3C) break; parts.add(c.at to c.at + c.len); end = c.at + c.len }
                    var k = 0; var p = a + 8
                    fun roll() { while (p >= parts[k].second && k < parts.size - 1) { k++; p = parts[k].first } }
                    fun skip(n: Int) { var left = n; while (left > 0) { roll(); val m = minOf(left, parts[k].second - p); if (m <= 0) return; p += m; left -= m } }
                    repeat(b.getInt(a + 4)) {
                        roll(); if (p + 3 > parts[k].second) return@repeat
                        var left = b.u16(p); var fl = b.u8(p + 2); p += 3
                        val rich = if (fl and 8 != 0) b.u16(p).also { p += 2 } else 0
                        val ext = if (fl and 4 != 0) b.getInt(p).also { p += 4 } else 0
                        val s = StringBuilder()
                        while (left > 0) {
                            if (p >= parts[k].second) { if (k == parts.size - 1) break; k++; p = parts[k].first; fl = b.u8(p++) } // the width may change here
                            val w = 1 + (fl and 1); val m = minOf(left, (parts[k].second - p) / w); if (m <= 0) break
                            s.append(str(p, m, w == 2)); p += m * w; left -= m
                        }
                        skip(rich * 4 + ext); shared.add(s.toString())
                    }
                }
            }
            r = next(end)
        }
        fun show(v: Double, xf: Int): String {
            val id = xfs.getOrElse(xf) { 0 }; val s = if (v == Math.rint(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
            return if (Office.isDate(id, formats[id])) Office.excelDate(s, y1904) else Office.number(s)
        }
        fun rk(v: Int): Double { val d = if (v and 2 != 0) (v shr 2).toDouble() else Double.fromBits((v.toLong() and 0xfffffffcL) shl 32); return if (v and 1 != 0) d / 100 else d }
        return names.map { (name, start) ->
            val rows = ArrayList<ArrayList<String>>(); var cut = false; var waiting: Pair<Int, Int>? = null
            fun put(y: Int, x: Int, s: String) { if (y >= 5000) { cut = true; return }; if (x >= 200) return; while (rows.size <= y) rows.add(ArrayList()); val row = rows[y]; while (row.size <= x) row.add(""); row[x] = s }
            var c = next(start)?.let { next(it.at + it.len) }; var depth = 0
            while (c != null) {
                val a = c.at; val y = if (c.len >= 4) b.u16(a) else 0; val x = if (c.len >= 4) b.u16(a + 2) else 0
                when (c.id) {
                    0x809 -> depth++ // an embedded chart
                    0x0A -> if (depth-- == 0) break
                    0xFD -> put(y, x, shared.getOrElse(b.getInt(a + 6)) { "" })
                    0x203 -> put(y, x, show(b.getDouble(a + 6), b.u16(a + 4)))
                    0x27E -> put(y, x, show(rk(b.getInt(a + 6)), b.u16(a + 4)))
                    0xBD -> for (i in 0 until (c.len - 6) / 6) put(y, x + i, show(rk(b.getInt(a + 6 + i * 6)), b.u16(a + 4 + i * 6)))
                    0x204 -> put(y, x, str(a + 9, b.u16(a + 6), b.u8(a + 8) and 1 == 1))
                    0x205 -> put(y, x, if (b.u8(a + 7) == 1) "#ERROR" else if (b.u8(a + 6) == 1) "TRUE" else "FALSE")
                    0x06 -> if (b.u16(a + 12) != 0xffff) put(y, x, show(b.getDouble(a + 6), b.u16(a + 4))) else when (b.u8(a + 6)) { 0 -> waiting = y to x; 1 -> put(y, x, if (b.u8(a + 8) == 1) "TRUE" else "FALSE"); 2 -> put(y, x, "#ERROR") }
                    0x207 -> { waiting?.let { put(it.first, it.second, str(a + 3, minOf(b.u16(a), (c!!.len - 3) / (1 + (b.u8(a + 2) and 1))), b.u8(a + 2) and 1 == 1)) }; waiting = null }
                }
                c = next(c.at + c.len)
            }
            Sheet(name, rows, cut)
        }
    }
}
