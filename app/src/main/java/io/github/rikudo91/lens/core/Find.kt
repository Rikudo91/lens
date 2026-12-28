package io.github.rikudo91.lens.core

import java.text.Normalizer

/** Search that ignores capitals, accents, Arabic diacritics and the shapes of alef, yeh and teh marbuta. */
class Folded(val text: String, private val from: IntArray, private val sourceLength: Int) {
    /** Places in the original text. */
    fun find(query: Folded): List<IntRange> {
        if (query.text.isBlank()) return emptyList()
        val q = query.text.trim(); val out = ArrayList<IntRange>(); var i = text.indexOf(q)
        while (i >= 0) { out.add(from[i] until (from.getOrNull(i + q.length) ?: sourceLength)); i = text.indexOf(q, i + q.length) }
        return out
    }
}

fun fold(s: String): Folded {
    val out = StringBuilder(s.length); var map = IntArray(s.length + 8); var n = 0; var space = false
    fun put(c: Char, i: Int) { if (n == map.size) map = map.copyOf(n * 2); map[n++] = i; out.append(c) }
    fun one(c: Char, i: Int) { when {
        c in 'A'..'Z' -> put(c + 32, i)
        c.code < 128 -> put(c, i)
        c == '\u0640' || Character.getType(c) == Character.NON_SPACING_MARK.toInt() || c in '\u200b'..'\u200f' -> {}
        c == '\u0671' -> put('\u0627', i); c == '\u0649' || c == '\u06cc' -> put('\u064a', i); c == '\u0629' -> put('\u0647', i); c == '\u06a9' -> put('\u0643', i)
        c in '\u0660'..'\u0669' -> put('0' + (c - '\u0660'), i); c in '\u06f0'..'\u06f9' -> put('0' + (c - '\u06f0'), i)
        else -> put(c.lowercaseChar(), i)
    } }
    for (i in s.indices) {
        val c = s[i]
        if (c.isWhitespace()) { if (!space) put(' ', i); space = true; continue }
        space = false
        if (c.code < 128 || c in '\u0627'..'\u06ff' && c != '\u06c0' && c != '\u06c2' && c != '\u06d3' || Character.isSurrogate(c)) one(c, i)
        else for (d in Normalizer.normalize(c.toString(), Normalizer.Form.NFKD)) one(d, i)
    }
    return Folded(out.toString(), map.copyOf(n), s.length)
}

enum class Change { SAME, REMOVED, ADDED }
class DiffLine(val change: Change, val text: String)

object Diff {
    /** Shortest set of changed lines (Myers). Files that differ almost everywhere are shown as one block out, one block in. */
    fun lines(a: List<String>, b: List<String>, limit: Int = 3000): List<DiffLine> {
        var s = 0; while (s < a.size && s < b.size && a[s] == b[s]) s++
        var e = 0; while (e < a.size - s && e < b.size - s && a[a.size - 1 - e] == b[b.size - 1 - e]) e++
        val x = a.subList(s, a.size - e); val y = b.subList(s, b.size - e)
        return a.subList(0, s).map { DiffLine(Change.SAME, it) } + middle(x, y, limit) + a.subList(a.size - e, a.size).map { DiffLine(Change.SAME, it) }
    }

    private fun middle(a: List<String>, b: List<String>, limit: Int): List<DiffLine> {
        val max = minOf(a.size + b.size, limit); val v = IntArray(2 * max + 3); val o = max + 1; val trace = ArrayList<IntArray>()
        for (d in 0..max) {
            trace.add(v.copyOfRange(o - d - 1, o + d + 2)) // only what step d can reach
            for (k in -d..d step 2) {
                var x = if (k == -d || (k != d && v[o + k - 1] < v[o + k + 1])) v[o + k + 1] else v[o + k - 1] + 1
                while (x < a.size && x - k < b.size && a[x] == b[x - k]) x++
                v[o + k] = x
                if (x >= a.size && x - k >= b.size) return back(a, b, trace)
            }
        }
        return a.map { DiffLine(Change.REMOVED, it) } + b.map { DiffLine(Change.ADDED, it) }
    }

    private fun back(a: List<String>, b: List<String>, trace: List<IntArray>): List<DiffLine> {
        val out = ArrayList<DiffLine>(); var x = a.size; var y = b.size
        for (d in trace.indices.reversed()) {
            val v = trace[d]; val o = d + 1; val k = x - y
            val pk = if (k == -d || (k != d && v[o + k - 1] < v[o + k + 1])) k + 1 else k - 1
            val px = if (d == 0) 0 else v[o + pk]; val py = if (d == 0) 0 else px - pk
            while (x > px && y > py && x > 0 && y > 0 && a[x - 1] == b[y - 1]) { out.add(DiffLine(Change.SAME, a[x - 1])); x--; y-- }
            if (d == 0) break
            if (x == px) { out.add(DiffLine(Change.ADDED, b[y - 1])); y-- } else { out.add(DiffLine(Change.REMOVED, a[x - 1])); x-- }
        }
        return out.reversed()
    }
}
