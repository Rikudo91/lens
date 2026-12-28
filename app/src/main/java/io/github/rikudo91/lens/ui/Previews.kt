package io.github.rikudo91.lens.ui

import android.annotation.SuppressLint
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.rikudo91.lens.Clip
import io.github.rikudo91.lens.Convert
import io.github.rikudo91.lens.Files
import io.github.rikudo91.lens.PageText
import io.github.rikudo91.lens.PdfText
import io.github.rikudo91.lens.LensFile
import io.github.rikudo91.lens.tr
import io.github.rikudo91.lens.core.*
import io.github.rikudo91.lens.Spot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.zip.ZipFile

/** Runs [load] in the background, then shows the result; any failure falls back to the raw view. */
@Composable
private fun <T : Any> Loaded(f: LensFile, load: suspend () -> T?, show: @Composable (T) -> Unit) {
    val r by produceState<Result<T?>?>(null, f) {
        value = withContext(Dispatchers.IO) {
            try { Result.success(load()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
        }
    }
    val v = r
    when {
        v == null -> Busy()
        v.getOrNull() != null -> show(v.getOrNull()!!)
        else -> Raw(f, tr("Lens can't draw this file, so here is what is inside it."))
    }
}

@Composable
fun Preview(f: LensFile, kind: Kind, openFile: (File) -> Unit) {
    val c = LocalContext.current
    if (kind == Kind.VIDEO || kind == Kind.AUDIO) return Media(f, kind)
    val file = f.file ?: return Message(tr("This file can only be opened in another app."))
    if (f.size == 0L) return Message(tr("This file is empty."))
    when (kind) {
        Kind.IMAGE -> Loaded(f, { decode(ImageDecoder.createSource(file)) }) { Picture(it) }
        Kind.PSD -> Loaded(f, { bitmap(runCatching { Psd.read(file) }.getOrNull()) ?: embedded(file) }) { Zoomable(it) }
        Kind.TIFF -> Loaded(f, { bitmap(runCatching { Tiff.read(file) }.getOrNull()) ?: embedded(file) }) { Zoomable(it) }
        Kind.ART -> Loaded(f, { clip(c.cacheDir, file) ?: embedded(file) }) { Zoomable(it) }
        Kind.PDF -> Pdf(f, file)
        Kind.SVG -> Loaded(f, { TextDecode.decode(file.readBytes()) }) { Web("<div class=svg>$it</div>", null) }
        Kind.HTML -> Loaded(f, { TextDecode.decode(file.readBytes()) }) { Web(it, null, styled = false) }
        Kind.MARKDOWN -> Loaded(f, { Markdown.toHtml(TextDecode.decode(file.readBytes())) }) { Web(it, null) }
        Kind.DOC -> Loaded(f, { Office.docToHtml(file, f.ext).ifEmpty { null } }) { Web(it, file) }
        Kind.SLIDES -> Loaded(f, { Office.slidesToHtml(file).ifEmpty { null } }) { Web(it, file) }
        Kind.SHEET -> Loaded(f, { Office.sheets(file).ifEmpty { null } }) { Sheets(it) }
        Kind.CSV -> Loaded(f, { TextDecode.csv(TextDecode.decode(readStart(file, 8 shl 20)), if (f.ext == "tsv") '\t' else null).ifEmpty { null } }) { Table(it) }
        Kind.EPUB -> Loaded(f, { ZipFile(file).use { Office.epubSpine(it) }.ifEmpty { null } }) { Book(file, it) }
        Kind.COMIC -> Loaded(f, {
            Archives.list(file).filter { !it.dir && Kinds.ext(it.path) in setOf("jpg", "jpeg", "png", "webp", "gif", "avif") }.map { it.path }.sortedWith(natural).ifEmpty { null }
        }) { Comic(file, it) }
        Kind.ARCHIVE -> Loaded(f, { Archives.list(file) }) { Contents(file, it, openFile) }
        Kind.MODEL -> Loaded(f, { Meshes.read(file) }) { Model(it) }
        Kind.APK -> Apk(f, file)
        Kind.FONT -> Loaded(f, { android.graphics.Typeface.Builder(file).build() }) { FontSample(it) }
        Kind.DATABASE -> Loaded(f, { database(c.cacheDir, file) }) { Sheets(it) }
        Kind.TEXT -> Loaded(f, {
            val s = TextDecode.decode(readStart(file, TEXT_LIMIT))
            TextDecode.splitLines(if (f.ext == "json" && file.length() < TEXT_LIMIT) TextDecode.prettyJson(s) else s)
        }) { TextLines(it, f.ext !in setOf("txt", "srt", "vtt", "eml", "vcf", "ics", "log", "nfo", "lrc"), if (file.length() > TEXT_LIMIT) tr("Showing the first {0} MB of {1}.", TEXT_LIMIT shr 20, Files.sizeText(file.length())) else null) }
        else -> Loaded(f, { UnknownResult(embedded(file)) }) { r -> r.b?.let { Zoomable(it) } ?: Raw(f, tr("Lens doesn't know this type yet. This is what is inside it.")) }
    }
}

private class UnknownResult(val b: Bitmap?)
private const val TEXT_LIMIT = 4 shl 20
private val natural = Comparator<String> { a, b ->
    val r = Regex("\\d+|\\D+"); val x = r.findAll(a.lowercase()).map { it.value }.toList(); val y = r.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val n = x[i].toBigIntegerOrNull(); val m = y[i].toBigIntegerOrNull()
        val k = if (n != null && m != null) n.compareTo(m) else x[i].compareTo(y[i])
        if (k != 0) return@Comparator k
    }
    x.size - y.size
}

private fun readStart(f: File, max: Int): ByteArray = f.inputStream().use { s ->
    val b = ByteArray(minOf(f.length(), max.toLong()).toInt()); var n = 0
    while (n < b.size) { val k = s.read(b, n, b.size - n); if (k < 0) break; n += k }
    b.copyOf(n)
}

// ---- Pictures ----

private fun decode(src: ImageDecoder.Source, max: Int = 4096): Drawable = Convert.decode(src, max)

private fun bitmap(p: Pixels?): Bitmap? = p?.let { Bitmap.createBitmap(it.argb, it.w, it.h, Bitmap.Config.ARGB_8888) }
private fun embedded(f: File): Bitmap? = Embedded.find(f)?.let { (decode(ImageDecoder.createSource(ByteBuffer.wrap(it))) as? BitmapDrawable)?.bitmap }

private fun clip(cache: File, f: File): Bitmap? = Clip.preview(cache, f)

@Composable private fun Picture(d: Drawable) {
    if (d is AnimatedImageDrawable) {
        DisposableEffect(d) { d.start(); onDispose { d.stop() } }
        AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, Modifier.fillMaxSize()) { it.setImageDrawable(d) }
    } else (d as? BitmapDrawable)?.bitmap?.let { Zoomable(it) }
}

