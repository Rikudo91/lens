package io.github.rikudo91.lens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.File

/** Android remembers "Always" separately for each type, so the setup screen goes through them one by one. */
class FileType(val title: String, val ext: String, val mime: String)

sealed interface Owner {
    data object Lens : Owner
    data object Nobody : Owner
    class Other(val label: String, val pkg: String) : Owner
}

object Defaults {
    val types = listOf(
        FileType("Photos (JPG)", "jpg", "image/jpeg"), FileType("PNG images", "png", "image/png"), FileType("WebP images", "webp", "image/webp"),
        FileType("GIFs", "gif", "image/gif"), FileType("iPhone photos (HEIC)", "heic", "image/heic"), FileType("SVG", "svg", "image/svg+xml"),
        FileType("Photoshop", "psd", "image/vnd.adobe.photoshop"),
        FileType("PDF", "pdf", "application/pdf"), FileType("Books (EPUB)", "epub", "application/epub+zip"),
        FileType("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        FileType("Excel", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        FileType("PowerPoint", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        FileType("Text", "txt", "text/plain"), FileType("CSV tables", "csv", "text/csv"), FileType("Web pages", "html", "text/html"), FileType("JSON", "json", "application/json"),
        FileType("MP4 videos", "mp4", "video/mp4"), FileType("MKV videos", "mkv", "video/x-matroska"),
        FileType("MP3 audio", "mp3", "audio/mpeg"), FileType("M4A audio", "m4a", "audio/mp4"),
        FileType("ZIP archives", "zip", "application/zip"), FileType("7z archives", "7z", "application/x-7z-compressed"),
        FileType("Everything unknown", "lens", "application/octet-stream"),
    )

    private fun intent(c: Context, t: FileType): Intent {
        val f = File(c.cacheDir, "setup/Lens sample.${t.ext}")
        return Intent(Intent.ACTION_VIEW).setDataAndType(Files.share(c, f), t.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun owner(c: Context, t: FileType): Owner {
        val r = c.packageManager.resolveActivity(intent(c, t), PackageManager.MATCH_DEFAULT_ONLY) ?: return Owner.Nobody
        val pkg = r.activityInfo.packageName
        return when {
            pkg == c.packageName -> Owner.Lens
            // Android answers with its own chooser when nothing is set.
            r.activityInfo.name.contains("Resolver") || r.activityInfo.name.contains("Chooser") || pkg == "android" -> Owner.Nobody
            else -> Owner.Other(r.loadLabel(c.packageManager).toString(), pkg)
        }
    }

    fun ask(c: Context, t: FileType) {
        val f = File(c.cacheDir, "setup/Lens sample.${t.ext}").apply { parentFile!!.mkdirs() }
        if (!f.exists()) when (t.ext) {
            "pdf" -> PdfDocument().run {
                val p = startPage(PdfDocument.PageInfo.Builder(400, 300, 1).create()); draw(p.canvas); finishPage(p)
                f.outputStream().use(::writeTo); close()
            }
            "jpg", "png", "webp" -> {
                val b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888); Canvas(b).run { scale(2f, 2f); draw(this) }
                f.outputStream().use { b.compress(if (t.ext == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
            }
            else -> f.writeText(tr("Lens now opens this type of file."))
        }
        c.startActivity(intent(c, t))
    }

    private fun draw(c: Canvas) {
        c.drawColor(Color.WHITE)
        c.drawText(tr("Lens now opens this type of file."), 40f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f })
    }
}
