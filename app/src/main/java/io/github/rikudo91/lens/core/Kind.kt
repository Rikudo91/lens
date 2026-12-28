package io.github.rikudo91.lens.core

enum class Kind(val label: String) {
    IMAGE("Image"), SVG("Vector image"), PSD("Layered image"), TIFF("TIFF image"), ART("Artwork"),
    PDF("PDF"), VIDEO("Video"), AUDIO("Audio"),
    TEXT("Text"), MARKDOWN("Markdown"), HTML("Web page"),
    CSV("Table"), SHEET("Spreadsheet"), DOC("Document"), SLIDES("Slides"),
    EPUB("Book"), COMIC("Comic"), ARCHIVE("Archive"), APK("Android app"),
    FONT("Font"), MODEL("3D model"), DATABASE("Database"), UNKNOWN("File")
}

object Kinds {
    private val byExt: Map<String, Kind> = buildMap {
        fun put(k: Kind, exts: String) = exts.split(' ').forEach { put(it, k) }
        put(Kind.IMAGE, "jpg jpeg jpe jfif png gif webp bmp dib ico cur heic heif avif wbmp dng cr2 nef nrw arw rw2 orf pef srw raf")
        put(Kind.SVG, "svg")
        put(Kind.PSD, "psd psb")
        put(Kind.TIFF, "tif tiff")
        put(Kind.ART, "procreate clip kra ora afphoto afdesign afpub af sketch fig xd cdr indd blend skp dwg cr3")
        put(Kind.PDF, "pdf ai")
        put(Kind.VIDEO, "mp4 m4v mkv webm mov avi 3gp 3g2 flv mpg mpeg mts m2ts vob ogv wmv")
        put(Kind.AUDIO, "mp3 m4a m4b aac ogg oga opus flac wav wma amr mid midi aiff aif mka")
        put(Kind.MARKDOWN, "md markdown mdown mkd")
        put(Kind.HTML, "html htm xhtml mhtml")
        put(Kind.CSV, "csv tsv tab")
        put(Kind.SHEET, "xlsx xlsm xltx ods xls xlt")
        put(Kind.DOC, "docx docm dotx odt rtf doc dot")
        put(Kind.SLIDES, "pptx pptm ppsx odp ppt pps")
        put(Kind.EPUB, "epub")
        put(Kind.COMIC, "cbz")
        put(Kind.MODEL, "stl obj 3mf")
        put(Kind.ARCHIVE, "rar cbr zip jar aar 7z tar gz tgz bz2 tbz2 xz txz apks xapk apkm ipa war cb7 cbt")
        put(Kind.APK, "apk")
        put(Kind.FONT, "ttf otf ttc")
        put(Kind.DATABASE, "db sqlite sqlite3 db3")
        put(Kind.TEXT, "txt log json jsonl json5 geojson ipynb xml yml yaml toml ini cfg conf properties env gradle kts kt java js mjs cjs jsx ts tsx " +
            "py rb php c h cc cpp hpp cs go rs swift m mm sh bash zsh fish bat cmd ps1 sql css scss sass less vue svelte lua pl r dart scala " +
            "groovy tex bib srt vtt ass ssa sub lrc vcf ics eml gcode nfo diff patch plist strings gpx kml opml rss atom m3u m3u8 pls cue " +
            "url desktop gitignore editorconfig dockerfile makefile cmake csproj sln reg asm s v vhd ino proto graphql tf lock mtl ply dxf")
    }

    private val rawExts = "dng cr2 nef nrw arw rw2 orf pef srw raf".split(' ').toSet()

