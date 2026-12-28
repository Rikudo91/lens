package io.github.rikudo91.lens.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rikudo91.lens.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun describe(r: Rule): String = (r.exts.map { ".$it" }.joinToString(" ").let { if (it.isEmpty()) emptyList() else listOf(it) } +
    listOfNotNull(r.contains.takeIf { it.isNotBlank() }?.let { tr("name has \"{0}\"", it) }, r.tag.takeIf { it.isNotEmpty() }?.let { "#$it" }, r.label.takeIf { it > 0 }?.let { tr(LabelNames[it]) },
        r.from.takeIf { it.isNotEmpty() }?.let { tr("from {0}", File(it).name) })).joinToString(" · ")

@Composable fun RulesScreen(back: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    val access = fileAccess()
    var edit by remember { mutableStateOf<Rule?>(null) }
    var showing by remember { mutableStateOf<Pair<Rule, List<File>>?>(null) }
    var undo by remember { mutableStateOf<List<Pair<File, File>>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    edit?.let { return Edit(it) { edit = null } }
    BackHandler(onBack = back)

    fun <T> work(job: () -> T, then: (T) -> Unit) { busy = true; scope.launch { val r = withContext(Dispatchers.IO) { runCatching(job) }; busy = false; r.onSuccess(then).onFailure { note = it.message } } }

    Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
            Text(tr("Sorting rules"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Button({ edit = Rule(System.currentTimeMillis(), to = "") }) { Text(tr("New rule")) }
        }
        Text(tr("Nothing moves until you look at the list and tap Move."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!access) AccessCard(tr("To rename and move files, Lens needs access to your files."))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { Text(it) }
        if (undo.isNotEmpty()) TextButton({ val list = undo; undo = emptyList(); work({ list.count { (now, was) -> !was.exists() && now.exists() && runCatching { Files.moveTo(c, now, was) }.isSuccess } }) { note = tr("Put back: {0}", it) } }, enabled = !busy) { Text(tr("Put them back")) }

        for (r in Library.data.rules) Card { Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(6.dp)) {
            Text(tr("Rule: move to {0}", File(r.to).name), style = MaterialTheme.typography.titleMedium)
            Text(describe(r), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ note = null; undo = emptyList(); work({ Rules.matches(r) }) { showing = r to it } }, enabled = !busy && access) { Text(tr("See files")) }
                TextButton({ edit = r }) { Text(tr("Edit")) }
            }
            showing?.takeIf { it.first.id == r.id }?.let { (_, files) ->
                if (files.isEmpty()) Text(tr("No files match this rule now.")) else {
                    files.take(100).forEach { Text(it.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                    if (files.size > 100) Text("…")
                    Button({
                        showing = null
                        work({ files.mapNotNull { f -> runCatching { Files.move(c, f, File(r.to).apply { mkdirs() }) to f }.getOrNull() } }) { done ->
                            undo = done; note = if (done.size == files.size) tr("Moved: {0}", done.size) else tr("Moved: {0}. Not moved: {1}.", done.size, files.size - done.size)
                        }
                    }, enabled = !busy) { Text(tr("Move files: {0}", files.size)) }
                }
            }
        } }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable private fun Edit(r: Rule, close: () -> Unit) {
    BackHandler(onBack = close); val access = fileAccess()
    var exts by remember { mutableStateOf(r.exts.joinToString(" ")) }; var contains by remember { mutableStateOf(r.contains) }
    var tag by remember { mutableStateOf(r.tag) }; var label by remember { mutableIntStateOf(r.label) }
    var from by remember { mutableStateOf(r.from) }; var to by remember { mutableStateOf(r.to) }
    var picking by remember { mutableStateOf<String?>(null) }
    val made = Rule(r.id, Rules.parseExts(exts), contains.trim(), tag.trim().trimStart('#'), label, from, to); val ready = made.usable && to.isNotEmpty()

    Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }; Text(tr(if (r.to.isEmpty()) "New rule" else "Edit rule"), style = MaterialTheme.typography.titleLarge) }
        OutlinedTextField(exts, { exts = it }, Modifier.fillMaxWidth(), label = { Text(tr("File types, such as pdf docx")) }, singleLine = true)
        OutlinedTextField(contains, { contains = it }, Modifier.fillMaxWidth(), label = { Text(tr("Name contains")) }, singleLine = true)
        OutlinedTextField(tag, { tag = it }, Modifier.fillMaxWidth(), label = { Text(tr("Tag")) }, singleLine = true)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { LabelNames.indices.forEach { i ->
            FilterChip(label == i, { label = i }, { Text(tr(LabelNames[i])) }, leadingIcon = if (i == 0) null else { { Box(Modifier.size(12.dp).clip(CircleShape).background(LabelColors[i])) } })
        } }
        Pick(tr("Look in"), from.ifEmpty { tr("Every file Lens knows") }, { picking = "from" }, if (from.isEmpty()) null else { { from = "" } })
        Pick(tr("Move to"), to, { picking = "to" }, null)
        if (!access) AccessCard(tr("To rename and move files, Lens needs access to your files."))
        if (!ready) Text(tr("Fill in at least one condition and a folder to move to."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ Library.setRule(made); close() }, enabled = ready) { Text(tr("Save")) }
            if (r.to.isNotEmpty()) TextButton({ Library.dropRule(r.id); close() }) { Text(tr("Delete rule")) }
        }
    }
    picking?.let { w -> FolderPicker(tr("Choose a folder"), { picking = null }) { d -> if (w == "from") from = d.path else to = d.path; picking = null } }
}

@Composable private fun Pick(title: String, value: String, choose: () -> Unit, clear: (() -> Unit)?) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall); Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (clear != null) TextButton(clear) { Text(tr("Clear")) }
    OutlinedButton(choose, enabled = fileAccess()) { Text(tr("Choose…")) }
}
