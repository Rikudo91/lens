package io.github.rikudo91.lens.core

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object TextDecode {
    fun looksLikeText(b: ByteArray): Boolean {
        if (bom(b) != null) return true
        val n = minOf(b.size, 8192)
        var odd = 0
        for (i in 0 until n) {
            val c = b[i].toInt() and 0xff
            if (c == 0) return false
            if (c < 32 && c != 9 && c != 10 && c != 13 && c != 12 && c != 27) odd++
        }
        return odd * 50 < n
    }

    private fun bom(b: ByteArray): Pair<Charset, Int>? {
        fun u(i: Int) = if (i < b.size) b[i].toInt() and 0xff else -1
        return when {
            u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF -> Charsets.UTF_8 to 3
            u(0) == 0xFF && u(1) == 0xFE -> Charsets.UTF_16LE to 2
            u(0) == 0xFE && u(1) == 0xFF -> Charsets.UTF_16BE to 2
            else -> null
        }
    }

    fun decode(b: ByteArray): String {
        bom(b)?.let { (cs, skip) -> return String(b, skip, b.size - skip, cs) }
        return utf8(b) ?: String(b, if (looksArabic1256(b)) charset("windows-1256") else charset("windows-1252"))
    }

    /** Strict UTF-8, except that a character cut in half at the very end is allowed. */
    private fun utf8(b: ByteArray): String? {
        val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val out = CharBuffer.allocate(b.size + 1)
        val r = dec.decode(ByteBuffer.wrap(b), out, false)
        if (r.isError) return null
        out.flip()
        return out.toString()
    }

    /** Old Arabic files: Arabic words are runs of high bytes, while accents in Latin text stand alone. */
    private fun looksArabic1256(b: ByteArray): Boolean {
        var runs = 0; var high = 0; var inRun = false
        for (x in b) {
            if (x < 0) { high++; if (!inRun) { runs++; inRun = true } } else inRun = false
        }
        return runs > 0 && high.toDouble() / runs >= 2.2
    }

    fun splitLines(s: String, maxLen: Int = 2000): List<String> {
        val out = ArrayList<String>()
        for (line in s.lineSequence()) {
            if (line.length <= maxLen) out.add(line) else line.chunkedSequence(maxLen).forEach(out::add)
        }
        return out
    }

    fun prettyJson(s: String): String {
        val out = StringBuilder(s.length * 5 / 4)
        var depth = 0; var inStr = false; var esc = false
        fun nl() { out.append('\n'); repeat(depth) { out.append("  ") } }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                out.append(c)
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else when (c) {
                '"' -> { inStr = true; out.append(c) }
                '{', '[' -> {
                    var j = i + 1
                    while (j < s.length && s[j].isWhitespace()) j++
                    out.append(c)
                    if (j < s.length && (s[j] == '}' || s[j] == ']')) { out.append(s[j]); i = j } else { depth++; nl() }
                }
                '}', ']' -> { depth = maxOf(0, depth - 1); nl(); out.append(c) }
                ',' -> { out.append(c); nl() }
                ':' -> out.append(": ")
                else -> if (!c.isWhitespace()) out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /** Readable pieces of a binary file, both 8-bit and UTF-16LE (old Office files). */
    fun strings(b: ByteArray, min: Int = 5): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        fun flush() { if (sb.length >= min) out.add(sb.toString()); sb.setLength(0) }
        var i = 0
        while (i < b.size) {
            val lo = b[i].toInt() and 0xff
            val hi = if (i + 1 < b.size) b[i + 1].toInt() and 0xff else -1
            val wide = (hi shl 8) or lo
            if (hi == 0 && lo in 32..126 || hi == 6 && Character.isDefined(wide)) {
                val start = i; val w = StringBuilder()
                while (i + 1 < b.size) {
                    val c = ((b[i + 1].toInt() and 0xff) shl 8) or (b[i].toInt() and 0xff)
                    if (c in 32..126 || c in 0x600..0x6ff) w.append(c.toChar()) else break
                    i += 2
                }
                if (w.length >= min) { flush(); out.add(w.toString()); continue }
                i = start
            }
            if (lo in 32..126 || lo == 9) sb.append(lo.toChar()) else flush()
            i++
        }
        flush()
        return out
    }

    fun csv(s: String, sep: Char? = null, maxRows: Int = 5000): List<List<String>> {
        val first = s.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyList()
        val d = sep ?: listOf(',', ';', '\t', '|').maxBy { c -> first.count { it == c } }
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>(); val cell = StringBuilder()
        var q = false; var i = 0
        fun endRow() { row.add(cell.toString()); cell.setLength(0); if (row.size > 1 || row[0].isNotEmpty()) rows.add(row); row = ArrayList() }
        while (i < s.length && rows.size < maxRows) {
            val c = s[i]
            when {
                q && c == '"' && i + 1 < s.length && s[i + 1] == '"' -> { cell.append('"'); i++ }
                q && c == '"' -> q = false
                q -> cell.append(c)
                c == '"' && cell.isEmpty() -> q = true
                c == d -> { row.add(cell.toString()); cell.setLength(0) }
                c == '\n' -> endRow()
                c != '\r' -> cell.append(c)
            }
            i++
        }
        if ((cell.isNotEmpty() || row.isNotEmpty()) && rows.size < maxRows) endRow()
        return rows
    }
}