    fun ext(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot in 0 until name.length - 1) name.substring(dot + 1).lowercase() else ""
    }

    /** Contents win over the extension where the signature is certain; the extension may be missing or wrong. */
    fun detect(name: String, mime: String?, head: ByteArray): Kind {
        val ext = ext(name)
        val named = byExt[ext] ?: byExt[name.lowercase()]
        fun at(o: Int, s: String) = head.size >= o + s.length && s.indices.all { (head[o + it].toInt() and 0xff) == s[it].code }

        if (at(0, "%PDF-")) return Kind.PDF
        if (at(0, "8BPS")) return Kind.PSD
        if (at(0, "\u0089PNG") || at(0, "\u00ff\u00d8\u00ff") || at(0, "GIF8") || (at(0, "RIFF") && at(8, "WEBP"))) return Kind.IMAGE
        if (at(0, "II*\u0000") || at(0, "MM\u0000*")) return if (ext in rawExts) Kind.IMAGE else Kind.TIFF
        if (at(0, "SQLite format 3")) return Kind.DATABASE
        if (at(0, "CSFCHUNK")) return Kind.ART
        if (at(0, "\u0000\u0001\u0000\u0000\u0000") || at(0, "OTTO\u0000") || at(0, "ttcf")) return Kind.FONT
        if (at(0, "{\\rtf")) return Kind.DOC
        if (at(4, "ftyp")) {
            if (at(8, "heic") || at(8, "heix") || at(8, "mif1") || at(8, "avif") || at(8, "avis") || at(8, "msf1")) return Kind.IMAGE
            if (at(8, "M4A") || at(8, "M4B")) return Kind.AUDIO
            if (named != Kind.AUDIO && named != Kind.ART) return Kind.VIDEO
        }
        if (at(0, "\u001aE\u00df\u00a3")) return if (named == Kind.AUDIO) Kind.AUDIO else Kind.VIDEO
        if (at(0, "ID3") || at(0, "fLaC")) return Kind.AUDIO
        if (at(0, "OggS")) return if (named == Kind.VIDEO) Kind.VIDEO else Kind.AUDIO
        val zipKinds = setOf(Kind.SHEET, Kind.DOC, Kind.SLIDES, Kind.EPUB, Kind.COMIC, Kind.APK, Kind.ART, Kind.ARCHIVE, Kind.MODEL)
        if (at(0, "PK\u0003\u0004")) return if (named in zipKinds) named!! else fromMime(mime).takeIf { it in zipKinds } ?: Kind.ARCHIVE
        if (at(0, "Rar!") || at(0, "7z\u00bc\u00af") || at(0, "\u001f\u008b") || at(0, "BZh") || at(0, "\u00fd7zXZ") || at(257, "ustar")) return Kind.ARCHIVE
        if (ext == "ts" && head.size > 188 && head[0].toInt() == 0x47 && head[188].toInt() == 0x47) return Kind.VIDEO

        val texty = head.isNotEmpty() && TextDecode.looksLikeText(head)
        // Web shops and banks love to call a web page or plain table ".xls".
        if (texty && ext in setOf("doc", "dot", "xls", "xlt", "ppt", "pps")) return sniff(head)
        // A binary file wearing a text extension would only show noise.
        val textKinds = setOf(Kind.TEXT, Kind.MARKDOWN, Kind.HTML, Kind.CSV, Kind.SVG)
        if (named != null && !(named in textKinds && head.isNotEmpty() && !texty)) return named
        fromMime(mime)?.let { if (it !in textKinds || texty) return it }
        return if (texty) sniff(head) else Kind.UNKNOWN
    }

    private fun sniff(head: ByteArray): Kind {
        val s = String(head, 0, minOf(head.size, 400), Charsets.ISO_8859_1).trimStart().lowercase()
        return when {
            s.startsWith("<!doctype html") || s.startsWith("<html") || s.startsWith("<table") -> Kind.HTML
            s.startsWith("<svg") || (s.startsWith("<?xml") && "<svg" in s) -> Kind.SVG
            else -> Kind.TEXT
        }
    }

    private fun fromMime(mime: String?): Kind? = when {
        mime == null -> null
        mime == "image/svg+xml" -> Kind.SVG
        mime == "image/tiff" -> Kind.TIFF
        "photoshop" in mime -> Kind.PSD
        mime.startsWith("image/") -> Kind.IMAGE
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") -> Kind.AUDIO
        mime.startsWith("font/") -> Kind.FONT
        mime == "application/pdf" -> Kind.PDF
        mime == "application/epub+zip" -> Kind.EPUB
        mime == "application/vnd.android.package-archive" -> Kind.APK
        mime == "application/msword" -> Kind.DOC
        mime == "application/vnd.ms-excel" -> Kind.SHEET
        mime == "application/vnd.ms-powerpoint" -> Kind.SLIDES
        "wordprocessingml" in mime || "opendocument.text" in mime -> Kind.DOC
        "spreadsheetml" in mime || "opendocument.spreadsheet" in mime -> Kind.SHEET
        "presentationml" in mime || "opendocument.presentation" in mime -> Kind.SLIDES
        mime == "text/html" -> Kind.HTML
        mime == "text/csv" -> Kind.CSV
        mime == "text/markdown" -> Kind.MARKDOWN
        mime.startsWith("text/") -> Kind.TEXT
        else -> null
    }
}