/** Where a picture is zoomed to; two pictures being compared share one. The offset is a fraction of the view. */
class ZoomState { var scale by mutableFloatStateOf(1f); var off by mutableStateOf(Offset.Zero) }
val LocalZoom = staticCompositionLocalOf<ZoomState?> { null }

@Composable private fun Zoomable(b: Bitmap) = LeftToRight { ZoomBox(b) }

@Composable private fun ZoomBox(b: Bitmap) {
    val z = LocalZoom.current ?: remember(b) { ZoomState() }
    val img = remember(b) { b.asImageBitmap() }
    Box(Modifier.fillMaxSize().clipToBounds()
        .pointerInput(b) {
            detectTransformGestures { centre, pan, zoom, _ ->
                val next = (z.scale * zoom).coerceIn(1f, 20f); val k = next / z.scale; val m = (next - 1) / 2
                fun part(p: Offset) = Offset(p.x / size.width, p.y / size.height)
                val c = part(centre) - Offset(.5f, .5f); val o = (z.off - c) * k + c + part(pan)
                z.scale = next; z.off = Offset(o.x.coerceIn(-m, m), o.y.coerceIn(-m, m))
            }
        }
        .pointerInput(b) {
            detectTapGestures(onDoubleTap = { p ->
                if (z.scale > 1f) { z.scale = 1f; z.off = Offset.Zero }
                else { z.scale = 3f; z.off = Offset(.5f - p.x / size.width, .5f - p.y / size.height) * 2f }
            })
        }) {
        androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize().graphicsLayer { scaleX = z.scale; scaleY = z.scale; translationX = z.off.x * size.width; translationY = z.off.y * size.height }, contentScale = ContentScale.Fit)
    }
}

// ---- Pages: PDF and comics ----

/** Two fingers zoom, one finger scrolls. */
@Composable private fun Pages(count: Int, goTo: Pair<Int, Any>? = null, page: @Composable (Int, Int) -> Unit) = LeftToRight { PagesBox(count, goTo, page) }

