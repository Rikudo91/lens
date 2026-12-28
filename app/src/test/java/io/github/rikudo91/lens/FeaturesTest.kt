package io.github.rikudo91.lens

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import com.tom_roush.pdfbox.pdmodel.PDDocument
import io.github.rikudo91.lens.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Search, compare, rules and language on the simulated phone. */
class FeatureScreensTest : Screens() {
    @Test fun searchInText() {
        val f = File(dir, "s.txt").apply { writeText((1..400).joinToString("\n") { if (it % 100 == 0) "line $it Needle" else "line $it" }) }
        view(f).use {
            wait("line 1"); ui.onNodeWithContentDescription("Search").performClick(); wait("Search in this file")
            ui.onNode(hasSetTextAction()).performTextInput("needle"); wait("1 of 4"); wait("line 100 Needle")
            ui.onNodeWithContentDescription("Next match").performClick(); wait("2 of 4"); wait("line 200 Needle")
            ui.onNodeWithContentDescription("Previous match").performClick(); ui.onNodeWithContentDescription("Previous match").performClick(); wait("4 of 4"); wait("line 400 Needle")
            ui.onNode(hasSetTextAction()).performTextReplacement("zzz"); wait("No matches")
        }
    }
    @Test fun searchInTable() { view(fx("new.xls")).use { wait("كتاب"); ui.onNodeWithContentDescription("Search").performClick(); ui.onNode(hasSetTextAction()).performTextInput("رقم 2998"); wait("1 of 1"); wait("نص طويل رقم 2998") } }

    @Test fun compareTwoFiles() {
        val a = File(dir, "a.txt").apply { writeText("same\nold line\nend") }; val b = File(dir, "b.txt").apply { writeText("same\nnew line\nend") }
        fun open(x: File, y: File) = ActivityScenario.launch<CompareActivity>(Intent(app, CompareActivity::class.java).setData(Uri.fromFile(x)).putExtra("second", Uri.fromFile(y).toString()))
        open(a, b).use { wait("− old line"); wait("+ new line"); ui.onNodeWithText("Side by side").performClick(); wait("b.txt") }
        open(a, a).use { wait("same words") }
        open(fx("SampleDoc.doc"), fx("a.docx")).use { wait("I am a test document"); wait("Big title") }
    }

    @Test fun arabicInterface() {
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("Open a file"); ui.onNodeWithText("العربية").performClick(); wait("فتح ملف"); wait("قواعد الترتيب")
            ui.onNodeWithText("English").performClick(); wait("Open a file")
        }
        Library.setArabic(true); view(fx("latin.txt")).use { wait("إدارة"); wait("نص  12 بايت") }
    }

    @Test fun rulesScreen() {
        val to = File(dir, "Bills").apply { mkdirs() }; File(dir, "x bill.pdf").writeText("1"); File(dir, "other.pdf").writeText("2"); File(to, "x bill.pdf").writeText("old")
        Library.setRule(Rule(1, listOf("pdf"), "bill", from = dir.path, to = to.path))
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("Sorting rules"); ui.onNodeWithText("Sorting rules").performClick(); wait("name has \"bill\"")
            ui.onNodeWithText("New rule").performClick(); wait("Fill in at least one"); ui.onNodeWithContentDescription("Back").performClick(); wait("See files")
        }
        // The buttons need Android's file permission, so the moving itself is checked directly.
        val m = Rules.matches(Library.data.rules.single()); assertEquals(listOf("x bill.pdf"), m.map { it.name })
        val now = Files.move(app, m[0], to); assertEquals("x bill (2).pdf", now.name); assertEquals("old", File(to, "x bill.pdf").readText())
        Files.moveTo(app, now, m[0]); assertTrue(m[0].exists() && !now.exists())
    }
}

