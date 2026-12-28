package io.github.rikudo91.lens

import io.github.rikudo91.lens.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs

class ParsersTest {
    private fun fx(n: String) = File(javaClass.getResource("/fx/$n")!!.toURI())
    private fun kind(n: String, mime: String? = null) = Kinds.detect(n, mime, fx(n).inputStream().use { s -> ByteArray(8192).let { b -> b.copyOf(s.read(b)) } })

    /** Colour at x,y of the 100x70 reference, as opaque ARGB. */
    private fun ref(n: String): (Int, Int) -> Int = fx(n).readBytes().let { b -> { x, y -> val i = (y * 100 + x) * 3; (255 shl 24) or ((b[i].toInt() and 255) shl 16) or ((b[i + 1].toInt() and 255) shl 8) or (b[i + 2].toInt() and 255) } }

    private fun same(p: Pixels, name: String, tol: Int = 0) {
        val r = ref(name)
        assertEquals(100, p.w); assertEquals(70, p.h)
        for (y in 0 until 70) for (x in 0 until 100) for (s in listOf(0, 8, 16, 24)) {
            val a = (p.argb[y * 100 + x] shr s) and 255; val b = (r(x, y) shr s) and 255
            assertTrue("$x,$y shift $s: $a vs $b", abs(a - b) <= tol)
        }
    }

    @Test fun tiff() {
        for (n in listOf("raw", "lzw", "deflate", "pack", "pred")) same(Tiff.read(fx("t_$n.tif")), "ref.rgb")
        same(Tiff.read(fx("t_pal.tif")), "t_pal_ref.rgb", 1)
        assertEquals(100, Tiff.read(fx("t_gray.tif")).w)
        assertTrue(Tiff.read(fx("t_bw.tif")).argb.toSet().all { it == -1 || it == 0xff000000.toInt() })
    }
    @Test fun tiffLong() { // enough data for every LZW code width
        val p = Tiff.read(fx("t_big.tif")); val r = ref("ref.rgb")
        assertEquals(900, p.w)
        for (y in 0 until p.h) for (x in 0 until p.w) assertEquals(r(x % 100, y % 70), p.argb[y * p.w + x])
    }
    @Test fun psd() { same(Psd.read(fx("a.psd")), "ref.rgb"); assertEquals(70, Psd.read(fx("gray.psd")).h) }

    @Test fun hiddenPreviews() {
        val png = fx("x.png").readBytes()
        assertArrayEquals(png, Embedded.find(fx("mystery.xyz")))
        assertArrayEquals(fx("blob.jpg").readBytes(), Embedded.find(fx("mystery2.xyz")))
        assertArrayEquals(png, Embedded.find(fx("art.procreate")))
        assertNull(Embedded.find(fx("ar1256.txt")))
    }

