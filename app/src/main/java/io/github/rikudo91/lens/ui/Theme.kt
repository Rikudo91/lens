package io.github.rikudo91.lens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.rikudo91.lens.Library
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rikudo91.lens.core.Kind

private val Light = lightColorScheme(
    primary = Color(0xFF0B5C56), onPrimary = Color.White, primaryContainer = Color(0xFFCFE6E2), onPrimaryContainer = Color(0xFF06302D),
    secondary = Color(0xFF8A5A00), secondaryContainer = Color(0xFFDCE7E5), onSecondaryContainer = Color(0xFF1B2B29),
    background = Color(0xFFF4F6F5), onBackground = Color(0xFF17201F), surface = Color(0xFFF4F6F5), onSurface = Color(0xFF17201F),
    surfaceVariant = Color(0xFFE3E9E7), onSurfaceVariant = Color(0xFF4B5957), outline = Color(0xFF7B8987), outlineVariant = Color(0xFFCBD4D2),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFECF0EF), surfaceContainerHigh = Color(0xFFE6ECEA), surfaceContainerHighest = Color(0xFFE0E7E5),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8CD0C8), onPrimary = Color(0xFF003733), primaryContainer = Color(0xFF16504B), onPrimaryContainer = Color(0xFFCDEDE8),
    secondary = Color(0xFFE8B25A), secondaryContainer = Color(0xFF2B3A38), onSecondaryContainer = Color(0xFFD9E5E3),
    background = Color(0xFF111514), onBackground = Color(0xFFE1E7E5), surface = Color(0xFF111514), onSurface = Color(0xFFE1E7E5),
    surfaceVariant = Color(0xFF2A3331), onSurfaceVariant = Color(0xFFAAB8B5), outline = Color(0xFF76837F), outlineVariant = Color(0xFF38433F),
    surfaceContainerLow = Color(0xFF191F1D), surfaceContainer = Color(0xFF1D2422), surfaceContainerHigh = Color(0xFF262E2C), surfaceContainerHighest = Color(0xFF303937),
)

@Composable fun LensTheme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) Dark else Light) {
    CompositionLocalProvider(LocalLayoutDirection provides if (Library.data.arabic) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content)
}

/** Code, bytes, tables and pictures read left to right in every language. */
@Composable fun LeftToRight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

val LabelNames = listOf("None", "Red", "Orange", "Yellow", "Green", "Blue", "Purple", "Grey")
val LabelColors = listOf(Color.Transparent, Color(0xFFD9483B), Color(0xFFE8833A), Color(0xFFE3B52C), Color(0xFF4E9F54), Color(0xFF3F7FC4), Color(0xFF8E63B8), Color(0xFF8A9492))

private fun kindColor(k: Kind) = when (k) {
    Kind.IMAGE, Kind.SVG, Kind.PSD, Kind.TIFF, Kind.ART -> Color(0xFF3B6FA5)
    Kind.PDF, Kind.DOC, Kind.EPUB, Kind.SLIDES -> Color(0xFFA8433A)
    Kind.VIDEO, Kind.AUDIO, Kind.COMIC -> Color(0xFF7A529E)
    Kind.SHEET, Kind.CSV, Kind.DATABASE -> Color(0xFF3C7D45)
    else -> Color(0xFF5B6866)
}

@Composable fun Badge(ext: String, kind: Kind, size: Dp = 44.dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 14.dp, bottomEnd = 6.dp, bottomStart = 6.dp)).background(kindColor(kind)),
    contentAlignment = Alignment.Center,
) { Text(ext.ifEmpty { "?" }.take(5).uppercase(), color = Color.White, fontSize = if (ext.length > 3) 10.sp else 13.sp, fontWeight = FontWeight.Bold, maxLines = 1) }

@Composable fun Message(title: String, body: String = "", action: (@Composable () -> Unit)? = null) = Column(
    Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (body.isNotEmpty()) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
    action?.invoke()
}

/** Keeps the end of a long name, where the extension and numbering are. */
fun shortName(n: String, max: Int = 34) = if (n.length <= max) n else n.take(max - 13) + "…" + n.takeLast(12)

@Composable fun Busy() = Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
