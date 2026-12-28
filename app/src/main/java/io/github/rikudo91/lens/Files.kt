package io.github.rikudo91.lens

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.Os
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import io.github.rikudo91.lens.core.Kind
import io.github.rikudo91.lens.core.Kinds
import java.io.File
import java.io.IOException

/**
 * A file being looked at. [file] is readable directly; [real] says it is the person's own file
 * rather than Lens's temporary copy of something another app handed over.
 */
data class LensFile(val uri: Uri, val file: File?, val real: Boolean, val name: String, val size: Long, val mime: String?, val kind: Kind, val print: String) {
    val ext get() = Kinds.ext(name)
    val key get() = if (real) file!!.path else "shared:$print"
}

object Files {
    fun hasAccess() = Environment.isExternalStorageManager()

    /** Slow; call off the main thread. */
    fun open(c: Context, uri: Uri, mimeHint: String?): LensFile {
        if (uri.scheme == "file") {
            val f = File(uri.path!!).canonicalFile
            // Another app could otherwise point Lens at its own private data.
            if (f.path.startsWith(c.dataDir.canonicalPath) && !f.path.startsWith(c.cacheDir.canonicalPath)) throw IOException(tr("Not available"))
            if (!f.canRead()) throw IOException(if (hasAccess()) tr("This file can't be read.") else tr("Lens needs file access to open this. Allow it from the Lens home screen."))
            return fromFile(c, f, mimeHint)
        }
        val cr = c.contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"; var size = -1L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { q ->
                if (q.moveToFirst()) {
                    q.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i -> q.getString(i)?.let { name = it } }
                    q.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !q.isNull(it) }?.let { size = q.getLong(it) }
                }
            }
        }
        name = safeName(name)
        val mime = (runCatching { cr.getType(uri) }.getOrNull() ?: mimeHint)?.takeUnless { it == "application/octet-stream" || it.endsWith("/*") }
        if (Kinds.ext(name).isEmpty()) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { name = "$name.$it" }

        realPath(c, uri)?.let { return fromFile(c, it, mime) }

        val head = ByteArray(8192); var n = 0
        val print = cr.openInputStream(uri)?.use { s ->
            while (n < head.size) { val k = s.read(head, n, head.size - n); if (k < 0) break; n += k }
            Library.print(size, java.io.SequenceInputStream(head.copyOf(n).inputStream(), s))
        } ?: throw IOException(tr("The other app didn't hand over the file."))
        val kind = Kinds.detect(name, mime, head.copyOf(n))
        // Media players read straight from the other app; no need to copy a film first.
        if (kind == Kind.VIDEO || kind == Kind.AUDIO) return LensFile(uri, null, false, name, size, mime, kind, print)
        val copy = File(c.cacheDir, "incoming/$print/$name").apply { parentFile!!.mkdirs() }
        if (!copy.exists() || copy.length() != size) cr.openInputStream(uri)!!.use { i -> copy.outputStream().use { i.copyTo(it) } }
        copy.setLastModified(System.currentTimeMillis())
        return LensFile(uri, copy, false, name, copy.length(), mime, kind, copy.inputStream().use { Library.print(copy.length(), it) })
    }

    fun fromFile(c: Context, f: File, mime: String?): LensFile {
        val head = f.inputStream().use { s -> val b = ByteArray(8192); val n = s.read(b); if (n > 0) b.copyOf(n) else ByteArray(0) }
        val real = !f.path.startsWith(c.cacheDir.canonicalPath)
        val uri = runCatching { share(c, f) }.getOrElse {
            // Outside shared storage; other apps can only be given a copy.
            return fromFile(c, f.copyTo(File(c.cacheDir, "incoming/${f.path.hashCode().toUInt()}/${f.name}"), true), mime)
        }
        return LensFile(uri, f, real, f.name, f.length(), mime, Kinds.detect(f.name, mime, head), f.inputStream().use { Library.print(f.length(), it) })
    }

    fun share(c: Context, f: File): Uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)

    /** The file behind a content link, when it sits in shared storage: the open descriptor knows its own path. */
    private fun realPath(c: Context, uri: Uri): File? = runCatching {
        c.contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
            val f = File(normalize(Os.readlink("/proc/self/fd/${fd.fd}")))
            f.takeIf { (it.path.startsWith("/storage/") || it.canonicalPath.startsWith(c.cacheDir.canonicalPath)) && it.canRead() && it.length() == fd.statSize }
        }
    }.getOrNull()

    fun normalize(p: String): String = p
        .replace(Regex("^/data/media/(\\d+)/"), "/storage/emulated/$1/")
        .replace(Regex("^/mnt/(?:user|pass_through|runtime/\\w+|androidwritable)/\\d+/"), "/storage/")
        .replace(Regex("^/mnt/media_rw/"), "/storage/")

    fun safeName(n: String) = n.replace(Regex("[/\\\\\u0000-\u001f:*?\"<>|]"), "_").trim().trimStart('.').take(180).ifEmpty { "file" }

    fun nameProblem(n: String): String? = when {
        n.isBlank() || n == "." || n == ".." -> tr("Type a name.")
        n.any { it in "/\\:*?\"<>|" || it < ' ' } -> tr("A name can't contain / \\ : * ? \" < > |")
        n.toByteArray().size > 255 -> tr("That name is too long.")
        else -> null
    }

    fun rename(c: Context, f: File, name: String): File {
        nameProblem(name)?.let { throw IOException(it) }
        val to = File(f.parentFile, name)
        if (to == f) return f
        // Changing only capitals finds "itself" on Android storage.
        if (to.exists() && !name.equals(f.name, true)) throw IOException(tr("There is already a \"{0}\" in this folder.", name))
        if (!f.renameTo(to)) throw IOException(tr("Android refused to rename this file."))
        moved(c, f, to); return to
    }

    fun move(c: Context, f: File, dir: File): File = if (dir == f.parentFile) f else moveTo(c, f, free(dir, f.name))

    /** [to] must not exist yet. */
    fun moveTo(c: Context, f: File, to: File): File {
        if (!f.renameTo(to)) { // another drive
            copyChecked(f, to)
            if (!f.delete()) { to.delete(); throw IOException(tr("Android refused to move this file.")) }
        }
        moved(c, f, to); return to
    }

    fun saveCopy(c: Context, src: LensFile, name: String, dir: File): File {
        nameProblem(name)?.let { throw IOException(it) }
        val to = free(dir, name)
        if (src.file != null) copyChecked(src.file, to)
        else try { c.contentResolver.openInputStream(src.uri)!!.use { i -> to.outputStream().use { i.copyTo(it) } } } catch (e: Exception) { to.delete(); throw e }
        scan(c, to); return to
    }

    private fun copyChecked(f: File, to: File) {
        try {
            f.inputStream().use { i -> to.outputStream().use { o -> i.copyTo(o, 1 shl 16); o.fd.sync() } }
            if (to.length() != f.length()) throw IOException(tr("The copy came out incomplete."))
            to.setLastModified(f.lastModified())
        } catch (e: Exception) { to.delete(); throw e }
    }

    /** Never overwrites: "photo.jpg" becomes "photo (2).jpg" if taken. */
    fun free(dir: File, name: String): File {
        var f = File(dir, name); var n = 2
        val ext = Kinds.ext(name).let { if (it.isEmpty()) "" else name.takeLast(it.length + 1) }
        while (f.exists()) f = File(dir, "${name.removeSuffix(ext)} (${n++})$ext")
        return f
    }

    private fun moved(c: Context, from: File, to: File) {
        Library.update(from.path) { it.copy(path = to.path, name = to.name) }
        scan(c, from, to)
    }

    private fun scan(c: Context, vararg f: File) = MediaScannerConnection.scanFile(c, f.map { it.path }.toTypedArray(), null, null)

    fun roots(c: Context): List<Pair<String, File>> = c.getSystemService(StorageManager::class.java).storageVolumes
        .mapNotNull { v -> v.directory?.let { v.getDescription(c) to it } }

    /** Drops yesterday's temporary copies. */
    fun tidy(c: Context) {
        for (d in listOf("incoming", "inside", "outgoing")) File(c.cacheDir, d).listFiles()?.forEach { k ->
            if ((k.walk().maxOfOrNull { it.lastModified() } ?: 0) < System.currentTimeMillis() - 86_400_000) k.deleteRecursively()
        }
    }

    /** Puts a finished file next to the original, or in [dir], under a free name. */
    fun keep(c: Context, made: File, dir: File, name: String): File {
        val to = free(dir, safeName(name)); copyChecked(made, to); made.delete(); scan(c, to); return to
    }

    fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60000
        return when { m < 1 -> tr("Just now"); m < 60 -> tr("{0} min ago", m); m < 1440 -> tr("{0} h ago", m / 60); m < 2880 -> tr("Yesterday"); else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, if (Library.data.arabic) java.util.Locale("ar") else java.util.Locale.getDefault()).format(t) }
    }

    fun sizeText(n: Long): String = when {
        n < 0 -> tr("size unknown")
        n < 1000 -> tr("{0} bytes", n)
        n < 1_000_000 -> tr("{0} KB", "%.0f".format(n / 1e3))
        n < 1_000_000_000 -> tr("{0} MB", "%.1f".format(n / 1e6))
        else -> tr("{0} GB", "%.2f".format(n / 1e9))
    }
}
