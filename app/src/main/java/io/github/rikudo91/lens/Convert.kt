package io.github.rikudo91.lens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import io.github.rikudo91.lens.core.*
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Turns pictures into other formats. Nothing here changes the original file. */
object Convert {
    enum class To(val title: String, val ext: String) { JPG("JPG", "jpg"), PNG("PNG", "png"), WEBP("WebP", "webp"), PDF("PDF", "pdf") }

    val pictures = setOf(Kind.IMAGE, Kind.PSD, Kind.TIFF, Kind.ART)
    /** Large enough for a 48-megapixel photo, small enough to stay in memory. */
    private const val SIDE = 8192

    fun decode(src: ImageDecoder.Source, max: Int, editable: Boolean = false): android.graphics.drawable.Drawable = ImageDecoder.decodeDrawable(src) { d, info, _ ->
        val big = maxOf(info.size.width, info.size.height)
        if (big > max) d.setTargetSize((info.size.width.toLong() * max / big).toInt().coerceAtLeast(1), (info.size.height.toLong() * max / big).toInt().coerceAtLeast(1))
        if (editable) d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setOnPartialImageListener { true } // show what there is of a cut-off picture
    }

    fun bitmap(c: Context, f: File, kind: Kind, max: Int = SIDE): Bitmap {
        fun px(p: Pixels) = Bitmap.createBitmap(p.argb, p.w, p.h, Bitmap.Config.ARGB_8888)
        fun inside() = (Clip.preview(c.cacheDir, f) ?: Embedded.find(f)?.let { (decode(ImageDecoder.createSource(ByteBuffer.wrap(it)), max, true) as BitmapDrawable).bitmap }) ?: throw IOException(tr("Lens can't read this picture."))
        return when (kind) {
            Kind.PSD -> runCatching { px(Psd.read(f, max)) }.getOrElse { inside() }
            Kind.TIFF -> runCatching { px(Tiff.read(f, max)) }.getOrElse { inside() }
            Kind.ART -> inside()
            else -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
                val big = maxOf(info.size.width, info.size.height)
                if (big > max) d.setTargetSize((info.size.width.toLong() * max / big).toInt().coerceAtLeast(1), (info.size.height.toLong() * max / big).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
    }

    /** JPG has no transparency; without this, clear areas turn black. */
    private fun onWhite(b: Bitmap): Bitmap = if (!b.hasAlpha()) b else Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { Canvas(it).run { drawColor(Color.WHITE); drawBitmap(b, 0f, 0f, null) } }

    fun picture(c: Context, f: LensFile, to: To, out: File) {
        val b = bitmap(c, f.file!!, f.kind)
        out.outputStream().use { o -> when (to) {
            To.JPG -> onWhite(b).compress(Bitmap.CompressFormat.JPEG, 93, o)
            To.PNG -> b.compress(Bitmap.CompressFormat.PNG, 100, o)
            To.WEBP -> b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, o)
            To.PDF -> error("")
        } }.let { if (!it) throw IOException(tr("Lens couldn't make that picture.")) }
        if (to == To.JPG && f.kind == Kind.IMAGE) runCatching { keepDetails(f.file, out) }
    }

    /** When and with what the photo was taken; its rotation is already applied to the pixels. */
    private fun keepDetails(from: File, to: File) {
        val a = ExifInterface(from); val b = ExifInterface(to)
        for (t in listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT)) a.getAttribute(t)?.let { b.setAttribute(t, it) }
        a.latLong?.let { b.setLatLong(it[0], it[1]) }
        b.saveAttributes()
    }

    /** One page per picture, each page shaped like its picture. */
    fun pdf(c: Context, all: List<LensFile>, out: File) {
        PDFBoxResourceLoader.init(c.applicationContext)
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { d ->
            for (f in all) {
                val b = onWhite(bitmap(c, f.file!!, f.kind, 3500))
                val k = 842f / maxOf(b.width, b.height); val r = PDRectangle(b.width * k, b.height * k)
                val page = PDPage(r); d.addPage(page)
                val img = JPEGFactory.createFromImage(d, b, .92f)
                PDPageContentStream(d, page).use { it.drawImage(img, 0f, 0f, r.width, r.height) }
                b.recycle()
            }
            d.save(out)
        }
    }
}