class FeaturesTest : Screens() {
    @Test fun pdfPages() {
        val a = fx("three.pdf"); val b = fx("two.pdf"); val out = File(dir, "out.pdf")
        PdfPages.write(app, listOf(PageRef(b, 1), PageRef(a, 2), PageRef(a, 0)), out)
        val t = ArrayList<PageText>(); PdfText.read(app, out) { _, p -> t.add(p); true }
        assertEquals(listOf("two.pdf page 2", "three.pdf page 3", "three.pdf page 1"), t.map { it.text.trim().removeSuffix(" Findable Word") })
        assertEquals(3, PDDocument.load(a).use { it.numberOfPages })
        assertEquals(listOf(2), ArrayList<Int>().also { l -> PdfText.read(app, a, 2) { i, _ -> l.add(i); true } })
    }
    @Test fun pdfSearchPlace() {
        var p: PageText? = null; PdfText.read(app, fx("three.pdf")) { _, x -> p = x; false }
        val h = p!!.find(fold("findable word")); assertEquals(1, h.size); assertTrue(p!!.find(fold("absent")).isEmpty())
        val l = h[0].minOf { it.l } * 300; val r = h[0].maxOf { it.r } * 300; val top = h[0].minOf { it.t } * 400; val bottom = h[0].maxOf { it.b } * 400
        // Drawn at x = 50, 300 up from the bottom of a 300 x 400 page; Helvetica 12.
        val before = 50 + 12 * .5f * 15; assertTrue("left $l", l > before - 15 && l < before + 25); assertTrue("right $r", r > l + 55 && r < l + 95)
        assertTrue("$top..$bottom", top > 85 && top < 97 && bottom >= 99 && bottom < 107)
    }
    @Test fun pageOrder() {
        val l = PageList(listOf(1, 2, 3, 4, 5)); l.toggle(3); l.toggle(4)
        l.earlier(); assertEquals(listOf(1, 3, 4, 2, 5), l.pages); l.earlier(); l.earlier(); assertEquals(listOf(3, 4, 1, 2, 5), l.pages)
        l.later(); assertEquals(listOf(1, 3, 4, 2, 5), l.pages); l.delete(); assertEquals(listOf(1, 2, 5), l.pages); assertTrue(l.chosen.isEmpty())
        l.undo(); assertEquals(listOf(1, 3, 4, 2, 5), l.pages); repeat(9) { l.undo() }; assertEquals(listOf(1, 2, 3, 4, 5), l.pages)
    }
    @Test fun removesLocation() {
        val f = fx("gps.jpg"); val place = Location.of(f)!!; assertEquals(33.8833, place[0], .001); assertEquals(35.5, place[1], .001)
        val s = Location.strip(app, Files.fromFile(app, f, null))
        assertNull(Location.of(s)); assertFalse(Location.traces(s)); assertEquals("TestCam", ExifInterface(s).getAttribute(ExifInterface.TAG_MAKE)); assertNotNull("original untouched", Location.of(f))
        assertTrue("motion photo", Location.traces(File(dir, "m.jpg").apply { writeBytes(s.readBytes() + "\u00a9xyz+33.8+035.5/".toByteArray(Charsets.ISO_8859_1)) }))
    }
    @Test fun ruleConditions() {
        val i = Item("/a/X.PDF", "X.PDF", tags = listOf("Invoice"), label = 2)
        assertTrue(Rules.fits(Rule(1, listOf("pdf"), tag = "invoice", label = 2, to = "/b"), i.name, i)); assertFalse(Rules.fits(Rule(1, listOf("pdf"), tag = "invoice", to = "/b"), i.name, null))
        assertFalse("empty rule takes nothing", Rules.fits(Rule(1, to = "/b"), i.name, i)); assertEquals(listOf("pdf", "docx", "jpg"), Rules.parseExts(".PDF, docx *.jpg"))
    }
    @Test fun oldSettingsStillLoad() {
        val d = kotlinx.serialization.json.Json.decodeFromString<Data>("""{"items":[{"path":"/a","name":"a","tags":["t"]}],"mainApp":{"pdf":"x/y"}}""")
        assertEquals("t", d.items[0].tags[0]); assertFalse(d.arabic)
    }
    @Test fun everythingIsTranslated() {
        val src = File("src/main/java").walk().filter { it.extension == "kt" }.map { it.readText() }.toList(); assertTrue(src.size > 15)
        val used = src.flatMap { Regex("""tr\((?:if \([^"]*\) )?"((?:[^"\\]|\\.)*)"(?: else "((?:[^"\\]|\\.)*)")?""").findAll(it).flatMap { m -> m.groupValues.drop(1) }.filter { it.isNotEmpty() } }.map { it.replace("\\\"", "\"").replace("\\\\", "\\") }
        val all = used + Kind.entries.map { it.label } + io.github.rikudo91.lens.ui.LabelNames + Defaults.types.map { it.title }
        val same = setOf("PDF", "EPUB", "SVG", "JSON", "Markdown", "Word", "Excel")
        assertTrue(used.size > 150); assertEquals(emptyList<String>(), all.filter { it !in Arabic.words && it !in same }.distinct())
        for ((e, a) in Arabic.words) assertEquals(e, Regex("\\{\\d}").findAll(e).map { it.value }.toSet(), Regex("\\{\\d}").findAll(a).map { it.value }.toSet())
    }
}