    @Test fun kinds() {
        assertEquals(Kind.TIFF, kind("t_lzw.tif")); assertEquals(Kind.PSD, kind("a.psd")); assertEquals(Kind.ART, kind("art.procreate"))
        assertEquals(Kind.SHEET, kind("a.xlsx")); assertEquals(Kind.DOC, kind("a.docx")); assertEquals(Kind.ARCHIVE, kind("a.7z")); assertEquals(Kind.ARCHIVE, kind("a.tar.xz"))
        assertEquals(Kind.TEXT, kind("ar1256.txt")); assertEquals(Kind.UNKNOWN, kind("mystery.xyz"))
        assertEquals("wrong extension", Kind.PDF, Kinds.detect("scan.jpg", "image/jpeg", "%PDF-1.4".toByteArray()))
        assertEquals("no extension", Kind.TEXT, Kinds.detect("README", null, "hello there".toByteArray()))
        assertEquals("binary called txt", Kind.UNKNOWN, Kinds.detect("a.txt", "text/plain", ByteArray(100) { (it % 7).toByte() }))
        assertEquals(Kind.TEXT, Kinds.detect("app.ts", "video/mp2t", "const a = 1".toByteArray()))
        assertEquals(Kind.IMAGE, Kinds.detect("DSC1.NEF", null, "MM\u0000*".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test fun excel() {
        val s = Office.sheets(fx("a.xlsx"))
        assertEquals(listOf("Sales", "Second"), s.map { it.name })
        assertEquals(listOf("كتاب", "2026-03-01", "0.3", "TRUE"), s[0].rows[1])
        assertEquals("far", s[0].rows[4][5]); assertEquals("2026-12-28 14:30", s[0].rows[5][0]); assertEquals("7", s[1].rows[0][0])
    }
    @Test fun ods() { val s = Office.sheets(fx("a.ods")).single(); assertEquals(listOf(listOf("a", "b"), listOf("1", "مرحبا")), s.rows) }
    @Test fun word() {
        val h = Office.docToHtml(fx("a.docx"), "docx")
        for (x in listOf("<h1 dir=auto>Big title</h1>", "Plain &lt;b&gt; &amp; <b>bold</b>", "مرحبا بالعالم", "<td><p dir=auto>left</p></td>")) assertTrue("$x in $h", x in h)
        val img = Regex("src=\"$ZIP_BASE([^\"]+)").find(h)!!.groupValues[1]
        ZipFile(fx("a.docx")).use { assertNotNull(it.getEntry(img)) }
        assertTrue("<h1 dir=auto>Odt title</h1><p dir=auto>Odt &amp; text</p>" in Office.docToHtml(fx("a.odt"), "odt"))
    }
    @Test fun rtf() = assertEquals("Hi café مر\nnext {x}", Office.rtf("{\\rtf1\\ansi\\ansicpg1252{\\fonttbl{\\f0 Arial;}}{\\*\\generator X;}Hi caf\\'e9 \\u1605?\\u1585?\\par next \\{x\\}}".toByteArray()))
    @Test fun slides() {
        val h = Office.slidesToHtml(fx("a.pptx"))
        assertTrue("<h2 dir=auto>Slide one</h2>" in h && "Body text" in h && "<img" in h)
        assertTrue("slide 10 after 9", h.indexOf("Slide 10<") > h.indexOf("Slide 9<"))
    }
    @Test fun epub() = ZipFile(fx("a.epub")).use { assertEquals(listOf("OEBPS/text/one x.xhtml", "OEBPS/text/two.xhtml"), Office.epubSpine(it)) }

    @Test fun archives() {
        for (n in listOf("a.tar.gz", "a.tar.xz", "a.7z", "a.zip")) {
            assertTrue(n, Archives.list(fx(n)).any { it.path == "dir/in.txt" && it.size == 12L })
            assertEquals(n, "hello inside", ByteArrayOutputStream().also { Archives.extract(fx(n), "dir/in.txt", it) }.toString())
        }
        assertTrue(Archives.list(fx("a.zip")).any { it.path == "ملف.txt" })
        val one = Archives.list(fx("one.log.gz")).single(); assertEquals("one.log", one.path)
        assertEquals("just one", ByteArrayOutputStream().also { Archives.extract(fx("one.log.gz"), one.path, it) }.toString())
    }

    @Test fun text() {
        assertEquals("هذا نص عربي قديم\nسطر ثان", TextDecode.decode(fx("ar1256.txt").readBytes()))
        assertEquals("café déjà vu", TextDecode.decode(fx("latin.txt").readBytes()))
        assertEquals("cut character", "aم", TextDecode.decode("aمم".toByteArray().dropLast(1).toByteArray()))
        assertEquals("{\n  \"a\": [\n    1,\n    \"x,{\"\n  ],\n  \"b\": {}\n}", TextDecode.prettyJson("{\"a\":[1,\"x,{\"],\"b\":{ }}"))
        assertEquals(listOf(listOf("a", "b;c", "d\"e"), listOf("1", "", "x\ny")), TextDecode.csv("a;\"b;c\";\"d\"\"e\"\n1;;\"x\ny\"\n"))
        val s = TextDecode.strings(byteArrayOf(1, 2) + "Hello world".toByteArray() + byteArrayOf(0, 3) + "سلام عليكم".toByteArray(Charsets.UTF_16LE) + byteArrayOf(9, 9, 1))
        assertEquals(listOf("Hello world", "سلام عليكم"), s)
    }
    @Test fun markdown() {
        val h = Markdown.toHtml("# T\n\nsome **bold** and `a*b*`\n- [x] done\n\n|a|b|\n|-|-|\n|1|2|\n\n```\n<x>\n```")
        for (x in listOf("<h1 dir=auto>T</h1>", "<b>bold</b>", "<code>a*b*</code>", "☑ done", "<th dir=auto>a</th>", "<td dir=auto>2</td>", "<pre dir=ltr>&lt;x&gt;")) assertTrue("$x in $h", x in h)
    }
    @Test fun paths() {
        assertEquals("/storage/emulated/0/A/b.pdf", Files.normalize("/mnt/user/0/emulated/0/A/b.pdf"))
        assertEquals("/storage/emulated/0/x", Files.normalize("/data/media/0/x"))
        assertEquals("/storage/1A2B-3C4D/x", Files.normalize("/mnt/media_rw/1A2B-3C4D/x"))
        assertNotNull(Files.nameProblem("a/b")); assertNull(Files.nameProblem("كتاب 1.pdf")); assertEquals("a_b", Files.safeName("a/b"))
        val d = File.createTempFile("lens", "").apply { delete(); mkdirs() }; File(d, "p.jpg").createNewFile()
        assertEquals("p (2).jpg", Files.free(d, "p.jpg").name); d.deleteRecursively()
    }

    @Test fun oldExcel() {
        val s = Office.sheets(fx("new.xls")).single()
        assertEquals("ورقة", s.name); assertEquals(listOf("كتاب", "1.5", "42", "TRUE"), s.rows[0]); assertEquals("2026-03-01", s.rows[1][0])
        for (i in 0 until 3000) assertEquals((if (i % 2 == 1) "long text number " else "نص طويل رقم ") + i, s.rows[i + 2][0])
        val real = Office.sheets(fx("SampleSS.xls")); println(real.map { it.name to it.rows.take(4) }); assertEquals(listOf("First Sheet", "Sheet Number 2", "Sheet3"), real.map { it.name })
        println(Office.sheets(fx("DateFormats.xls")).map { it.rows.take(6) })
    }
    @Test fun oldWord() { val t = Office.plain(Office.docToHtml(fx("SampleDoc.doc"), "doc")); println(t); assertTrue(t.startsWith("I am a test document\nThis is page 1\nI am Calibri (Body) in font size 11\n") && "This is page two" in t && "Test Document" !in t) }
    @Test fun oldPowerPoint() {
        val a = OldOffice.ppt(fx("basic_test_ppt_file.ppt")); println(a); assertEquals(2, a.size); assertEquals("This is a test title", a[0][0]); assertTrue(a.flatten().none { "master" in it.lowercase() || "notes" in it })
        val b = OldOffice.ppt(fx("with_textbox.ppt")); println(b); assertTrue("Hello, World!!!" in b[0] && "I am just a poor boy" in b[0])
    }
    @Test fun rar() {
        for (n in listOf("rar4.rar", "rar5.rar", "rar5-solid.rar", "unicode.rar", "m3-plain-128k.rar")) {
            val l = Archives.list(fx(n)); println(n + l.map { it.path to it.size }); assertTrue(l.isNotEmpty())
            for (e in l.filter { !it.dir }) assertEquals("$n ${e.path}", e.size, ByteArrayOutputStream().also { Archives.extract(fx(n), e.path, it) }.size().toLong())
        }
        assertEquals(Kind.ARCHIVE, kind("rar5.rar")); assertEquals(Kind.SHEET, kind("new.xls")); assertEquals(Kind.HTML, Kinds.detect("bank.xls", null, "<table><tr>".toByteArray()))
        assertThrows(Exception::class.java) { Archives.extract(fx("rar5-password-junrar.rar"), Archives.list(fx("rar5-password-junrar.rar"))[0].path, ByteArrayOutputStream()) }
    }
    @Test fun meshes() {
        for (n in listOf("bin.stl", "text.stl")) { val m = Meshes.read(fx(n)); assertEquals(n, 2, m.triangles); assertArrayEquals(n, floatArrayOf(0f, 0f, 0f, 10f, 20f, 30f), m.box, 0f) }
        assertEquals(3, Meshes.read(fx("a.obj")).triangles)
        val m = Meshes.read(fx("a.3mf")); assertEquals(2, m.triangles); assertArrayEquals(floatArrayOf(0f, 0f, 100f, 12f, 4f, 106f), m.box, 0f)
        assertEquals(Kind.MODEL, kind("a.3mf")); assertEquals(Kind.MODEL, kind("text.stl"))
    }
    @Test fun search() {
        fun hits(s: String, q: String) = fold(s).find(fold(q)).map { s.substring(it) }
        assertEquals(listOf("Café", "CAFE"), hits("Café and CAFE", "cafe"))
        assertEquals(listOf("الكِتَابُ"), hits("هذا الكِتَابُ جديد", "الكتاب")); assertEquals(listOf("أحمد", "احمد"), hits("أحمد و احمد", "احمد"))
        assertEquals("shaped letters from PDFs", listOf("\uFEFB"), hits("x\uFEFBy", "لا")); assertEquals(listOf("two\n  words"), hits("two\n  words here", "two words"))
        assertEquals(emptyList<String>(), hits("abc", " "))
    }
    @Test fun diff() {
        val r = java.util.Random(4)
        repeat(300) { // rebuilding both sides from the result proves nothing is lost
            val a = List(r.nextInt(30)) { "${r.nextInt(6)}" }; val b = List(r.nextInt(30)) { "${r.nextInt(6)}" }; val d = Diff.lines(a, b)
            assertEquals(a, d.filter { it.change != Change.ADDED }.map { it.text }); assertEquals(b, d.filter { it.change != Change.REMOVED }.map { it.text })
        }
        assertEquals("sAsRss", Diff.lines(listOf("a", "b", "x", "c", "d"), listOf("a", "n", "b", "c", "d")).joinToString("") { when (it.change) { Change.SAME -> "s"; Change.ADDED -> "A"; else -> "R" } })
    }
}
