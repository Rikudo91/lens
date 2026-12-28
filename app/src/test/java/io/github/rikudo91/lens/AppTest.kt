package io.github.rikudo91.lens

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h850dp")
abstract class Screens {
    @get:Rule val ui = createEmptyComposeRule()
    protected val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    protected val dir = File(android.os.Environment.getExternalStorageDirectory().canonicalFile, "t").apply { mkdirs() }

    @Before fun start() { org.robolectric.shadows.ShadowEnvironment.addExternalDir("disk")
        // Every test gets new folders, but FileProvider remembers the first ones.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").run { isAccessible = true; (get(null) as MutableMap<*, *>).clear() }
        Library.init(app) }

    protected fun fx(n: String, to: String = n) = File(javaClass.getResource("/fx/$n")!!.toURI()).copyTo(File(dir, to))
    protected fun wait(t: String) = run {
        try { ui.waitUntil(6000) { ui.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { throw AssertionError("No \"$t\" on screen: " + ui.onAllNodes(isRoot()).fetchSemanticsNodes().size + " " + ui.onAllNodes(hasText("", true)).fetchSemanticsNodes().map { it.config.toString().take(160) }) }
    }
    protected fun view(f: File, type: String? = null) = ActivityScenario.launch<ViewerActivity>(Intent(app, ViewerActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), type))

    /** Simulated touches do not reach a second window such as a sheet, so press through accessibility. */
    protected fun SemanticsNodeInteraction.press() = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    protected fun fakeApp(name: String, type: String) {
        val pm = shadowOf(app.packageManager); val c = ComponentName("com.$name", "com.$name.Main")
        pm.addOrUpdateActivity(android.content.pm.ActivityInfo().apply { packageName = c.packageName; this.name = c.className; exported = true; nonLocalizedLabel = c.packageName; applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = c.packageName } })
        pm.addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("content"); addDataScheme("file"); addDataType(type) })
    }

}

/** Runs the real screens on a simulated phone. */
class AppTest : Screens() {
    @Test fun showsEachKind() {
        for ((n, text) in listOf("latin.txt" to "café", "a.xlsx" to "كتاب", "a.7z" to "Files inside: 1", "ar1256.txt" to "سطر ثان")) view(fx(n)).use { wait(text) }
    }
    @Test fun unknownFileShowsItsContents() {
        val f = File(dir, "odd.qqq").apply { writeBytes(ByteArray(300) { (it % 5).toByte() } + "Hidden words here".toByteArray() + ByteArray(50)) }
        view(f).use { wait("Hidden words here"); ui.onNodeWithText("Bytes").performClick(); wait("00000000") }
    }
    @Test fun damagedOfficeFileFallsBack() { view(File(dir, "bad.xlsx").apply { writeText("this is not a workbook") }).use { wait("this is not a workbook") } }
    @Test fun missingFileExplains() { view(File(dir, "gone.txt")).use { wait("couldn't be opened") } }

    @Test fun renameTagLabel() {
        val f = fx("latin.txt", "old.txt")
        view(f).use {
            wait("café"); ui.onNodeWithText("Manage").performClick(); wait("Add a tag")
            ui.onNodeWithText("Add a tag").performScrollTo().performTextInput("work"); ui.onNodeWithContentDescription("Add tag").press()
            ui.onNodeWithContentDescription("Green label").performScrollTo().press()
            ui.onNodeWithText("old").performScrollTo().performTextReplacement("new"); ui.onNodeWithText("Rename").performScrollTo().press()
            try { ui.waitUntil(6000) { File(dir, "new.txt").exists() } } catch (e: ComposeTimeoutException) {
                throw AssertionError("not renamed: " + ui.onAllNodes(hasText("", true)).fetchSemanticsNodes().map { n -> n.config.filter { it.key.name in setOf("Text", "EditableText", "Disabled") }.map { it.value } })
            }
            assertFalse(f.exists())
            ui.waitForIdle()
            val i = Library.data.items.single { it.path.endsWith("/new.txt") }
            assertEquals(listOf("work"), i.tags); assertEquals(4, i.label)
        }
    }

    @Test fun chosenAppOpensTheNextFileToo() {
        fakeApp("texty", "text/plain"); fakeApp("anything", "*/*")
        Library.setMainApp("txt", "com.anything/com.anything.Main")
        view(fx("latin.txt", "second.txt")).use {
            wait("Open in com.anything"); ui.onNodeWithText("Open in com.anything", substring = true).performClick(); ui.waitForIdle()
            val i = shadowOf(app).nextStartedActivity
            assertEquals("com.anything", i.component!!.packageName); assertEquals("content", i.data!!.scheme)
        }
    }

    @Test fun moveKeepsTagsAndNeverOverwrites() {
        val f = fx("latin.txt", "m.txt"); val to = File(dir, "sub").apply { mkdirs() }; File(to, "m.txt").writeText("mine")
        Library.opened(f.path, f.name, f.length(), "p1"); Library.update(f.path) { it.copy(tags = listOf("keep")) }
        val r = Files.move(app, f, to)
        assertEquals("m (2).txt", r.name); assertEquals("mine", File(to, "m.txt").readText())
        assertEquals(listOf("keep"), Library.data.items.single { it.path == r.path }.tags)
        // Another app moves it: the contents still identify it.
        val away = File(dir, "elsewhere.txt"); r.renameTo(away)
        assertEquals(listOf("keep"), Library.opened(away.path, away.name, 1, "p1").tags)
    }

    @Test fun lensAnswersForEverything() {
        val pm = app.packageManager
        for (t in listOf("image/png", "application/pdf", "application/x-something-odd", "application/octet-stream", null))
            assertTrue("$t", pm.queryIntentActivities(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/y.zzz"), t), 0).any { it.activityInfo.name.endsWith("ViewerActivity") })
    }

    @Test fun homeAndSetup() {
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("Recent"); ui.onNodeWithText("Make Lens the default").performClick(); wait("Photos (JPG)")
        }
    }
}

/**
 * In its own process (forkEvery = 1): after another test has destroyed a window with an open sheet,
 * the simulator never reports this one as idle. Alone it settles normally.
 */
class MainAppTest : Screens() {
    @Test fun mainAppCanBeChanged() {
        fakeApp("texty", "text/plain"); fakeApp("anything", "*/*")
        view(fx("latin.txt"), "text/plain").use {
            wait("Open in com.texty")
            ui.onNodeWithContentDescription("Other apps").performClick(); wait("Apps that accept any file")
            ui.onNodeWithContentDescription("Make com.anything", substring = true).press()
            wait("Open in com.anything")
            // Closing the sheet and carrying on in the same window must settle too.
            ui.onNodeWithText("com.texty").press(); ui.waitForIdle()
            assertEquals("com.texty", shadowOf(app).nextStartedActivity.component!!.packageName)
            ui.onNodeWithText("Tap an app", substring = true).assertDoesNotExist()
        }
    }
}
