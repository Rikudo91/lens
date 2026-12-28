package io.github.rikudo91.lens

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.webkit.MimeTypeMap

/** [fits]: the app names this type itself, rather than accepting any file at all. */
class Target(val label: String, val icon: Drawable, val component: ComponentName, val mime: String, val fits: Boolean)

object OpenWith {
    /** Types Android itself does not know. */
    private val extra = mapOf(
        "psd" to "image/vnd.adobe.photoshop", "psb" to "image/vnd.adobe.photoshop", "ai" to "application/postscript",
        "epub" to "application/epub+zip", "mobi" to "application/x-mobipocket-ebook", "azw3" to "application/vnd.amazon.ebook",
        "djvu" to "image/vnd.djvu", "cbz" to "application/vnd.comicbook+zip", "cbr" to "application/vnd.comicbook-rar",
        "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar", "md" to "text/markdown", "json" to "application/json",
        "kra" to "application/x-krita", "ora" to "image/openraster", "blend" to "application/x-blender", "stl" to "model/stl",
        "obj" to "model/obj", "gcode" to "text/x-gcode", "dwg" to "image/vnd.dwg", "dxf" to "image/vnd.dxf", "srt" to "application/x-subrip",
        "ttf" to "font/ttf", "otf" to "font/otf", "db" to "application/vnd.sqlite3", "sqlite" to "application/vnd.sqlite3", "gpx" to "application/gpx+xml",
        "kt" to "text/x-kotlin", "py" to "text/x-python", "apk" to "application/vnd.android.package-archive",
    )

    fun mimeOf(ext: String, given: String?): String =
        given ?: extra[ext] ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"

    private fun view(uri: Uri, mime: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)

    fun targets(c: Context, f: LensFile): List<Target> {
        val pm = c.packageManager
        val mimes = listOfNotNull(f.mime, mimeOf(f.ext, null), extra[f.ext], "application/octet-stream").distinct()
        val found = LinkedHashMap<ComponentName, Target>()
        for (m in mimes) for (r in pm.queryIntentActivities(view(f.uri, m), PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER)) {
            val a = r.activityInfo
            if (a.packageName == c.packageName || !a.exported) continue
            val name = ComponentName(a.packageName, a.name)
            val fits = m != "application/octet-stream" && !catchAll(r)
            val old = found[name]
            if (old == null || (fits && !old.fits)) found[name] = Target(r.loadLabel(pm).toString(), r.loadIcon(pm), name, m, fits)
        }
        return found.values.sortedWith(compareBy({ !it.fits }, { it.label.lowercase() }))
    }

    private fun catchAll(r: ResolveInfo): Boolean {
        val f = r.filter ?: return false
        return f.countDataTypes() == 0 || (0 until f.countDataTypes()).any { f.getDataType(it) == "*" || f.getDataType(it) == "*/*" }
    }

    fun key(f: LensFile) = f.ext.ifEmpty { f.mime ?: "none" }

    /** The app on the button: the person's choice, else the first that names this type. */
    fun main(f: LensFile, all: List<Target>): Target? {
        val chosen = Library.data.mainApp[key(f)]
        return all.firstOrNull { it.component.flattenToString() == chosen } ?: all.firstOrNull { it.fits } ?: all.firstOrNull()
    }

    fun launch(c: Context, f: LensFile, t: Target) {
        val i = view(f.uri, t.mime).setComponent(t.component)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Editors save back only into the person's own file, never into a temporary copy.
        if (f.real) i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        c.startActivity(i)
    }

    fun shareSheet(c: Context, f: LensFile) = c.startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(mimeOf(f.ext, f.mime)).putExtra(Intent.EXTRA_STREAM, f.uri)
            .apply { clipData = android.content.ClipData.newRawUri(null, f.uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}
