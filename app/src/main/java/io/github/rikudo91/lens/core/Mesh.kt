package io.github.rikudo91.lens.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** Triangles, nine numbers each. */
class Mesh(val xyz: FloatArray) {
    val triangles get() = xyz.size / 9
    /** Smallest and largest x, y, z. */
    val box: FloatArray by lazy {
        val m = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in xyz.indices) { val v = xyz[i]; val a = i % 3; if (v < m[a]) m[a] = v; if (v > m[a + 3]) m[a + 3] = v }
        m
    }
}

object Meshes {
    const val MAX = 3_000_000

    private class Floats { var a = FloatArray(9000); var n = 0; fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }; fun done() = a.copyOf(n) }

    fun read(f: File): Mesh {
        val m = when { f.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code } -> threeMf(f); Kinds.ext(f.name) == "obj" -> obj(f); else -> stl(f) }
        require(m.xyz.isNotEmpty() && m.xyz.all { it.isFinite() }) { "No shape inside" }
        return m
    }

    private fun check(n: Long) = require(n <= MAX) { "Too many triangles" }

    private fun stl(f: File): Mesh {
        val head = ByteArray(84); val n = f.inputStream().use { it.read(head) }
        val count = if (n == 84) ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(80).toLong() and 0xffffffffL else -1
        // Some binary files also start with "solid", so the size decides.
        if (count >= 0 && f.length() >= 84 + count * 50 && (f.length() == 84 + count * 50 || !String(head, 0, 5, Charsets.ISO_8859_1).equals("solid", true))) {
            check(count); val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            return Mesh(FloatArray(count.toInt() * 9) { b.getFloat(84 + it / 9 * 50 + 12 + it % 9 * 4) })
        }
        val o = Floats()
        f.bufferedReader().useLines { ls -> for (l in ls) { val t = l.trim(); if (t.startsWith("vertex", true)) { t.split(Regex("\\s+")).drop(1).take(3).forEach { o.add(it.toFloat()) }; check(o.n / 9L) } } }
        return Mesh(o.a.copyOf(o.n / 9 * 9))
    }

    private fun obj(f: File): Mesh {
        val v = Floats(); val o = Floats()
        f.bufferedReader().useLines { ls -> for (l in ls) {
            if (l.startsWith("v ")) l.substring(2).trim().split(Regex("\\s+")).take(3).forEach { v.add(it.toFloat()) }
            else if (l.startsWith("f ")) {
                val p = l.substring(2).trim().split(Regex("\\s+")).map { it.substringBefore('/').toInt().let { i -> if (i < 0) v.n / 3 + i else i - 1 } }
                for (k in 1 until p.size - 1) for (i in intArrayOf(p[0], p[k], p[k + 1])) { require(i >= 0 && i * 3 + 2 < v.n); for (a in 0..2) o.add(v.a[i * 3 + a]) }
                check(o.n / 9L)
            }
        } }
        return Mesh(o.done())
    }

    private class Part(val mesh: FloatArray, val kids: List<Pair<String, FloatArray>>)
    private val same = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)

    private fun threeMf(f: File): Mesh = ZipFile(f).use { z ->
        val parts = HashMap<String, Part>(); val build = ArrayList<Pair<String, FloatArray>>()
        for (e in z.entries()) if (e.name.endsWith(".model", true)) {
            val file = "/" + e.name
            SAXParserFactory.newInstance().newSAXParser().parse(z.getInputStream(e), object : DefaultHandler() {
                var id = ""; var v = Floats(); var o = Floats(); var kids = ArrayList<Pair<String, FloatArray>>()
                override fun resolveEntity(p: String?, s: String?) = InputSource(StringReader(""))
                fun turn(a: Attributes) = a.getValue("transform")?.trim()?.split(Regex("\\s+"))?.map { it.toFloat() }?.takeIf { it.size == 12 }?.toFloatArray() ?: same
                fun ref(a: Attributes) = (a.getValue("p:path") ?: file) + "#" + a.getValue("objectid")
                override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                    when (q.substringAfter(':')) {
                        "object" -> { id = a.getValue("id"); v = Floats(); o = Floats(); kids = ArrayList() }
                        "vertex" -> { v.add(a.getValue("x").toFloat()); v.add(a.getValue("y").toFloat()); v.add(a.getValue("z").toFloat()) }
                        "triangle" -> { for (k in arrayOf("v1", "v2", "v3")) { val i = a.getValue(k).toInt() * 3; for (x in 0..2) o.add(v.a[i + x]) }; check(o.n / 9L) }
                        "component" -> kids.add(ref(a) to turn(a))
                        "item" -> build.add(ref(a) to turn(a))
                    }
                }
                override fun endElement(u: String?, l: String?, q: String) { if (q.substringAfter(':') == "object") parts["$file#$id"] = Part(o.done(), kids) }
            })
        }
        val out = Floats()
        fun place(ref: String, turns: List<FloatArray>, depth: Int) {
            val p = parts[ref] ?: return
            require(depth < 20)
            check((out.n + p.mesh.size) / 9L)
            for (i in p.mesh.indices step 3) {
                var x = p.mesh[i]; var y = p.mesh[i + 1]; var zz = p.mesh[i + 2]
                for (m in turns) { val a = x * m[0] + y * m[3] + zz * m[6] + m[9]; val b = x * m[1] + y * m[4] + zz * m[7] + m[10]; zz = x * m[2] + y * m[5] + zz * m[8] + m[11]; x = a; y = b }
                out.add(x); out.add(y); out.add(zz)
            }
            p.kids.forEach { (r, m) -> place(r, listOf(m) + turns, depth + 1) }
        }
        build.forEach { (r, m) -> place(r, listOf(m), 0) }
        Mesh(out.done())
    }
}
