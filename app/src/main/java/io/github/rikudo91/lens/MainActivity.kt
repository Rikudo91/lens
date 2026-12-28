package io.github.rikudo91.lens

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.rikudo91.lens.core.Kinds
import io.github.rikudo91.lens.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        enableEdgeToEdge()
        Library.init(this)
        Thread { Files.tidy(applicationContext) }.start()
        setContent { LensTheme { Surface(Modifier.fillMaxSize()) {
            var rules by remember { mutableStateOf(false) }
            var setup by remember { mutableStateOf(false) }
            var tick by remember { mutableIntStateOf(0) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
            Box(Modifier.safeDrawingPadding(), Alignment.TopCenter) { if (rules) RulesScreen { rules = false } else if (setup) Setup(tick) { setup = false } else Home(tick, { rules = true }) { setup = true } }
        } } }
    }

    private fun view(u: Uri) = startActivity(Intent(this, ViewerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

    @Composable private fun Home(tick: Int, rules: () -> Unit, setup: () -> Unit) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::view) }
        val access = remember(tick) { Files.hasAccess() }
        val mine by produceState<Int?>(null, tick) { value = withContext(Dispatchers.IO) { Defaults.types.count { Defaults.owner(this@MainActivity, it) == Owner.Lens } } }
        var label by remember { mutableIntStateOf(0) }
        var tag by remember { mutableStateOf<String?>(null) }
        val all = Library.data.items.filter { !it.path.startsWith("shared:") }
        val shown = all.filter { (label == 0 || it.label == label) && (tag == null || tag in it.tags) }

        LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Lens", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                    TextButton({ Library.setArabic(!Library.data.arabic) }) { Text(if (Library.data.arabic) "English" else "العربية") }
                    Button({ pick.launch(arrayOf("*/*")) }) { Text(tr("Open a file")) }
                }
            }
            if (!access) item { AccessCard(tr("Allow file access so Lens can rename, move and tag your files, and open them faster.")) }
            item {
                Card(onClick = setup) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(tr("Make Lens the default"), style = MaterialTheme.typography.titleMedium)
                    Text(mine?.let { tr("{0} of {1} common file types open in Lens.", it, Defaults.types.size) } ?: tr("Checking…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
            }
            item {
                Card(onClick = rules) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(tr("Sorting rules"), style = MaterialTheme.typography.titleMedium)
                    Text(tr("Send files to the right folder by type, name, tag or label."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
            }
            val tags = Library.allTags; val labels = all.map { it.label }.filter { it > 0 }.distinct().sorted()
            if (tags.isNotEmpty() || labels.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    labels.forEach { l -> FilterChip(label == l, { label = if (label == l) 0 else l }, { Text(tr(LabelNames[l])) }, leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(LabelColors[l])) }) }
                    tags.forEach { t -> FilterChip(tag == t, { tag = if (tag == t) null else t }, { Text("#$t") }) }
                }
            }
            item { Text(if (label > 0 || tag != null) tr("Matching files") else tr("Recent"), style = MaterialTheme.typography.titleMedium) }
            if (shown.isEmpty()) item { Text(if (all.isEmpty()) tr("Files you open will be listed here.") else tr("No file has both of these."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown, { it.path }) { i ->
                val there = remember(i.path, tick) { File(i.path).exists() }
                val ext = Kinds.ext(i.name)
                Row(Modifier.fillMaxWidth().clickable(there) { view(Uri.fromFile(File(i.path))) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Badge(ext, remember(i.name) { Kinds.detect(i.name, null, ByteArray(0)) })
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (i.label > 0) Box(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(LabelColors[i.label]))
                            Text(shortName(i.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(if (there) (listOf(Files.sizeText(i.size), Files.ago(i.opened)) + i.tags.map { "#$it" }).joinToString("  ") else if (access) tr("Moved or deleted by another app") else tr("Needs file access"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton({ Library.forget(i.path) }) { Icon(Icons.Default.Close, tr("Remove {0} from this list", i.name), Modifier.size(18.dp)) }
                }
            }
        }
    }

    @Composable private fun Setup(tick: Int, back: () -> Unit) {
        BackHandler(onBack = back)
        val owners by produceState<List<Owner>?>(null, tick) { value = withContext(Dispatchers.IO) { Defaults.types.map { Defaults.owner(this@MainActivity, it) } } }
        LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }; Text(tr("Make Lens the default"), style = MaterialTheme.typography.titleLarge) }
                Text(tr("Android doesn't let an app make itself the default. For each type, tap Set, choose Lens, then \"Always\".") + "\n\n" + tr("If another app already holds a type, tap Release, then clear its defaults (\"Open by default\" or \"Set as default\") and come back."),
                    Modifier.padding(16.dp, 4.dp, 16.dp, 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(Defaults.types.size) { n ->
                val t = Defaults.types[n]; val o = owners?.get(n)
                ListItem({ Text(tr(t.title)) }, supportingContent = { Text(when (o) { null -> tr("Checking…"); Owner.Lens -> tr("Opens in Lens"); Owner.Nobody -> tr("Android asks each time"); is Owner.Other -> tr("Opens in {0}", o.label) }) }, trailingContent = {
                    when (o) {
                        null -> {}
                        Owner.Lens -> Icon(Icons.Default.Check, tr("Done"), tint = MaterialTheme.colorScheme.primary)
                        Owner.Nobody -> FilledTonalButton({ Defaults.ask(this@MainActivity, t) }) { Text(tr("Set")) }
                        is Owner.Other -> OutlinedButton({ startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${o.pkg}"))) }) { Text(tr("Release")) }
                    }
                })
            }
        }
    }
}
