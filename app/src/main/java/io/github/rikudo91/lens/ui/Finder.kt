package io.github.rikudo91.lens.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.rikudo91.lens.core.Kind
import io.github.rikudo91.lens.tr

/** Links the search bar to whichever preview is showing: the bar sets [query] and [at], the preview reports [total]. */
class Finder {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var total by mutableIntStateOf(0)
    var at by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var elsewhere by mutableStateOf(false)
    /** A book continues in its next part; returns true when it did. */
    var edge: ((Int) -> Boolean)? = null

    fun step(by: Int) {
        val n = at + by
        if (total == 0 || n !in 0 until total) { if (edge?.invoke(by) == true) return }
        if (total > 0) at = Math.floorMod(n, total)
    }
    fun found(n: Int) { total = n; if (at >= n) at = 0 }
    fun close() { open = false; query = ""; total = 0; at = 0; busy = false; elsewhere = false }

    companion object { val kinds = setOf(Kind.PDF, Kind.TEXT, Kind.MARKDOWN, Kind.HTML, Kind.CSV, Kind.SHEET, Kind.DATABASE, Kind.DOC, Kind.SLIDES, Kind.EPUB, Kind.UNKNOWN) }
}

val LocalFinder = staticCompositionLocalOf { Finder() }

@Composable fun FindBar(f: Finder) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().padding(12.dp, 0.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(f.query, { f.query = it; f.at = 0 }, Modifier.weight(1f).focusRequester(focus), placeholder = { Text(tr("Search in this file")) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { f.step(1) },
            supportingText = if (f.query.isBlank()) null else { { Text(
                (if (f.total > 0) tr("{0} of {1}", f.at + 1, f.total) else if (f.busy) tr("Searching…") else tr("No matches")) + if (f.elsewhere) " · " + tr("Also in other parts") else "") } })
        IconButton({ f.step(-1) }) { Icon(Icons.Default.KeyboardArrowUp, tr("Previous match")) }
        IconButton({ f.step(1) }) { Icon(Icons.Default.KeyboardArrowDown, tr("Next match")) }
        IconButton({ f.close() }) { Icon(Icons.Default.Close, tr("Close search")) }
    }
}
