package io.github.rikudo91.lens.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.rikudo91.lens.Files
import io.github.rikudo91.lens.Item
import io.github.rikudo91.lens.LensFile
import io.github.rikudo91.lens.tr
import io.github.rikudo91.lens.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun askAccess(c: Context) = runCatching {
    c.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}")))
}.recoverCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }

/** Whether Lens may use files, checked again whenever the person returns from Settings. */
@Composable fun fileAccess(): Boolean {
    var on by remember { mutableStateOf(Files.hasAccess()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { on = Files.hasAccess() }
    return on
}

@Composable fun AccessCard(why: String) {
    val c = LocalContext.current
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) { Text(why); Button({ askAccess(c) }) { Text(tr("Allow file access")) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun ManageSheet(f: LensFile, item: Item, close: () -> Unit, changed: (File) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); val access = fileAccess()
    val suffix = if (f.ext.isEmpty()) "" else f.name.takeLast(f.ext.length + 1)
    var name by remember(f) { mutableStateOf(f.name.removeSuffix(suffix)) }
    var tag by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    fun work(block: () -> File) {
        busy = true; problem = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(block) }
            busy = false
            r.onSuccess(changed).onFailure { problem = it.message ?: tr("That didn't work.") }
        }
    }
    fun addTag(t: String) { val v = t.trim().trimStart('#'); if (v.isNotEmpty() && item.tags.none { it.equals(v, true) }) Library.update(item.path) { it.copy(tags = it.tags + v) }; tag = "" }

    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 28.dp).imePadding(), Arrangement.spacedBy(14.dp)) {
            Text(tr("Manage"), style = MaterialTheme.typography.titleLarge)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (!access) AccessCard(tr("To rename and move files, Lens needs access to your files."))

            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Name")) }, suffix = { Text(suffix) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
            if (f.real && name + suffix != f.name) Button({ work { Files.rename(c, f.file!!, name.trim() + suffix) } }, enabled = !busy) { Text(tr("Rename")) }

            Section(tr("Label"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelNames.indices.forEach { i ->
                    Box(Modifier.size(38.dp).clip(CircleShape).clickable { Library.update(item.path) { it.copy(label = i) } }.semantics { contentDescription = tr("{0} label", tr(LabelNames[i])) }
                        .border(if (item.label == i) 2.dp else 0.dp, if (item.label == i) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape)
                        .background(LabelColors[i]).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape), Alignment.Center) {
                        if (i == 0) Icon(Icons.Default.Close, null, Modifier.size(16.dp))
                    }
                }
            }

            Section(tr("Tags"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item.tags.forEach { t -> InputChip(true, { Library.update(item.path) { it.copy(tags = it.tags - t) } }, { Text(t) }, trailingIcon = { Icon(Icons.Default.Close, tr("Remove tag {0}", t), Modifier.size(16.dp)) }) }
                Library.allTags.filter { it !in item.tags && it.contains(tag.trim(), true) }.take(8).forEach { t -> SuggestionChip({ addTag(t) }, { Text(t) }) }
            }
            OutlinedTextField(tag, { tag = it }, Modifier.fillMaxWidth(), label = { Text(tr("Add a tag")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { addTag(tag) },
                trailingIcon = { if (tag.isNotBlank()) IconButton({ addTag(tag) }) { Icon(Icons.Default.Check, tr("Add tag")) } })

            Section(tr("Folder"))
            Text(if (f.real) f.file!!.parent!! else tr("This file was handed over by another app, so it has no folder of its own. Save a copy to keep it."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (f.real && access) Library.data.rules.filter { r -> io.github.rikudo91.lens.Rules.fits(r, f.name, item) && r.to != f.file!!.parent }.forEach { r ->
                Button({ work { Files.move(c, f.file!!, File(r.to).apply { mkdirs() }) } }, enabled = !busy) { Text(tr("Rule: move to {0}", File(r.to).name)) }
            }
            FilledTonalButton({ picking = true }, enabled = !busy && access) { Text(if (f.real) tr("Move to…") else tr("Save a copy to…")) }
        }
    }
    if (picking) FolderPicker(if (f.real) tr("Move here") else tr("Save here"), { picking = false }) { dir ->
        picking = false
        work { (if (f.real) Files.move(c, f.file!!, dir) else Files.saveCopy(c, f, name.trim() + suffix, dir)).also { Library.usedFolder(dir.path) } }
    }
}

@Composable private fun Section(s: String) = Text(s, style = MaterialTheme.typography.titleSmall)

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun FolderPicker(action: String, close: () -> Unit, pick: (File) -> Unit) {
    val c = LocalContext.current
    val roots = remember { Files.roots(c) }
    var dir by remember { mutableStateOf<File?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val inside by produceState(emptyList<File>(), dir, refresh) { value = withContext(Dispatchers.IO) { dir?.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.sortedBy { it.name.lowercase() }.orEmpty() } }
    fun up() { val d = dir; if (d == null) close() else dir = if (roots.any { it.second == d }) null else d.parentFile }

    Dialog({ up() }, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) { Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ up() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
                Text(dir?.let { d -> roots.firstOrNull { it.second == d }?.first ?: d.name } ?: tr("Choose a folder"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                TextButton(close) { Text(tr("Cancel")) }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (dir == null) {
                    items(roots) { (n, d) -> ListItem({ Text(n) }, Modifier.clickable { dir = d }) }
                    val recent = Library.data.folders.map(::File).filter { it.isDirectory }
                    if (recent.isNotEmpty()) item { Text(tr("Used lately"), Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                    items(recent) { d -> ListItem({ Text(d.name) }, Modifier.clickable { dir = d }, supportingContent = { Text(d.parent.orEmpty()) }) }
                } else {
                    item { ListItem({ Text(tr("New folder…"), color = MaterialTheme.colorScheme.primary) }, Modifier.clickable { problem = null; naming = "" }) }
                    items(inside, { it.path }) { d -> ListItem({ Text(d.name) }, Modifier.clickable { dir = d }) }
                }
            }
            dir?.let { d -> Button({ pick(d) }, Modifier.fillMaxWidth().padding(16.dp)) { Text(action) } }
        } }
    }
    naming?.let { n ->
        AlertDialog({ naming = null }, { TextButton({
            val d = File(dir, n.trim()); val bad = Files.nameProblem(n.trim())
            when { bad != null -> problem = bad; d.exists() -> problem = tr("There is already a folder with this name."); !d.mkdir() -> problem = tr("Android doesn't allow a folder here."); else -> { naming = null; dir = d; refresh++ } }
        }) { Text(tr("Create")) } }, dismissButton = { TextButton({ naming = null }) { Text(tr("Cancel")) } }, title = { Text(tr("New folder")) },
            text = { OutlinedTextField(n, { naming = it }, singleLine = true, label = { Text(tr("Name")) }, isError = problem != null, supportingText = problem?.let { { Text(it) } }) })
    }
}
