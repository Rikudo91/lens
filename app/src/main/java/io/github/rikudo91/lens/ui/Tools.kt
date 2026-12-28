package io.github.rikudo91.lens.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.rikudo91.lens.*
import io.github.rikudo91.lens.core.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun ConvertSheet(f: LensFile, close: () -> Unit, open: (File) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    val access = fileAccess()
    var to by remember { mutableStateOf(if (f.ext == "jpg" || f.ext == "jpeg") Convert.To.PDF else Convert.To.JPG) }
    var more by remember { mutableStateOf(emptyList<Uri>()) }
    var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }; var made by remember { mutableStateOf<File?>(null) }; var picking by remember { mutableStateOf(false) }
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { more = more + it }

    fun go(dir: File) { busy = true; note = null; made = null; scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching {
            val tmp = File.createTempFile("made", ".${to.ext}", c.cacheDir)
            try {
                if (to == Convert.To.PDF) Convert.pdf(c, listOf(f) + more.map { u -> Files.open(c, u, null).also { if (it.kind !in Convert.pictures) error(tr("Lens can't read this picture.")) } }, tmp) else Convert.picture(c, f, to, tmp)
                Files.keep(c, tmp, dir, f.name.removeSuffix("." + f.name.substringAfterLast('.', "")) + "." + to.ext)
            } finally { tmp.delete() }
        }.recoverCatching { throw if (it is OutOfMemoryError) Exception(tr("Lens couldn't make that picture.")) else it } }
        busy = false; r.onSuccess { made = it; note = tr("Saved: {0}", it.name) }.onFailure { note = it.message ?: tr("That didn't work.") }
    } }

    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) { Column(Modifier.padding(20.dp, 0.dp, 20.dp, 28.dp), Arrangement.spacedBy(12.dp)) {
        Text(tr("Convert to"), style = MaterialTheme.typography.titleLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Convert.To.entries.filter { it.ext != f.ext }.forEach { t -> FilterChip(to == t, { to = t; note = null; made = null }, { Text(t.title) }) } }
        Text(if (f.kind == Kind.ART) tr("Lens can only convert the preview saved in this kind of file, which may be smaller than the artwork.") else tr("The original stays as it is."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (to == Convert.To.PDF) { OutlinedButton({ add.launch(arrayOf("image/*")) }) { Text(tr("Add more pictures to the PDF…")) }; if (more.isNotEmpty()) Text(tr("Pictures in the PDF: {0}", more.size + 1)) }
        if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(tr("Working…")) }
        note?.let { Text(it) }
        val done = made
        if (done != null) Button({ close(); open(done) }) { Text(tr("Open")) }
        else {
            if (!access) AccessCard(tr("To rename and move files, Lens needs access to your files."))
            Button({ val home = if (f.real) f.file!!.parentFile!! else null; if (home != null && home.canWrite()) go(home) else picking = true }, enabled = !busy && access) { Text(tr("Save")) }
        }
    } }
    if (picking) FolderPicker(tr("Save here"), { picking = false }) { picking = false; go(it) }
}

/** Asks before a photo leaves with the place it was taken. */
@Composable fun LocationDialog(c: Context, f: LensFile, place: DoubleArray, close: () -> Unit) {
    val scope = rememberCoroutineScope(); var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }
    AlertDialog({ if (!busy) close() }, {
        TextButton({ busy = true; scope.launch {
            withContext(Dispatchers.IO) { runCatching { Files.fromFile(c, Location.strip(c, f), null) } }.onSuccess { close(); OpenWith.shareSheet(c, it) }.onFailure { note = it.message ?: tr("That didn't work."); busy = false }
        } }, enabled = !busy) { Text(tr("Remove location and share")) }
    }, dismissButton = { TextButton({ close(); OpenWith.shareSheet(c, f) }, enabled = !busy) { Text(tr("Share as it is")) } },
        title = { Text(tr("This photo says where it was taken")) }, text = { Text(note ?: tr("Its location is {0}. Share a copy without it?", "%.4f, %.4f".format(java.util.Locale.ROOT, place[0], place[1]))) })
}
