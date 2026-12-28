package io.github.rikudo91.lens

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rikudo91.lens.core.*
import io.github.rikudo91.lens.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CompareActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge(); Library.init(this)
        val first = intent.data ?: return finish()
        setContent { LensTheme { Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) {
            // "second" is only given by tests and by reopening; normally the person picks it here.
            var second by remember { mutableStateOf(intent.getStringExtra("second")?.let(Uri::parse)) }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it == null) finish() else second = it }
            LaunchedEffect(Unit) { if (second == null) pick.launch(arrayOf("*/*")) }
            second?.let { Both(first, it) }
        } } } }
    }

    @Composable private fun Both(a: Uri, b: Uri) {
        val r by produceState<Result<Pair<LensFile, LensFile>>?>(null, a, b) { value = withContext(Dispatchers.IO) { runCatching { Files.open(this@CompareActivity, a, null) to Files.open(this@CompareActivity, b, null) } } }
        val v = r ?: return Busy()
        val (x, y) = v.getOrNull() ?: return Message(tr("This file couldn't be opened."), v.exceptionOrNull()?.message.orEmpty())
        val words = x.kind in Words.kinds && y.kind in Words.kinds
        var tab by remember { mutableIntStateOf(if (words) 1 else 0) }
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
                if (words) TabRow(tab) { listOf(tr("Side by side"), tr("Differences")).forEachIndexed { i, s -> Tab(tab == i, { tab = i }, text = { Text(s) }) } }
                else Text(tr("Side by side"), style = MaterialTheme.typography.titleMedium)
            }
            if (tab == 1) Changes(x, y) else {
                val same = remember { ZoomState() } // zooming one picture zooms both
                CompositionLocalProvider(LocalZoom provides same) {
                    if (LocalConfiguration.current.screenWidthDp >= 600) Row(Modifier.fillMaxSize()) { Pane(x, Modifier.weight(1f).fillMaxHeight()); VerticalDivider(thickness = 2.dp); Pane(y, Modifier.weight(1f).fillMaxHeight()) }
                    else Column(Modifier.fillMaxSize()) { Pane(x, Modifier.weight(1f).fillMaxWidth()); HorizontalDivider(thickness = 2.dp); Pane(y, Modifier.weight(1f).fillMaxWidth()) }
                }
            }
        }
    }

    @Composable private fun Pane(f: LensFile, m: Modifier) = Column(m) {
        Text(shortName(f.name) + "  " + Files.sizeText(f.size), Modifier.padding(12.dp, 5.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f)) { Preview(f, f.kind) {} }
    }

    @Composable private fun Changes(x: LensFile, y: LensFile) {
        val r by produceState<Result<List<DiffLine>>?>(null, x, y) { value = withContext(Dispatchers.Default) { runCatching {
            val a = Words.of(this@CompareActivity, x) ?: error(""); val b = Words.of(this@CompareActivity, y) ?: error("")
            Diff.lines(a, b)
        } } }
        val v = r ?: return Busy()
        val d = v.getOrNull() ?: return Message(tr("Lens can compare the words of these files only by eye."))
        if (d.all { it.change == Change.SAME }) return Message(tr("These two files have the same words."))
        // Long stretches without changes shrink to three lines on each side.
        val shown = remember(d) {
            val near = BooleanArray(d.size); d.forEachIndexed { i, l -> if (l.change != Change.SAME) for (k in maxOf(0, i - 3)..minOf(d.size - 1, i + 3)) near[k] = true }
            val out = ArrayList<DiffLine?>(); d.forEachIndexed { i, l -> if (near[i]) out.add(l) else if (out.isEmpty() || out.last() != null) out.add(null) }; out
        }
        val dark = androidx.compose.foundation.isSystemInDarkTheme()
        SelectionContainer { LazyColumn(Modifier.fillMaxSize()) {
            item { Text(tr("Red lines are only in the first file, green lines only in the second."), Modifier.padding(16.dp, 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown) { l ->
                val bg = when (l?.change) { Change.REMOVED -> if (dark) Color(0xFF4A2320) else Color(0xFFFADAD6); Change.ADDED -> if (dark) Color(0xFF1E4024) else Color(0xFFD5EED8); else -> Color.Transparent }
                val sign = when (l?.change) { Change.REMOVED -> "− "; Change.ADDED -> "+ "; null -> "⋯"; else -> "   " }
                Text(sign + l?.text.orEmpty(), Modifier.fillMaxWidth().background(bg).padding(14.dp, 3.dp), style = LocalTextStyle.current.copy(textDirection = TextDirection.Content), color = if (l == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
            }
        } }
    }
}
