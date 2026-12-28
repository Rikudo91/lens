package io.github.rikudo91.lens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rikudo91.lens.core.Kind
import io.github.rikudo91.lens.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Moving pages by hand, kept apart from the screen so it can be tested. */
class PageList<T>(start: List<T>) {
    var pages by mutableStateOf(start); private set
    var chosen by mutableStateOf(emptySet<T>())
    private val past = ArrayList<List<T>>()
    var steps by mutableIntStateOf(0); private set

    fun set(to: List<T>) { if (to == pages) return; past.add(pages); steps = past.size; pages = to; chosen = chosen.filter { it in to }.toSet() }
    fun undo() { if (past.isNotEmpty()) { pages = past.removeAt(past.size - 1); steps = past.size; chosen = chosen.filter { it in pages }.toSet() } }
    fun toggle(p: T) { chosen = if (p in chosen) chosen - p else chosen + p }
    fun delete() = set(pages.filter { it !in chosen })
    /** Selected pages move one place together and stop at the ends. */
    fun earlier() = set(pages.toMutableList().also { l -> for (i in 1 until l.size) if (l[i] in chosen && l[i - 1] !in chosen) l[i] = l[i - 1].also { _ -> l[i - 1] = l[i] } })
    fun later() = set(pages.toMutableList().also { l -> for (i in l.size - 2 downTo 0) if (l[i] in chosen && l[i + 1] !in chosen) l[i] = l[i + 1].also { _ -> l[i + 1] = l[i] } })
}

class PagesActivity : ComponentActivity() {
    private val docs = HashMap<File, PdfRenderer>(); private val lock = Mutex()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge(); Library.init(this)
        val uri = intent.data ?: return finish()
        setContent { LensTheme { Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) {
            val r by produceState<Result<Pair<LensFile, List<PageRef>>>?>(null) { value = withContext(Dispatchers.IO) { runCatching { Files.open(this@PagesActivity, uri, "application/pdf").let { it to load(it) } } } }
            val v = r
            if (v == null) Busy() else v.fold({ Editor(it.first, it.second) }) { Message(tr("That PDF can't be opened. It may have a password.")) { Button({ finish() }) { Text(tr("Back")) } } }
        } } } }
    }

    override fun onDestroy() { super.onDestroy(); Thread { kotlinx.coroutines.runBlocking { lock.withLock { docs.values.forEach { it.close() }; docs.clear() } } }.start() }

    private suspend fun load(f: LensFile): List<PageRef> {
        if (f.kind != Kind.PDF || f.file == null) throw IOException(tr("That file is not a PDF."))
        return lock.withLock {
            val d = docs.getOrPut(f.file) { try { PdfRenderer(ParcelFileDescriptor.open(f.file, ParcelFileDescriptor.MODE_READ_ONLY)) } catch (e: Exception) { throw IOException(tr("That PDF can't be opened. It may have a password.")) } }
            List(d.pageCount) { PageRef(f.file, it) }
        }
    }

    private suspend fun thumb(p: PageRef): Bitmap? = withContext(Dispatchers.IO) { lock.withLock {
        docs[p.file]?.openPage(p.index)?.use { g -> Bitmap.createBitmap(300, (300L * g.height / g.width).toInt().coerceIn(1, 1200), Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); g.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
    } }

    /** What to do once a folder is known. */
    private class Job(val run: (File) -> String)

    @Composable private fun Editor(f: LensFile, first: List<PageRef>) {
        val list = remember { PageList(first) }; val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }; var made by remember { mutableStateOf<File?>(null) }
        var asking by remember { mutableStateOf<Job?>(null) }; var menu by remember { mutableStateOf(false) }
        val stem = f.name.removeSuffix(".pdf").removeSuffix(".PDF")

        fun go(j: Job, dir: File) { busy = true; note = null; made = null; scope.launch { withContext(Dispatchers.IO) { runCatching { j.run(dir) } }.onSuccess { note = it }.onFailure { made = null; note = it.message ?: tr("That didn't work.") }; busy = false } }
        // Beside the original when it has a folder, otherwise wherever the person says.
        fun start(j: Job) { val home = if (f.real && f.file!!.parentFile!!.canWrite()) f.file.parentFile else null; if (home != null) go(j, home) else asking = j }
        fun one(pages: List<PageRef>, name: String) { if (pages.isEmpty()) note = tr("A PDF needs at least one page.") else start(Job { dir ->
            val tmp = File.createTempFile("pages", ".pdf", cacheDir); PdfPages.write(this, pages, tmp); Files.keep(this, tmp, dir, name).also { made = it }.let { tr("Saved: {0}", it.name) }
        }) }
        val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { busy = true; note = null; scope.launch {
            withContext(Dispatchers.IO) { runCatching { load(Files.open(this@PagesActivity, u, null)) } }.onSuccess { list.set(list.pages + it) }.onFailure { note = it.message }; busy = false
        } } }

        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
                Column(Modifier.weight(1f)) { Text(tr("Pages"), style = MaterialTheme.typography.titleMedium); Text(shortName(f.name), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                TextButton({ list.undo() }, enabled = list.steps > 0) { Text(tr("Undo")) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("More")) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(tr("Add a PDF…")) }, { menu = false; add.launch(arrayOf("application/pdf")) })
                        DropdownMenuItem({ Text(tr("Save selected pages as a new PDF")) }, { menu = false; one(list.pages.filter { it in list.chosen }, "$stem.pdf") }, enabled = list.chosen.isNotEmpty())
                        DropdownMenuItem({ Text(tr("Save every page as its own PDF")) }, { menu = false; val all = list.pages; start(Job { dir ->
                            val to = Files.free(dir, stem).apply { mkdirs() }
                            all.forEachIndexed { i, p -> val t = File.createTempFile("page", ".pdf", cacheDir); PdfPages.write(this@PagesActivity, listOf(p), t); Files.keep(this@PagesActivity, t, to, "$stem ${"${i + 1}".padStart("${all.size}".length, '0')}.pdf") }
                            tr("{0} files saved in {1}", all.size, to.name)
                        }) }, enabled = list.pages.isNotEmpty())
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(note ?: if (list.chosen.isEmpty()) tr("Tap pages to select them.") else tr("Selected: {0}", list.chosen.size), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                made?.let { m -> TextButton({ startActivity(Intent(this@PagesActivity, ViewerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(m))) }) { Text(tr("Open")) } }
            }
            LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(list.pages.size, { System.identityHashCode(list.pages[it]) }) { i ->
                    val p = list.pages[i]; val on = p in list.chosen
                    val b by produceState<Bitmap?>(null, p) { value = runCatching { thumb(p) }.getOrNull() }
                    val say = tr(if (on) "Page {0}, selected" else "Page {0}", i + 1)
                    Column(Modifier.clickable { note = null; list.toggle(p) }.semantics { contentDescription = say }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.72f).background(Color.White).border(if (on) 4.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                            b?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit) }
                        }
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (list.chosen.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ list.earlier() }, Modifier.weight(1f)) { Text(tr("Earlier")) }
                OutlinedButton({ list.later() }, Modifier.weight(1f)) { Text(tr("Later")) }
                OutlinedButton({ list.delete() }, Modifier.weight(1f)) { Text(tr("Delete")) }
            }
            Button({ one(list.pages, "$stem.pdf") }, Modifier.fillMaxWidth().padding(12.dp), enabled = !busy && list.steps > 0) { Text(tr("Save as a new PDF")) }
        }
        asking?.let { j -> FolderPicker(tr("Save here"), { asking = null }) { d -> asking = null; go(j, d) } }
    }
}