/** Clip Studio's own preview. */
object Clip {
    fun preview(cache: File, f: File): Bitmap? {
        if (Kinds.ext(f.name) != "clip") return null
        val db = File.createTempFile("clip", ".db", cache)
        try {
            if (!Embedded.clipDatabase(f, db)) return null
            // A preview is often larger than the 2 MB a database row may return at once.
            return android.database.sqlite.SQLiteDatabase.openDatabase(db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { d ->
                val size = d.rawQuery("SELECT length(ImageData) FROM CanvasPreview LIMIT 1", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                val out = java.io.ByteArrayOutputStream(size); var at = 1
                while (at <= size) { d.rawQuery("SELECT substr(ImageData, $at, 1000000) FROM CanvasPreview LIMIT 1", null).use { it.moveToFirst(); out.write(it.getBlob(0)) }; at += 1000000 }
                android.graphics.BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
            }
        } catch (_: Exception) { return null } finally { db.delete() }
    }
}

object Location {
    fun of(f: File): DoubleArray? = runCatching { ExifInterface(f).latLong }.getOrNull()

    private val gps = ExifInterface::class.java.fields.filter { it.name.startsWith("TAG_GPS_") }.map { it.get(null) as String }

    /** Any trace of a place: photo tags, editing notes, or the clip hidden in a motion photo. */
    fun traces(f: File): Boolean {
        val e = ExifInterface(f)
        if (gps.any { e.getAttribute(it) != null }) return true
        val s = String(f.readBytes(), Charsets.ISO_8859_1)
        return "GPSLatitude" in s || "\u00a9xyz" in s || "com.apple.quicktime.location" in s
    }

    /** A copy without the place. If tags can't simply be removed, the picture is saved afresh as a JPG. */
    fun strip(c: Context, f: LensFile): File {
        val dir = File(c.cacheDir, "outgoing/${System.nanoTime()}").apply { mkdirs() }
        val copy = File(dir, f.name); f.file!!.copyTo(copy)
        val clean = runCatching { ExifInterface(copy).run { gps.forEach { setAttribute(it, null) }; saveAttributes() }; !traces(copy) }.getOrDefault(false)
        if (clean) return copy
        copy.delete()
        val fresh = File(dir, f.name.removeSuffix(".${f.name.substringAfterLast('.')}") + ".jpg")
        fresh.outputStream().use { onWhiteJpeg(Convert.bitmap(c, f.file, f.kind), it) }
        if (traces(fresh)) { fresh.delete(); throw IOException(tr("Lens couldn't remove the location, so nothing was shared.")) }
        return fresh
    }

    private fun onWhiteJpeg(b: Bitmap, o: java.io.OutputStream) = b.compress(Bitmap.CompressFormat.JPEG, 95, o)
}

class PageRef(val file: File, val index: Int)

object PdfPages {
    /** Writes the given pages, in this order, into a new PDF. */
    fun write(c: Context, pages: List<PageRef>, out: File) {
        PDFBoxResourceLoader.init(c.applicationContext)
        val open = HashMap<File, PDDocument>()
        try {
            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { d ->
                for (p in pages) {
                    val src = open.getOrPut(p.file) { PDDocument.load(p.file, MemoryUsageSetting.setupTempFileOnly()) }
                    val from = src.getPage(p.index)
                    d.importPage(from).run { resources = from.resources; mediaBox = from.mediaBox; cropBox = from.cropBox; rotation = from.rotation }
                }
                d.save(out)
            }
        } catch (e: Exception) { out.delete(); throw e } finally { open.values.forEach { runCatching { it.close() } } }
    }
}
