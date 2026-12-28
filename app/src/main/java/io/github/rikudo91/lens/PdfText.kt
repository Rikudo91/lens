package io.github.rikudo91.lens

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import io.github.rikudo91.lens.core.*
import java.io.File
import java.io.StringWriter

/** Left, top, right, bottom as fractions of the page. */
class Spot(val l: Float, val t: Float, val r: Float, val b: Float)

/** The words of one page and where they are. */
class PageText(val text: String, private val words: List<Word>) {
    class Word(val at: IntRange, val spot: Spot, val letters: List<Spot>?)
    private val folded by lazy { fold(text) }

    fun find(q: Folded): List<List<Spot>> = folded.find(q).map { hit ->
        words.filter { it.at.first <= hit.last && it.at.last >= hit.first }.map { w ->
            val k = w.letters ?: return@map w.spot
            val a = k[maxOf(hit.first, w.at.first) - w.at.first]; val z = k[minOf(hit.last, w.at.last) - w.at.first]
            Spot(a.l, minOf(a.t, z.t), z.r, maxOf(a.b, z.b))
        }
    }
}

object PdfText {
    /** Calls [page] for each page in turn from [first] on, until it returns false. */
    fun read(c: Context, f: File, first: Int = 0, page: (Int, PageText) -> Boolean) {
        PDFBoxResourceLoader.init(c.applicationContext)
        PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly()).use { d ->
            for (i in first until d.numberOfPages) {
                val text = StringBuilder(); val words = ArrayList<PageText.Word>(); val p = d.getPage(i)
                val turned = p.rotation % 180 != 0
                val w = if (turned) p.cropBox.height else p.cropBox.width; val h = if (turned) p.cropBox.width else p.cropBox.height
                val s = object : PDFTextStripper() {
                    override fun writeString(t: String, pos: MutableList<TextPosition>) {
                        if (t.isEmpty()) return
                        val spots = pos.map { Spot(it.xDirAdj / w, (it.yDirAdj - it.heightDir * 1.25f) / h, (it.xDirAdj + it.widthDirAdj) / w, (it.yDirAdj + it.heightDir * .3f) / h) }
                        val all = if (spots.isEmpty()) return else Spot(spots.minOf { it.l }, spots.minOf { it.t }, spots.maxOf { it.r }, spots.maxOf { it.b })
                        // Right-to-left words come reversed, so there the whole word is marked.
                        val exact = t.length == spots.size && t.none { it.code in 0x590..0x8ff || it.code >= 0xfb1d }
                        words.add(PageText.Word(text.length until text.length + t.length, all, if (exact) spots else null)); text.append(t)
                    }
                    override fun writeWordSeparator() { text.append(' ') }
                    override fun writeLineSeparator() { text.append('\n') }
                }
                s.sortByPosition = true; s.startPage = i + 1; s.endPage = i + 1
                runCatching { s.writeText(d, StringWriter()) } // one bad page should not end the search
                if (!page(i, PageText(text.toString(), words))) return
            }
        }
    }
}

/** The words of a file, for comparing two of them; null when it has none. */
object Words {
    val kinds = setOf(Kind.TEXT, Kind.MARKDOWN, Kind.HTML, Kind.CSV, Kind.SVG, Kind.DOC, Kind.SLIDES, Kind.SHEET, Kind.EPUB, Kind.PDF)

    fun of(c: Context, f: LensFile): List<String>? {
        val file = f.file ?: return null
        val s = when (f.kind) {
            Kind.TEXT, Kind.MARKDOWN, Kind.CSV, Kind.SVG -> TextDecode.decode(file.readBytes()).let { if (f.ext == "json") TextDecode.prettyJson(it) else it }
            Kind.HTML -> Office.plain(TextDecode.decode(file.readBytes()))
            Kind.DOC -> Office.plain(Office.docToHtml(file, f.ext))
            Kind.SLIDES -> Office.plain(Office.slidesToHtml(file))
            Kind.SHEET -> Office.sheets(file).joinToString("\n") { s -> "[${s.name}]\n" + s.rows.joinToString("\n") { it.joinToString("\t") } }
            Kind.EPUB -> java.util.zip.ZipFile(file).use { z -> Office.epubSpine(z).joinToString("\n") { Office.plain(z.getInputStream(z.getEntry(it)).use { s -> TextDecode.decode(s.readBytes()) }) } }
            Kind.PDF -> StringBuilder().also { o -> PdfText.read(c, file) { _, t -> o.append(t.text).append('\n'); true } }.toString()
            else -> return null
        }
        return s.replace("\r\n", "\n").split('\n').map { it.trimEnd() }.let { l -> if (f.kind == Kind.TEXT) l else l.filter { it.isNotBlank() } }.takeIf { l -> l.any { it.isNotBlank() } }
    }
}
