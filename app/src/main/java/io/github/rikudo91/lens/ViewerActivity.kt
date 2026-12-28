package io.github.rikudo91.lens

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.rikudo91.lens.core.Kind
import io.github.rikudo91.lens.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ViewerActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        enableEdgeToEdge()
        Library.init(this)
        val shared = if (intent.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else intent.data
        val sample = shared?.authority == "$packageName.files" && shared.pathSegments.getOrNull(1) == "setup"
        setContent { LensTheme { Surface(Modifier.fillMaxSize()) {
            when {
                sample -> Message(tr("Lens opened this type of file."), tr("If you chose \"Always\", this type is done. Go back for the next one.")) { Button({ finish() }) { Text(tr("Back to the list")) } }
                shared == null -> Message(tr("Nothing to show."), tr("The other app shared text or a link, not a file."))
                else -> Viewer(shared)
            }
        } } }
    }

    @Composable private fun Viewer(first: Uri) {
        var uri by remember { mutableStateOf(first) }
        var access by remember { mutableStateOf(Files.hasAccess()) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = Files.hasAccess() }
        val opened by produceState<Result<LensFile>?>(null, uri, access) {
            // Keep showing the file while it is looked up again under its new name.
            val hint = if (uri == first) intent.type else null
            value = withContext(Dispatchers.IO) { runCatching { Files.open(this@ViewerActivity, uri, hint).also { Library.opened(it.key, it.name, it.size, it.print) } } }
        }
        val r = opened
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            val f = r?.getOrNull()
            if (f != null) Shown(f) { uri = Uri.fromFile(it) }
            else {
                IconButton({ finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
                if (r == null) Busy() else Message(tr("This file couldn't be opened."), r.exceptionOrNull()?.message.orEmpty()) { if (!access) Button({ askAccess(this@ViewerActivity) }) { Text(tr("Allow file access")) } }
            }
        }
    }

    @Composable private fun ColumnScope.Shown(f: LensFile, changed: (File) -> Unit) {
        val item = Library.data.items.firstOrNull { it.path == f.key } ?: Item(f.key, f.name)
        val apps by produceState<List<Target>?>(null, f) { value = withContext(Dispatchers.IO) { OpenWith.targets(this@ViewerActivity, f) } }
        var manage by remember { mutableStateOf(false) }
        var viewAs by remember(f) { mutableStateOf("auto") }
        val find = remember(f) { Finder() }
        var convert by remember { mutableStateOf(false) }; var place by remember { mutableStateOf<DoubleArray?>(null) }; val scope = rememberCoroutineScope()
        androidx.activity.compose.BackHandler(find.open) { find.close() }
        val wide = LocalConfiguration.current.screenWidthDp >= 700

        val buttons: @Composable (Modifier) -> Unit = { m ->
            Row(m, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                OpenButton(f, apps, if (wide) Modifier.width(300.dp) else Modifier.weight(1f))
                OutlinedButton({ manage = true }, Modifier.height(46.dp), contentPadding = PaddingValues(16.dp, 0.dp)) { Text(tr("Manage")) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.label > 0) Box(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(LabelColors[item.label]))
                    Text(shortName(f.name, if (wide) 60 else 30), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text((listOf(tr(f.kind.label), Files.sizeText(f.size)) + item.tags.map { "#$it" }).joinToString("  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (wide) buttons(Modifier)
            if ((f.kind in Finder.kinds || viewAs == "text") && viewAs != "bytes" && viewAs != "inside" && f.file != null) IconButton({ if (find.open) find.close() else find.open = true }) { Icon(Icons.Default.Search, tr("Search")) }
            More(f, viewAs, { viewAs = it }, { convert = true }) {
                // Photos may carry the place they were taken.
                if (f.kind != Kind.IMAGE || f.file == null) OpenWith.shareSheet(this@ViewerActivity, f)
                else scope.launch { val p = withContext(Dispatchers.IO) { Location.of(f.file) }; if (p == null) OpenWith.shareSheet(this@ViewerActivity, f) else place = p }
            }
        }
        if (!wide) buttons(Modifier.fillMaxWidth().padding(12.dp, 0.dp, 12.dp, 10.dp))
        if (find.open) FindBar(find)
        HorizontalDivider()
        CompositionLocalProvider(LocalFinder provides find) { Box(Modifier.weight(1f).fillMaxWidth()) {
            key(f, viewAs) {
                val open: (File) -> Unit = { startActivity(Intent(this@ViewerActivity, ViewerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Files.share(this@ViewerActivity, it))) }
                when (viewAs) {
                    "text" -> Preview(f, Kind.TEXT, open)
                    "bytes" -> Raw(f, tr("The file's raw contents."), hexFirst = true)
                    "inside" -> Preview(f, Kind.ARCHIVE, open)
                    else -> Preview(f, f.kind, open)
                }
            }
        } }
        if (convert) ConvertSheet(f, { convert = false }) { startActivity(Intent(this@ViewerActivity, ViewerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(it))) }
        place?.let { LocationDialog(this@ViewerActivity, f, it) { place = null } }
        if (manage) ManageSheet(f, item, { manage = false }, changed)
    }

    @Composable private fun More(f: LensFile, viewAs: String, set: (String) -> Unit, convert: () -> Unit, share: () -> Unit) {
        fun tool(c: Class<*>) = startActivity(Intent(this, c).setData(if (f.real) Uri.fromFile(f.file) else f.uri))
        var open by remember { mutableStateOf(false) }
        Box {
            IconButton({ open = true }) { Icon(Icons.Default.MoreVert, tr("More")) }
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ Text(tr("Share")) }, { open = false; share() })
                if (f.file != null) {
                    if (f.kind in Convert.pictures) DropdownMenuItem({ Text(tr("Convert…")) }, { open = false; convert() })
                    if (f.kind == Kind.PDF) DropdownMenuItem({ Text(tr("Edit pages…")) }, { open = false; tool(PagesActivity::class.java) })
                    DropdownMenuItem({ Text(tr("Compare with…")) }, { open = false; tool(CompareActivity::class.java) })
                    HorizontalDivider()
                    val zip = f.kind in setOf(Kind.DOC, Kind.SHEET, Kind.SLIDES, Kind.EPUB, Kind.COMIC, Kind.APK, Kind.ART) && runCatching { f.file.inputStream().use { it.read() == 'P'.code } }.getOrDefault(false)
                    (listOf("auto" to tr("View normally"), "text" to tr("View as text"), "bytes" to tr("View as bytes")) + if (zip) listOf("inside" to tr("View what's inside")) else emptyList())
                        .filter { it.first != viewAs }.forEach { (k, t) -> DropdownMenuItem({ Text(t) }, { open = false; set(k) }) }
                }
            }
        }
    }

    /** Left part opens the main app; the arrow lists the others and lets one become the main app. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun OpenButton(f: LensFile, apps: List<Target>?, m: Modifier) {
        var list by remember { mutableStateOf(false) }
        val main = apps?.let { OpenWith.main(f, it) }
        fun go(t: Target) = runCatching { OpenWith.launch(this, f, t) }.onFailure { Toast.makeText(this, tr("{0} refused this file.", t.label), Toast.LENGTH_LONG).show() }
        Row(m.height(46.dp)) {
            Button({ main?.let(::go) }, Modifier.weight(1f).fillMaxHeight(), enabled = main != null, shape = RoundedCornerShape(23.dp, 6.dp, 6.dp, 23.dp), contentPadding = PaddingValues(14.dp, 0.dp)) {
                if (main != null) { AppIcon(main, 24); Spacer(Modifier.width(8.dp)) }
                Text(when { apps == null -> tr("Open in…"); main == null -> tr("No app for this"); else -> tr("Open in {0}", main.label) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(2.dp))
            Button({ list = true }, Modifier.width(44.dp).fillMaxHeight(), enabled = !apps.isNullOrEmpty(), shape = RoundedCornerShape(6.dp, 23.dp, 23.dp, 6.dp), contentPadding = PaddingValues(0.dp)) { Icon(Icons.Default.ArrowDropDown, tr("Other apps")) }
        }
        if (list && apps != null) ModalBottomSheet({ list = false }) {
            val what = if (f.ext.isEmpty()) tr("this type") else ".${f.ext}"
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("Tap an app to open the file. Tap a star to put that app on the button for {0} files.", what), Modifier.padding(20.dp, 0.dp, 20.dp, 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                for ((title, group) in listOf(tr("Apps for {0}", what) to apps.filter { it.fits }, tr("Apps that accept any file") to apps.filter { !it.fits })) {
                    if (group.isEmpty()) continue
                    Text(title, Modifier.padding(20.dp, 10.dp, 20.dp, 2.dp), style = MaterialTheme.typography.titleSmall)
                    for (t in group) key(t.component) {
                        val on = t === main
                        ListItem({ Text(t.label) }, Modifier.clickable { list = false; go(t) }, leadingContent = { AppIcon(t, 38) }, colors = ListItemDefaults.colors(BottomSheetDefaults.ContainerColor), trailingContent = {
                            IconButton({ Library.setMainApp(OpenWith.key(f), t.component.flattenToString()) }) {
                                Icon(Icons.Default.Star, if (on) tr("Main app") else tr("Make {0} the main app", t.label), tint = if (on) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant)
                            }
                        })
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    @Composable private fun AppIcon(t: Target, size: Int) = Image(remember(t) { t.icon.toBitmap(96, 96).asImageBitmap() }, null, Modifier.size(size.dp))
}
