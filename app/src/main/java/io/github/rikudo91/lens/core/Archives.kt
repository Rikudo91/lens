package io.github.rikudo91.lens.core

import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.CompressorStreamFactory
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class Entry(val path: String, val size: Long, val dir: Boolean)

object Archives {
    private fun head(f: File) = f.inputStream().use { i -> ByteArray(6).also { i.read(it) } }
    private fun isZip(h: ByteArray) = h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte()
    private fun is7z(h: ByteArray) = h[0] == '7'.code.toByte() && h[1] == 'z'.code.toByte()

    private fun isRar(h: ByteArray) = String(h, 0, 4, Charsets.ISO_8859_1) == "Rar!"
    private fun name(h: FileHeader) = h.fileName.replace('\\', '/')

    private fun stream(f: File, h: ByteArray): InputStream {
        val raw = BufferedInputStream(f.inputStream(), 1 shl 16)
        val c = when {
            h[0] == 0x1f.toByte() && h[1] == 0x8b.toByte() -> CompressorStreamFactory.GZIP
            h[0] == 'B'.code.toByte() && h[1] == 'Z'.code.toByte() -> CompressorStreamFactory.BZIP2
            h[0] == 0xfd.toByte() && h[1] == '7'.code.toByte() -> CompressorStreamFactory.XZ
            else -> return raw
        }
        return BufferedInputStream(CompressorStreamFactory(true).createCompressorInputStream(c, raw), 1 shl 16)
    }

    /** A tar inside the stream, or null when it is one compressed file. */
    private fun tar(s: InputStream): ArchiveInputStream<*>? {
        s.mark(1024); val b = ByteArray(512); var n = 0
        while (n < 512) { val k = s.read(b, n, 512 - n); if (k < 0) break; n += k }
        s.reset()
        return if (n == 512 && String(b, 257, 5, Charsets.ISO_8859_1) == "ustar") TarArchiveInputStream(s) else null
    }

    private fun innerName(f: File) = f.name.substringBeforeLast('.').ifEmpty { f.name }

    fun list(f: File, max: Int = 20000): List<Entry> {
        val h = head(f)
        if (isZip(h)) return ZipFile.builder().setFile(f).get().use { z -> z.entries.asSequence().take(max).map { Entry(it.name, it.size, it.isDirectory) }.toList() }
        if (is7z(h)) return SevenZFile.builder().setFile(f).get().use { z -> z.entries.take(max).map { Entry(it.name ?: "?", it.size, it.isDirectory) } }
        if (isRar(h)) return Archive(f).use { a -> a.fileHeaders.take(max).map { Entry(name(it), it.fullUnpackSize, it.isDirectory) } }
        return stream(f, h).use { s ->
            val t = tar(s) ?: return listOf(Entry(innerName(f), -1, false))
            generateSequence { t.nextEntry }.take(max).map { Entry(it.name, it.size, it.isDirectory) }.toList()
        }
    }

    /** Copies one file out. The caller chooses the destination, so names in the archive cannot escape it. */
    fun extract(f: File, path: String, out: OutputStream) {
        val h = head(f)
        if (isZip(h)) return ZipFile.builder().setFile(f).get().use { z -> z.getInputStream(z.getEntry(path)).use { it.copyTo(out) }; Unit }
        if (is7z(h)) return SevenZFile.builder().setFile(f).get().use { z -> z.getInputStream(z.entries.first { it.name == path }).use { it.copyTo(out) }; Unit }
        if (isRar(h)) return Archive(f).use { a -> a.extractFile(a.fileHeaders.first { name(it) == path }, out) }
        stream(f, h).use { s ->
            val t = tar(s) ?: run { s.copyTo(out); return }
            while (true) { val e = t.nextEntry ?: error("Not found"); if (e.name == path) { t.copyTo(out); return } }
        }
    }
}
