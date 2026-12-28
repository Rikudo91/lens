package io.github.rikudo91.lens.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

class Sheet(val name: String, val rows: List<List<String>>, val cut: Boolean)

/** HTML pages shown from inside a zip; pictures are addressed as [ZIP_BASE] + entry path. */
const val ZIP_BASE = "https://lens.local/"

object Office {
    private class Stop : org.xml.sax.SAXException()
    private const val MAX_ROWS = 5000
    private const val MAX_COLS = 200

    private open class H : DefaultHandler() {
        val text = StringBuilder()
        override fun characters(ch: CharArray, s: Int, n: Int) { text.append(ch, s, n) }
        // Never follow references out of the file.
        override fun resolveEntity(p: String?, s: String?) = InputSource(StringReader(""))
    }

    private fun parse(input: InputStream, h: DefaultHandler) = input.use {
        try { SAXParserFactory.newInstance().newSAXParser().parse(it, h) } catch (_: Stop) { }
    }

    private fun ZipFile.xml(path: String, h: DefaultHandler): Boolean {
        val e = getEntry(path) ?: return false
        parse(getInputStream(e), h); return true
    }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun rels(z: ZipFile, part: String): Map<String, String> {
        val dir = part.substringBeforeLast('/', "")
        val out = HashMap<String, String>()
        z.xml("$dir/_rels/${part.substringAfterLast('/')}.rels", object : H() {
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                if (q == "Relationship" && a.getValue("TargetMode") != "External") out[a.getValue("Id")] = join(dir, a.getValue("Target"))
            }
        })
        return out
    }

    fun join(dir: String, target: String): String {
        if (target.startsWith("/")) return target.drop(1)
        val parts = if (dir.isEmpty()) ArrayList() else ArrayList(dir.split('/'))
        for (p in target.split('/')) when (p) { "", "." -> {}; ".." -> parts.removeLastOrNullCompat(); else -> parts.add(p) }
        return parts.joinToString("/")
    }

    private fun ArrayList<String>.removeLastOrNullCompat() { if (isNotEmpty()) removeAt(size - 1) }

    // ---- Word and OpenDocument text ----

    /** Before 2007 Office saved a different, binary format. */
    private fun old(f: File) = f.inputStream().use { it.read() == 0xD0 && it.read() == 0xCF }
    private fun paragraphs(s: String) = s.split('\n').joinToString("") { "<p dir=auto>${esc(it).replace("\t", "&emsp;")}</p>" }

    fun docToHtml(f: File, ext: String): String = when {
        old(f) -> paragraphs(OldOffice.doc(f))
        ext == "rtf" || f.inputStream().use { it.read() } == '{'.code -> paragraphs(rtf(f.readBytes()))
        else -> ZipFile(f).use { z -> if (z.getEntry("word/document.xml") != null) docx(z) else odf(z) }
    }

    private fun docx(z: ZipFile): String {
        val rel = rels(z, "word/document.xml")
        val out = StringBuilder()
        z.xml("word/document.xml", object : H() {
            var para = StringBuilder(); var tag = "p"; var align = ""; var list = false
            var inRun = false; var inRpr = false; var skip = 0
            var b = false; var i = false; var u = false
            fun on(a: Attributes) = a.getValue("w:val").let { it != "0" && it != "false" && it != "none" }
            override fun startElement(uri: String?, l: String?, q: String, a: Attributes) {
                if (q == "mc:Fallback") skip++
                if (skip > 0) return
                when (q) {
                    "w:p" -> { para = StringBuilder(); tag = "p"; align = ""; list = false }
                    "w:pStyle" -> {
                        val s = a.getValue("w:val").orEmpty()
                        if (s.startsWith("Heading", true)) tag = "h" + (s.last().digitToIntOrNull() ?: 2).coerceIn(1, 6)
                        else if (s.equals("Title", true)) tag = "h1"
                    }
                    "w:jc" -> if (a.getValue("w:val") == "center") align = " style='text-align:center'"
                    "w:numPr" -> list = true
                    "w:r" -> { inRun = true; b = false; i = false; u = false }
                    "w:rPr" -> inRpr = inRun
                    "w:b" -> if (inRpr) b = on(a)
                    "w:i" -> if (inRpr) i = on(a)
                    "w:u" -> if (inRpr) u = on(a)
                    "w:t" -> text.setLength(0)
                    "w:tab" -> if (inRun) para.append("&emsp;")
                    "w:br" -> para.append("<br>")
                    "w:tbl" -> out.append("<table>")
                    "w:tr" -> out.append("<tr>")
                    "w:tc" -> out.append("<td>")
                    "a:blip" -> rel[a.getValue("r:embed")]?.let { para.append("<img src=\"$ZIP_BASE${esc(it)}\">") }
                }
            }
            override fun endElement(uri: String?, l: String?, q: String) {
                if (q == "mc:Fallback") { skip--; return }
                if (skip > 0) return
                when (q) {
                    "w:rPr" -> inRpr = false
                    "w:r" -> inRun = false
                    "w:t" -> {
                        if (b) para.append("<b>"); if (i) para.append("<i>"); if (u) para.append("<u>")
                        para.append(esc(text.toString()))
                        if (u) para.append("</u>"); if (i) para.append("</i>"); if (b) para.append("</b>")
                    }
                    "w:p" -> { out.append("<$tag dir=auto$align>"); if (list) out.append("• "); out.append(para).append("</$tag>"); para = StringBuilder() }
                    "w:tbl" -> out.append("</table>")
                    "w:tr" -> out.append("</tr>")
                    "w:tc" -> out.append("</td>")
                }
            }
        })
        return out.toString()
    }

    private fun odf(z: ZipFile): String {
        val out = StringBuilder()
        z.xml("content.xml", object : H() {
            var depth = 0; var level = 2
            override fun characters(ch: CharArray, s: Int, n: Int) { if (depth > 0) out.append(esc(String(ch, s, n))) }
            override fun startElement(uri: String?, l: String?, q: String, a: Attributes) {
                when (q) {
                    "draw:page" -> out.append("<section>")
                    "text:h" -> { depth++; level = (a.getValue("text:outline-level")?.toIntOrNull() ?: 2).coerceIn(1, 6); out.append("<h$level dir=auto>") }
                    "text:p" -> { depth++; out.append("<p dir=auto>") }
                    "text:list-item" -> out.append("<div class=li>")
                    "text:tab" -> out.append("&emsp;")
                    "text:s" -> out.append(" ")
                    "text:line-break" -> out.append("<br>")
                    "table:table" -> out.append("<table>")
                    "table:table-row" -> out.append("<tr>")
                    "table:table-cell" -> out.append("<td>")
                    "draw:image" -> a.getValue("xlink:href")?.let { out.append("<img src=\"$ZIP_BASE${esc(it)}\">") }
                }
            }
            override fun endElement(uri: String?, l: String?, q: String) {
                when (q) {
                    "draw:page" -> out.append("</section>")
                    "text:h" -> { depth--; out.append("</h$level>") }
                    "text:p" -> { depth--; out.append("</p>") }
                    "text:list-item" -> out.append("</div>")
                    "table:table" -> out.append("</table>")
                    "table:table-row" -> out.append("</tr>")
                    "table:table-cell" -> out.append("</td>")
                }
            }
        })
        return out.toString()
    }

    fun rtf(b: ByteArray): String {
        val s = String(b, Charsets.ISO_8859_1)
        var cs = Regex("\\\\ansicpg(\\d+)").find(s)?.groupValues?.get(1)?.let { runCatching { charset("windows-$it") }.getOrNull() } ?: charset("windows-1252")
        if (cs.name().isEmpty()) cs = charset("windows-1252")
        val hidden = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "object", "themedata", "listtable", "listoverridetable", "generator")
        val out = StringBuilder(); val bytes = java.io.ByteArrayOutputStream()
        val stack = ArrayList<Pair<Boolean, Int>>(); var skip = false; var uc = 1; var drop = 0
        fun flush() { if (bytes.size() > 0) { out.append(String(bytes.toByteArray(), cs)); bytes.reset() } }
        fun put(c: Int) { if (drop > 0) drop-- else if (!skip) bytes.write(c) }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '{' -> { stack.add(skip to uc); i++ }
                c == '}' -> { flush(); if (stack.isNotEmpty()) stack.removeAt(stack.size - 1).let { skip = it.first; uc = it.second }; i++ }
                c == '\\' && i + 1 < s.length -> {
                    val n = s[i + 1]
                    if (n == '\'' && i + 3 < s.length) { s.substring(i + 2, i + 4).toIntOrNull(16)?.let(::put); i += 4 }
                    else if (n.isLetter()) {
                        var j = i + 1
                        while (j < s.length && s[j].isLetter()) j++
                        val word = s.substring(i + 1, j)
                        val k = j
                        if (j < s.length && s[j] == '-') j++
                        while (j < s.length && s[j].isDigit()) j++
                        val num = s.substring(k, j).toIntOrNull()
                        if (j < s.length && s[j] == ' ') j++
                        i = j
                        if (word in hidden) skip = true
                        when (word) {
                            "par", "line", "row", "page" -> { flush(); if (!skip) out.append('\n') }
                            "tab", "cell" -> { flush(); if (!skip) out.append('\t') }
                            "uc" -> uc = num ?: 1
                            "u" -> { flush(); if (!skip && num != null) out.append((num and 0xffff).toChar()); drop = uc }
                            "bin" -> i += num ?: 0
                            "emdash" -> { flush(); if (!skip) out.append('—') }
                            "endash" -> { flush(); if (!skip) out.append('–') }
                            "bullet" -> { flush(); if (!skip) out.append('•') }
                            "rquote", "lquote" -> { flush(); if (!skip) out.append('’') }
                            "ldblquote", "rdblquote" -> { flush(); if (!skip) out.append('"') }
                        }
                    } else {
                        if (n == '*') skip = true
                        else if (n == '~') { flush(); if (!skip) out.append(' ') }
                        else if (n == '\\' || n == '{' || n == '}') put(n.code)
                        i += 2
                    }
                }
                c == '\r' || c == '\n' -> i++
                else -> { put(c.code); i++ }
            }
        }
        flush()
        return out.toString().trim()
    }

    // ---- Slides ----

    fun slidesToHtml(f: File): String = if (old(f)) OldOffice.ppt(f).mapIndexed { i, t ->
        "<section><small>${i + 1}</small>" + t.joinToString("") { paragraphs(it) } + "</section>"
    }.joinToString("") else ZipFile(f).use { z ->
        if (z.getEntry("content.xml") != null) return odf(z)
        val slides = z.entries().asSequence().map { it.name }.filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .sortedBy { it.filter(Char::isDigit).toInt() }.toList()
        val out = StringBuilder()
        slides.forEachIndexed { n, path ->
            val rel = rels(z, path)
            out.append("<section><small>${n + 1}</small>")
            z.xml(path, object : H() {
                var title = false; var para = StringBuilder()
                override fun startElement(uri: String?, l: String?, q: String, a: Attributes) {
                    when (q) {
                        "p:sp" -> title = false
                        "p:ph" -> title = a.getValue("type") in setOf("title", "ctrTitle")
                        "a:p" -> para = StringBuilder()
                        "a:t" -> text.setLength(0)
                        "a:br" -> para.append("<br>")
                        "a:tbl" -> out.append("<table>")
                        "a:tr" -> out.append("<tr>")
                        "a:tc" -> out.append("<td>")
                        "a:blip" -> rel[a.getValue("r:embed")]?.let { out.append("<img src=\"$ZIP_BASE${esc(it)}\">") }
                    }
                }
                override fun endElement(uri: String?, l: String?, q: String) {
                    when (q) {
                        "a:t" -> para.append(esc(text.toString()))
                        "a:p" -> if (para.isNotEmpty()) { val t = if (title) "h2" else "p"; out.append("<$t dir=auto>$para</$t>") }
                        "a:tbl" -> out.append("</table>")
                        "a:tr" -> out.append("</tr>")
                        "a:tc" -> out.append("</td>")
                    }
                }
            })
            out.append("</section>")
        }
        out.toString()
    }

    // ---- Spreadsheets ----

    fun sheets(f: File): List<Sheet> = if (old(f)) OldOffice.xls(f) else ZipFile(f).use { z -> if (z.getEntry("xl/workbook.xml") != null) xlsx(z) else ods(z) }

    private fun xlsx(z: ZipFile): List<Sheet> {
        val shared = ArrayList<String>()
        z.xml("xl/sharedStrings.xml", object : H() {
            val cur = StringBuilder(); var phonetic = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                when (q) { "si" -> cur.setLength(0); "t" -> text.setLength(0); "rPh" -> phonetic = true }
            }
            override fun endElement(u: String?, l: String?, q: String) {
                when (q) { "t" -> if (!phonetic) cur.append(text); "rPh" -> phonetic = false; "si" -> shared.add(cur.toString()) }
            }
        })
        val custom = HashMap<Int, String>(); val formats = ArrayList<Int>()
        z.xml("xl/styles.xml", object : H() {
            var xfs = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                when (q) {
                    "numFmt" -> custom[a.getValue("numFmtId").toInt()] = a.getValue("formatCode").orEmpty()
                    "cellXfs" -> xfs = true
                    "xf" -> if (xfs) formats.add(a.getValue("numFmtId")?.toIntOrNull() ?: 0)
                }
            }
            override fun endElement(u: String?, l: String?, q: String) { if (q == "cellXfs") xfs = false }
        })
        val dateStyle = formats.map { id ->
            isDate(id, custom[id])
        }
        val rel = rels(z, "xl/workbook.xml")
        val list = ArrayList<Pair<String, String>>(); var from1904 = false
        z.xml("xl/workbook.xml", object : H() {
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                if (q == "workbookPr") from1904 = a.getValue("date1904") in setOf("1", "true")
                if (q == "sheet") rel[a.getValue("r:id")]?.let { list.add(a.getValue("name") to it) }
            }
        })
        return list.map { (name, path) ->
            val rows = ArrayList<List<String>>(); var cut = false
            z.xml(path, object : H() {
                var row = ArrayList<String>(); var col = 0; var type = ""; var date = false; var value = ""
                override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                    when (q) {
                        "row" -> {
                            val r = a.getValue("r")?.toIntOrNull() ?: (rows.size + 1)
                            if (r > MAX_ROWS) { cut = true; throw Stop() }
                            while (rows.size < r - 1) rows.add(emptyList())
                            row = ArrayList(); col = -1
                        }
                        "c" -> {
                            col = a.getValue("r")?.let(::column) ?: (col + 1)
                            type = a.getValue("t").orEmpty(); value = ""
                            date = (type.isEmpty() || type == "n") && dateStyle.getOrElse(a.getValue("s")?.toIntOrNull() ?: 0) { false }
                        }
                        "v", "t" -> text.setLength(0)
                    }
                }
                override fun endElement(u: String?, l: String?, q: String) {
                    when (q) {
                        "v" -> value = text.toString()
                        "t" -> value += text
                        "c" -> if (value.isNotEmpty() && col < MAX_COLS) {
                            while (row.size < col) row.add("")
                            row.add(when {
                                type == "s" -> shared.getOrElse(value.toIntOrNull() ?: -1) { "" }
                                type == "b" -> if (value == "1") "TRUE" else "FALSE"
                                date -> excelDate(value, from1904)
                                type.isEmpty() || type == "n" -> number(value)
                                else -> value
                            })
                        }
                        "row" -> rows.add(row)
                    }
                }
            })
            Sheet(name, rows, cut)
        }
    }

    fun isDate(id: Int, format: String?) = id in 14..22 || id in 45..47 ||
        format?.replace(Regex("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\."), "")?.any { it in "ydhYDH" } == true

    private fun column(ref: String): Int = ref.takeWhile { it.isLetter() }.fold(0) { n, c -> n * 26 + (c.uppercaseChar() - 'A' + 1) } - 1

    /** Excel stores 0.1+0.2 as 0.30000000000000004 but shows 15 digits. */
    fun number(v: String): String {
        if (v.length < 16) return v
        val d = v.toBigDecimalOrNull() ?: return v
        return d.round(java.math.MathContext(15)).stripTrailingZeros().toPlainString()
    }

    fun excelDate(v: String, from1904: Boolean = false): String {
        val d = v.toDoubleOrNull() ?: return v
        val secs = Math.round(d * 86400)
        val days = Math.floorDiv(secs, 86400L); val s = Math.floorMod(secs, 86400L)
        val time = "%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60)
        if (days == 0L && !from1904) return time
        // 1900 is wrongly a leap year in Excel, so early dates sit one day off.
        val base = if (from1904) java.time.LocalDate.of(1904, 1, 1) else java.time.LocalDate.of(1899, 12, if (days < 60) 31 else 30)
        val date = runCatching { base.plusDays(days).toString() }.getOrDefault(v)
        return if (s == 0L) date else "$date $time"
    }

    private fun ods(z: ZipFile): List<Sheet> {
        val out = ArrayList<Sheet>()
        z.xml("content.xml", object : H() {
            var name = ""; var rows = ArrayList<List<String>>(); var row = ArrayList<String>()
            var rowRep = 1; var cellRep = 1; var cell = StringBuilder(); var cut = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                when (q) {
                    "table:table" -> { name = a.getValue("table:name").orEmpty(); rows = ArrayList(); cut = false }
                    "table:table-row" -> { row = ArrayList(); rowRep = a.getValue("table:number-rows-repeated")?.toIntOrNull() ?: 1 }
                    "table:table-cell", "table:covered-table-cell" -> { cell = StringBuilder(); cellRep = a.getValue("table:number-columns-repeated")?.toIntOrNull() ?: 1 }
                    "text:p" -> { text.setLength(0); if (cell.isNotEmpty()) cell.append('\n') }
                }
            }
            override fun endElement(u: String?, l: String?, q: String) {
                when (q) {
                    "text:p" -> cell.append(text)
                    "table:table-cell", "table:covered-table-cell" -> repeat(minOf(cellRep, MAX_COLS - row.size)) { row.add(cell.toString()) }
                    "table:table-row" -> {
                        while (row.isNotEmpty() && row.last().isEmpty()) row.removeAt(row.size - 1)
                        // Sheets end with one empty row repeated a million times.
                        if (row.isNotEmpty() || rowRep < 1000) {
                            if (rows.size + rowRep > MAX_ROWS) cut = true
                            repeat(minOf(rowRep, MAX_ROWS - rows.size)) { rows.add(row) }
                        }
                    }
                    "table:table" -> {
                        while (rows.isNotEmpty() && rows.last().isEmpty()) rows.removeAt(rows.size - 1)
                        out.add(Sheet(name, rows, cut))
                    }
                }
            }
        })
        return out
    }

    /** The words of a page made by the readers above, one paragraph per line. */
    fun plain(html: String): String = html.replace(Regex("(?is)<(script|style|head)\\b.*?</\\1>"), "").replace(Regex("(?i)</(p|h\\d|div|tr|li|section|pre|blockquote)>|<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</t[dh]>"), "\t").replace(Regex("<[^>]*>"), "").replace("&emsp;", "\t").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }.replace("&amp;", "&")

    // ---- EPUB ----

    /** Entry paths of the chapters in reading order. */
    fun epubSpine(z: ZipFile): List<String> {
        var opf = ""
        z.xml("META-INF/container.xml", object : H() {
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                if (q.substringAfter(':') == "rootfile" && opf.isEmpty()) opf = a.getValue("full-path").orEmpty()
            }
        })
        val items = HashMap<String, String>(); val spine = ArrayList<String>()
        z.xml(opf, object : H() {
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                when (q.substringAfter(':')) {
                    "item" -> items[a.getValue("id").orEmpty()] = a.getValue("href").orEmpty()
                    "itemref" -> spine.add(a.getValue("idref").orEmpty())
                }
            }
        })
        val dir = opf.substringBeforeLast('/', "")
        return spine.mapNotNull { items[it] }.map { join(dir, java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8")) }.filter { z.getEntry(it) != null }
    }
}