@Composable private fun PagesBox(count: Int, goTo: Pair<Int, Any>?, page: @Composable (Int, Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
    val room = maxWidth
    var zoom by remember { mutableFloatStateOf(1f) }
    var settled by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(zoom) { kotlinx.coroutines.delay(250); settled = zoom }
    val list = rememberLazyListState(); val side: ScrollState = rememberScrollState()
    LaunchedEffect(goTo) { goTo?.let { list.scrollToItem(it.first) } }
    val base = minOf(room, 900.dp)
    val px = with(LocalDensity.current) { (base * settled).roundToPx() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.count { it.pressed } > 1) { zoom = (zoom * e.calculateZoom()).coerceIn(1f, 5f); e.changes.forEach { it.consume() } }
            } while (e.changes.any { it.pressed })
        }
    }.horizontalScroll(side)) {
        LazyColumn(Modifier.width(maxOf(room, base * zoom)).fillMaxHeight(), list, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items(count) { i -> Box(Modifier.width(base * zoom)) { page(i, px) } }
        }
    }
    val now by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
    Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp), MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = .85f)) {
        Text(tr("{0} of {1}", now, count), Modifier.padding(10.dp, 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.inverseOnSurface)
    }
}

private class PdfDoc(f: File) {
    val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)); val lock = Mutex(); var closed = false
    val ratios = HashMap<Int, Float>()
    /** Words of the pages read so far, kept for the next search. */
    val words = java.util.Collections.synchronizedList(ArrayList<PageText>())
    suspend fun render(i: Int, w: Int): Bitmap? = withContext(Dispatchers.IO) { lock.withLock {
        if (closed) return@withLock null
        r.openPage(i).use { p ->
            val ww = w.coerceIn(1, 3200); val h = (ww.toLong() * p.height / p.width).toInt().coerceIn(1, 12000)
            ratios[i] = p.width.toFloat() / p.height
            Bitmap.createBitmap(ww, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
    } }
}

@Composable private fun Pdf(f: LensFile, file: File) {
    val doc by produceState<Result<PdfDoc>?>(null, f) { value = withContext(Dispatchers.IO) { runCatching { PdfDoc(file) } } }
    val d = doc ?: return Busy()
    if (d.exceptionOrNull() is SecurityException) return Message(tr("This PDF is locked with a password."), tr("Use the button above to open it in a PDF app and type the password there."))
    val p = d.getOrNull() ?: return Raw(f, tr("This PDF is damaged. This is what is inside it."))
    DisposableEffect(p) { onDispose { Thread { kotlinx.coroutines.runBlocking { p.lock.withLock { p.closed = true; p.r.close() } } }.start() } }
    val find = LocalFinder.current; val c = LocalContext.current
    val hits by produceState(emptyList<Pair<Int, List<Spot>>>(), p, find.query) {
        value = emptyList(); find.found(0)
        if (find.query.isBlank()) { find.busy = false; return@produceState }
        find.busy = true; kotlinx.coroutines.delay(300)
        val q = fold(find.query); val all = ArrayList<Pair<Int, List<Spot>>>()
        try {
            withContext(Dispatchers.IO) {
                val known = p.words; var from = known.size
                for (i in known.indices) known[i].find(q).forEach { all.add(i to it) }
                withContext(Dispatchers.Main) { value = all.toList(); find.found(all.size) }
                // Reading the words of a long book takes a while, so results appear as they come.
                if (from < p.r.pageCount) PdfText.read(c, file, from) { i, t ->
                    if (i >= from) { synchronized(known) { if (known.size == i) known.add(t) }; from = i + 1; val h = t.find(q); if (h.isNotEmpty()) { h.forEach { all.add(i to it) }; val now = all.toList(); launch(Dispatchers.Main) { value = now; find.found(now.size) } } }
                    isActive
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        find.busy = false
    }
    val now = hits.getOrNull(find.at)
    Pages(p.r.pageCount, now?.let { it.first to it }) { i, w ->
        var b by remember(p, i) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(p, i, w) { runCatching { p.render(i, w) }.getOrNull()?.let { b = it } }
        Box {
            PageImage(b, p.ratios[i] ?: p.ratios.values.firstOrNull() ?: .707f)
            val here = hits.filter { it.first == i }
            if (here.isNotEmpty()) androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                for (h in here) for (s in h.second) drawRect(if (h === now) Color(0x80FF8A00) else Color(0x66FFE14D), Offset(s.l * size.width, s.t * size.height), androidx.compose.ui.geometry.Size((s.r - s.l) * size.width, (s.b - s.t) * size.height))
            }
        }
    }
}

@Composable private fun PageImage(b: Bitmap?, ratio: Float) {
    if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.White))
    else androidx.compose.foundation.Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
}

@Composable private fun Comic(file: File, names: List<String>) = Pages(names.size) { i, _ ->
    val b by produceState<Bitmap?>(null, i) {
        value = withContext(Dispatchers.IO) { runCatching {
            val o = java.io.ByteArrayOutputStream(); Archives.extract(file, names[i], o)
            (decode(ImageDecoder.createSource(ByteBuffer.wrap(o.toByteArray())), 2400) as BitmapDrawable).bitmap
        }.getOrNull() }
    }
    PageImage(b, .66f)
}

// ---- Sound and film ----

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable private fun Media(f: LensFile, kind: Kind) {
    val c = LocalContext.current
    var failed by remember(f) { mutableStateOf(false) }
    val player = remember(f) {
        ExoPlayer.Builder(c).build().apply {
            setMediaItem(MediaItem.fromUri(f.uri))
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            addListener(object : Player.Listener { override fun onPlayerError(e: PlaybackException) { failed = true } })
            prepare(); playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    if (failed) return Message(tr("Lens can't play this one."), tr("Its format isn't supported on this device. Use the button above to open it in a media player."))
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ PlayerView(it).apply { this.player = player; keepScreenOn = kind == Kind.VIDEO; if (kind == Kind.AUDIO) { controllerShowTimeoutMs = 0; controllerHideOnTouch = false }; setShowNextButton(false); setShowPreviousButton(false) } }, Modifier.fillMaxSize())
        if (kind == Kind.AUDIO) Text(f.name, Modifier.align(Alignment.TopCenter).padding(24.dp), color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

// ---- Text ----

private val word = Regex("(//.*|(?<!\\S)#.*|--\\s.*|/\\*.*?(\\*/|$)|<!--.*?(-->|$))|(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')|\\b(\\d[\\w.]*)\\b|\\b(abstract|and|as|async|await|bool|boolean|break|case|catch|char|class|const|continue|def|default|do|double|elif|else|enum|except|export|extends|false|final|finally|float|fn|for|from|fun|function|if|impl|implements|import|in|int|interface|is|let|long|match|mut|new|nil|None|not|null|object|or|override|package|private|protected|pub|public|return|select|self|static|string|struct|super|switch|this|throw|trait|True|False|true|try|type|use|val|var|void|when|where|while|with|yield)\\b")

@Composable private fun TextLines(lines: List<String>, code: Boolean, note: String?) = if (code) LeftToRight { TextBox(lines, true, note) } else TextBox(lines, false, note)

@Composable private fun TextBox(lines: List<String>, code: Boolean, note: String?) {
    val find = LocalFinder.current; val list = rememberLazyListState()
    val hits = hitsIn(lines, find)
    val byLine = remember(hits) { hits.groupBy { it.first } }; val now = hits.getOrNull(find.at)
    LaunchedEffect(now) { now?.let { list.scrollToItem(maxOf(0, it.first - 2)) } }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val colors = if (dark) listOf(0xFF8A9895, 0xFFE0B36A, 0xFF9CC3E8, 0xFF8CD0C8) else listOf(0xFF6C7A77, 0xFF8A5A00, 0xFF2F629A, 0xFF0B5C56)
    val style = TextStyle(MaterialTheme.colorScheme.onSurface, 14.sp, fontFamily = if (code) FontFamily.Monospace else null, lineHeight = if (code) 20.sp else 23.sp, textDirection = if (code) TextDirection.Ltr else TextDirection.Content)
    val gutter = "${lines.size}".length
    SelectionContainer { LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(14.dp)) {
        if (note != null) item { Text(note, Modifier.padding(bottom = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(lines) { i, l ->
            val mark: androidx.compose.ui.text.AnnotatedString.Builder.() -> Unit = { byLine[i]?.forEach { h -> addStyle(SpanStyle(Color.Black, background = if (h === now) Color(0xFFFFA83D) else Color(0xFFFFE98A)), h.second.first, h.second.last + 1) } }
            if (!code) Text(if (byLine[i] == null) androidx.compose.ui.text.AnnotatedString(l) else buildAnnotatedString { append(l); mark() }, Modifier.fillMaxWidth(), style = style)
            else Row {
                DisableNumbers("${i + 1}".padStart(gutter), style)
                Text(remember(l, dark, byLine[i], now) { buildAnnotatedString {
                    append(l)
                    if (l.length < 1500) for (m in word.findAll(l)) {
                        val g = when { m.groups[1] != null -> 0; m.groups[4] != null -> 1; m.groups[5] != null -> 2; else -> 3 }
                        addStyle(SpanStyle(Color(colors[g]), fontWeight = if (g == 3) FontWeight.SemiBold else null), m.range.first, m.range.last + 1)
                    }
                    mark()
                } }, style = style)
            }
        }
    } }
}

/** Every place [find] matches, as line number and position. */
@Composable private fun hitsIn(lines: List<String>, find: Finder): List<Pair<Int, IntRange>> {
    val hits by produceState(emptyList<Pair<Int, IntRange>>(), lines, find.query) {
        value = emptyList(); find.found(0)
        if (find.query.isBlank()) { find.busy = false; return@produceState }
        find.busy = true; kotlinx.coroutines.delay(200)
        val q = fold(find.query)
        val r = withContext(Dispatchers.Default) { val out = ArrayList<Pair<Int, IntRange>>(); for ((i, l) in lines.withIndex()) { if (i % 500 == 0) ensureActive(); for (h in fold(l).find(q)) out.add(i to h); if (out.size > 20000) break }; out }
        value = r; find.found(r.size); find.busy = false
    }
    return hits
}

@Composable private fun DisableNumbers(n: String, style: TextStyle) = androidx.compose.foundation.text.selection.DisableSelection {
    Text(n, Modifier.padding(end = 12.dp), style = style, color = MaterialTheme.colorScheme.outline)
}

/** For anything Lens cannot draw: readable words, or the bytes themselves. */
@Composable fun Raw(f: LensFile, note: String, hexFirst: Boolean = false) {
    val file = f.file ?: return Message(note)
    var tab by remember(f, hexFirst) { mutableIntStateOf(if (hexFirst) 1 else 0) }
    Column(Modifier.fillMaxSize()) {
        Text(note, Modifier.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TabRow(tab) { listOf(tr("Readable text"), tr("Bytes")).forEachIndexed { i, s -> Tab(tab == i, { tab = i }, text = { Text(s) }) } }
        if (tab == 0) {
            val s by produceState<List<String>?>(null, f) { value = withContext(Dispatchers.IO) { readStart(file, TEXT_LIMIT).let { b -> if (TextDecode.looksLikeText(b)) TextDecode.splitLines(TextDecode.decode(b)) else TextDecode.strings(b).flatMap { it.chunked(2000) } } } }
            val v = s
            if (v == null) Busy() else if (v.isEmpty()) Message(tr("There are no readable words in it.")) else TextLines(v, false, null)
        } else Hex(file)
    }
}

@Composable private fun Hex(file: File) = LeftToRight { HexBox(file) }

@Composable private fun HexBox(file: File) {
    val raf = remember(file) { RandomAccessFile(file, "r") }
    DisposableEffect(raf) { onDispose { raf.close() } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val per = if (maxWidth > 620.dp) 16 else 8
        val size = remember(file) { file.length() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            items(((size + per - 1) / per).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) { i ->
                val line = remember(i, per) {
                    val b = ByteArray(per); raf.seek(i.toLong() * per); val n = raf.read(b).coerceAtLeast(0)
                    "%08x  ".format(i.toLong() * per) + (0 until per).joinToString(" ") { if (it < n) "%02x".format(b[it]) else "  " } + "  " +
                        (0 until n).joinToString("") { b[it].toInt().toChar().let { c -> if (c.code in 32..126) c.toString() else "·" } }
                }
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

// ---- Formatted pages ----

private const val CSS = """<meta name=viewport content="width=device-width,initial-scale=1"><style>
:root{color-scheme:light dark}body{font:17px/1.65 sans-serif;margin:0 auto;padding:18px;max-width:760px;overflow-wrap:anywhere}
img{max-width:100%;height:auto}table{border-collapse:collapse;display:block;overflow-x:auto}td,th{border:1px solid #8886;padding:5px 9px;vertical-align:top}td p{margin:0}
pre{background:#8882;padding:12px;overflow-x:auto;border-radius:6px;font-size:14px}code{background:#8882;padding:1px 4px;border-radius:3px}
blockquote{border-inline-start:3px solid #8888;margin-inline:0;padding-inline-start:14px;opacity:.85}h1,h2,h3{line-height:1.25}
section{border:1px solid #8886;border-radius:8px;padding:14px 18px;margin-bottom:16px}section small{opacity:.6}.li p{margin:2px 0;display:inline}
.svg{background:#fff;padding:8px}.svg svg{max-width:100%;height:auto;display:block;margin:auto}</style>"""

/** Scripts are off and the app has no internet permission, so a page can only show what is in the file. */
@SuppressLint("SetJavaScriptEnabled")
@Composable private fun Web(html: String?, zip: File?, path: String? = null, styled: Boolean = true, atEnd: () -> Boolean = { false }) {
    val find = LocalFinder.current; var ready by remember { mutableIntStateOf(0) }; var web by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(web, ready, find.query) { val v = web ?: return@LaunchedEffect; find.found(0); if (find.query.isBlank()) v.clearMatches() else { kotlinx.coroutines.delay(250); v.findAllAsync(find.query.trim()) } }
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(find.at, find.total) { val n = find.total; val v = web; if (n > 0 && v != null && find.at != shown) { val d = Math.floorMod(find.at - shown, n); if (d <= n / 2) repeat(d) { v.findNext(true) } else repeat(n - d) { v.findNext(false) }; shown = find.at } }
    val z = remember(zip) { zip?.let { ZipFile(it) } }
    DisposableEffect(z) { onDispose { runCatching { z?.close() } } }
    AndroidView({ c ->
        WebView(c).apply {
            settings.run { javaScriptEnabled = false; allowFileAccess = false; allowContentAccess = false; builtInZoomControls = true; displayZoomControls = false; useWideViewPort = true; loadWithOverviewMode = true }
            web = this
            setFindListener { _, n, done -> if (done && n != find.total) { find.found(n); shown = 0; if (n > 0 && atEnd()) find.at = n - 1 else find.at = 0 } }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, u: String) { ready++ }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = !r.url.toString().startsWith(ZIP_BASE)
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    val u = r.url.toString()
                    if (u.startsWith("data:")) return null
                    val p = r.url.path?.removePrefix("/").orEmpty()
                    val data = if (u.startsWith(ZIP_BASE)) runCatching { z?.let { it.getInputStream(it.getEntry(p)).use { s -> s.readBytes() } } }.getOrNull() else null
                    val type = when (val e = Kinds.ext(p)) { "xhtml", "xml" -> "application/xhtml+xml"; "svg" -> "image/svg+xml"; "css" -> "text/css"; else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "application/octet-stream" }
                    return WebResourceResponse(type, if (type.startsWith("text") || "xml" in type) "utf-8" else null, ByteArrayInputStream(data ?: ByteArray(0)))
                }
            }
        }
    }, Modifier.fillMaxSize(), onRelease = { it.destroy() }) { v ->
        val key = path ?: html
        if (v.tag != key) {
            v.tag = key
            if (path != null) v.loadUrl(ZIP_BASE + android.net.Uri.encode(path, "/"))
            else v.loadDataWithBaseURL(ZIP_BASE, if (styled) "<!doctype html><meta charset=utf-8>$CSS$html" else html!!, "text/html", "utf-8", null)
        }
    }
}

@Composable private fun Book(file: File, spine: List<String>) {
    var at by remember(file) { mutableIntStateOf(0) }; val find = LocalFinder.current
    var back by remember { mutableStateOf(false) } // went to an earlier part, so start from its last match
    val texts = remember(file) { arrayOfNulls<Folded>(spine.size) }
    val parts by produceState(emptyList<Int>(), file, find.query) {
        value = emptyList(); if (find.query.isBlank()) return@produceState
        kotlinx.coroutines.delay(300); val q = fold(find.query)
        value = withContext(Dispatchers.IO) { ZipFile(file).use { z -> spine.indices.filter { i -> ensureActive()
            val t = texts[i] ?: fold(Office.plain(z.getInputStream(z.getEntry(spine[i])).use { TextDecode.decode(it.readBytes()) })).also { texts[i] = it }
            t.find(q).isNotEmpty() } } }
    }
    LaunchedEffect(parts, at) { find.elsewhere = parts.any { it != at } }
    DisposableEffect(parts, at) {
        find.edge = { by -> val to = if (by > 0) parts.firstOrNull { it > at } ?: parts.firstOrNull() else parts.lastOrNull { it < at } ?: parts.lastOrNull(); if (to == null || to == at) false else { back = by < 0; at = to; true } }
        onDispose { find.edge = null }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { Web(null, file, spine[at], atEnd = { back }) }
        Row(Modifier.fillMaxWidth().padding(8.dp, 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton({ at-- }, enabled = at > 0) { Text(tr("Previous")) }
            Text(tr("Part {0} of {1}", at + 1, spine.size), style = MaterialTheme.typography.labelMedium)
            TextButton({ at++ }, enabled = at < spine.size - 1) { Text(tr("Next")) }
        }
    }
}

// ---- Tables ----

@Composable private fun Sheets(all: List<Sheet>) {
    var at by remember(all) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        if (all.size > 1) ScrollableTabRow(at, edgePadding = 8.dp) { all.forEachIndexed { i, s -> Tab(at == i, { at = i }, text = { Text(s.name) }) } }
        val s = all[at]
        if (s.cut) Text(tr("Showing the first {0} rows.", s.rows.size), Modifier.padding(14.dp, 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.rows.isEmpty()) Message(tr("This sheet is empty.")) else key(at) { Table(s.rows) }
    }
}

@Composable private fun Table(rows: List<List<String>>) = LeftToRight { TableBox(rows) }

@Composable private fun TableBox(rows: List<List<String>>) {
    val widths = remember(rows) {
        val cols = rows.maxOf { it.size }
        (0 until cols).map { c -> (rows.take(200).maxOf { r -> r.getOrNull(c)?.lineSequence()?.maxOf { it.length } ?: 0 } * 8 + 22).coerceIn(56, 280).dp }
    }
    val line = MaterialTheme.colorScheme.outlineVariant
    val find = LocalFinder.current; val list = rememberLazyListState(); val side = rememberScrollState(); val dens = LocalDensity.current
    val hits by produceState(emptyList<Pair<Int, Int>>(), rows, find.query) {
        value = emptyList(); find.found(0)
        if (find.query.isBlank()) return@produceState
        kotlinx.coroutines.delay(200); val q = fold(find.query)
        val r = withContext(Dispatchers.Default) { rows.flatMapIndexed { y, row -> row.indices.filter { fold(row[it]).find(q).isNotEmpty() }.map { y to it } } }
        value = r; find.found(r.size)
    }
    val marked = remember(hits) { hits.toSet() }; val now = hits.getOrNull(find.at)
    LaunchedEffect(now) { now?.let { (y, x) -> list.scrollToItem(maxOf(0, y - 2)); side.scrollTo(with(dens) { widths.take(x).fold(0.dp) { a, b -> a + b }.roundToPx() }) } }
    SelectionContainer { Box(Modifier.fillMaxSize().horizontalScroll(side)) {
        LazyColumn(Modifier.width(widths.fold(46.dp) { a, b -> a + b }).fillMaxHeight(), list) {
            itemsIndexed(rows) { i, r ->
                Row(Modifier.height(IntrinsicSize.Min).background(if (i == 0) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)) {
                    Text("${i + 1}", Modifier.width(46.dp).fillMaxHeight().border(.5.dp, line).padding(6.dp, 7.dp), color = MaterialTheme.colorScheme.outline, fontSize = 11.sp, maxLines = 1)
                    widths.forEachIndexed { c, w ->
                        Text(r.getOrElse(c) { "" }, Modifier.width(w).fillMaxHeight().background(if (now?.first == i && now.second == c) Color(0x80FF8A00) else if (i to c in marked) Color(0x66FFE14D) else Color.Transparent).border(.5.dp, line).padding(8.dp, 6.dp), fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (i == 0) FontWeight.SemiBold else null, style = LocalTextStyle.current.copy(textDirection = TextDirection.Content))
                    }
                }
            }
        }
    } }
}

private fun database(cache: File, f: File): List<Sheet> {
    // Opened from a copy: SQLite may otherwise write next to the original.
    val copy = File.createTempFile("view", ".db", cache)
    try {
        f.copyTo(copy, true)
        return SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            val names = d.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name", null).use { q -> generateSequence { if (q.moveToNext()) q.getString(0) else null }.toList() }
            names.map { t -> runCatching {
                d.rawQuery("SELECT * FROM \"${t.replace("\"", "\"\"")}\" LIMIT 501", null).use { q ->
                    val rows = arrayListOf(q.columnNames.toList())
                    while (q.moveToNext() && rows.size <= 500) rows.add((0 until q.columnCount).map { if (q.getType(it) == Cursor.FIELD_TYPE_BLOB) "(${q.getBlob(it).size} bytes)" else q.getString(it)?.take(500) ?: "" })
                    Sheet(t, rows, q.count > 500)
                }
            }.getOrElse { Sheet(t, listOf(listOf(tr("This table can't be read."))), false) } }
        }
    } finally { File(copy.path + "-journal").delete(); copy.delete() }
}

// ---- Archives, apps, fonts ----

@Composable private fun Contents(file: File, all: List<Entry>, openFile: (File) -> Unit) {
    val c = LocalContext.current
    var dir by remember(file) { mutableStateOf("") }
    var want by remember { mutableStateOf<Entry?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(want) {
        val e = want ?: return@LaunchedEffect
        val r = withContext(Dispatchers.IO) { runCatching {
            val to = File(c.cacheDir, "inside/${(file.path + e.path).hashCode().toUInt()}/${Files.safeName(e.path.substringAfterLast('/'))}")
            to.parentFile!!.mkdirs(); to.outputStream().use { Archives.extract(file, e.path, it) }; to
        } }
        want = null
        r.onSuccess(openFile).onFailure { problem = tr("This one can't be taken out. The archive may have a password.") }
    }
    androidx.activity.compose.BackHandler(dir.isNotEmpty()) { dir = dir.dropLast(1).substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } }
    val shown = remember(dir, all) {
        val inside = all.map { it to it.path.replace('\\', '/').removePrefix("./") }.filter { it.second.startsWith(dir) && it.second != dir }
        val folders = inside.map { it.second.removePrefix(dir) }.filter { '/' in it }.map { it.substringBefore('/') }.distinct().sortedWith(natural)
        folders to inside.filter { !it.first.dir && '/' !in it.second.removePrefix(dir) }.map { it.first }.sortedWith { a, b -> natural.compare(a.path, b.path) }
    }
    if (want != null) return Busy()
    LazyColumn(Modifier.fillMaxSize()) {
        item { Text(problem ?: if (dir.isEmpty()) tr("Files inside: {0}. Tap one to look at it.", all.count { !it.dir }) else dir, Modifier.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(shown.first) { n -> ListItem({ Text(n) }, Modifier.clickable { dir = "$dir$n/" }, supportingContent = { Text(tr("Folder")) }) }
        items(shown.second) { e ->
            val n = e.path.replace('\\', '/').substringAfterLast('/')
            ListItem({ Text(n) }, Modifier.clickable { problem = null; want = e }, supportingContent = { Text(Files.sizeText(e.size)) }, leadingContent = { Badge(Kinds.ext(n), Kinds.detect(n, null, ByteArray(0)), 38.dp) })
        }
    }
}

@Composable private fun Apk(f: LensFile, file: File) {
    val pm = LocalContext.current.packageManager
    Loaded(f, { pm.getPackageArchiveInfo(file.path, android.content.pm.PackageManager.GET_PERMISSIONS)?.also { it.applicationInfo?.run { sourceDir = file.path; publicSourceDir = file.path } } }) { p ->
        val installed = remember(p) { runCatching { pm.getPackageInfo(p.packageName, 0).versionName }.getOrNull() }
        val icon = remember(p) { runCatching { p.applicationInfo!!.loadIcon(pm) }.getOrNull() }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(8.dp)) {
            AndroidView({ ImageView(it) }, Modifier.size(80.dp)) { it.setImageDrawable(icon) }
            Text(p.applicationInfo?.loadLabel(pm)?.toString() ?: p.packageName, style = MaterialTheme.typography.headlineSmall)
            Text(tr("Version {0}", p.versionName ?: "?") + "\n${p.packageName}" + (installed?.let { "\n" + tr("Installed now: {0}", it) } ?: ""))
            Text(tr("Permissions it asks for"), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
            val perms = p.requestedPermissions?.toList().orEmpty()
            Text(if (perms.isEmpty()) tr("None") else perms.joinToString("\n") { it.removePrefix("android.permission.") }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun FontSample(t: android.graphics.Typeface) {
    val fam = remember(t) { FontFamily(androidx.compose.ui.text.font.Typeface(t)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp), Arrangement.spacedBy(18.dp)) {
        for (size in listOf(44, 28, 18)) { Text("The quick brown fox jumps over the lazy dog", fontFamily = fam, fontSize = size.sp, lineHeight = (size * 1.3).sp); Text("نص حكيم له سر قاطع وذو شأن عظيم", Modifier.fillMaxWidth(), fontFamily = fam, fontSize = size.sp, lineHeight = (size * 1.6).sp, style = TextStyle(textDirection = TextDirection.Content)) }
        Text("ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 !?&@#%()[]{}\nابتثجحخدذرزسشصضطظعغفقكلمنهوي\n٠١٢٣٤٥٦٧٨٩", fontFamily = fam, fontSize = 24.sp, lineHeight = 38.sp)
    }
}
