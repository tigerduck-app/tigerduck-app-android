package org.ntust.app.tigerduck.files

import org.ntust.app.tigerduck.network.moodle.SHARED_NOT_VIEWED_EXTENSIONS
import java.net.URI
import kotlin.math.roundToInt

/** What the in-app viewer shows a file as. */
enum class ViewerKind {
    PDF, IMAGE, VIDEO, AUDIO,

    /** Plain text, by its type or name: shown whatever its bytes are. */
    TEXT,

    /** Source code, by its name: colored, and another app's when its bytes are no text after all. */
    CODE,

    /** Nothing the app knows: shown when it reads as text, another app's when it doesn't. */
    TEXT_IF_READABLE,
    MARKDOWN, DOCX, PPTX, ARCHIVE;

    /** Whether the text viewer shows it, with its own menu and theme. */
    val isText: Boolean get() = this == TEXT || this == CODE || this == TEXT_IF_READABLE
}

/** Where a downloaded file opens. */
sealed interface FileOpening {
    /** In the app's own viewer, as [kind]. */
    data class InApp(val kind: ViewerKind) : FileOpening

    /** In another app, through the system's chooser. */
    data object OtherApp : FileOpening

    /** In the share sheet only: a web page, an SVG or an XML format, which a viewer would run. */
    data object ShareOnly : FileOpening
}

/**
 * Which downloaded files the app shows itself. The declared type decides, as it does for a mail
 * attachment ([org.ntust.app.tigerduck.mail.resolveAttachmentMimeType]): the name's extension only
 * when the type says nothing, so a file sent as something else never opens here by its name alone.
 * A file named or typed as a web page, an SVG or an XML format goes to the share sheet, by either. A
 * file of a kind that's a zip inside, sent as a zip, goes where its name says: a Word or PowerPoint
 * file to its viewer, a spreadsheet, a book or an app to another app, never into the archive viewer.
 *
 * Text goes as on the iPhone (tigerduck-app#1238). Source code goes by its name, an XML file's
 * among them, unless its type is one another viewer shows: the text viewer runs nothing, and type
 * maps make a video of a `.ts`. What nothing here shows is tried as text, but for the documents
 * another app is known to show, some of which are text inside.
 */
object FileViewing {

    fun opening(mimeType: String, fileName: String): FileOpening {
        val type = baseType(mimeType)
        val extension = extensionOf(fileName)
        if (type in WEB_TYPES || extension in SHARED_NOT_VIEWED_EXTENSIONS || extension in MORE_WEB_EXTENSIONS) return FileOpening.ShareOnly
        val kind = when {
            type.isEmpty() || type in GENERIC_TYPES -> kindOfExtension(extension)
            type in ZIP_TYPES && extension in ZIPPED_FORMATS -> kindOfExtension(extension)
            else -> kindOfType(type)
        }
        return when {
            SourceLanguages.named(fileName) != null && (kind == null || kind == ViewerKind.TEXT || kind == ViewerKind.MARKDOWN) ->
                FileOpening.InApp(ViewerKind.CODE)
            isXml(type, extension) -> FileOpening.ShareOnly
            kind != null -> FileOpening.InApp(kind)
            isAnotherApps(type, extension) -> FileOpening.OtherApp
            // A type nobody knows says as little as a generic one: the name decides.
            else -> FileOpening.InApp(kindOfExtension(extension) ?: ViewerKind.TEXT_IF_READABLE)
        }
    }

    /**
     * Whether another app would run the file, though the text viewer shows it as text: XML, an XML
     * format sent as no type in particular among them. "Open in another app" then means the share
     * sheet, as it does for a web page.
     */
    fun runsElsewhere(mimeType: String, fileName: String): Boolean {
        val type = baseType(mimeType)
        val extension = extensionOf(fileName)
        return type in WEB_TYPES || isXml(type, extension) || extension in XML_FORMATS
    }

    private fun baseType(mimeType: String) = mimeType.substringBefore(';').trim().lowercase()

    private fun extensionOf(fileName: String) = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()

    private fun isXml(type: String, extension: String) =
        type == "text/xml" || type == "application/xml" || type.endsWith("+xml") || extension in XML_EXTENSIONS

    /** Whether the file is a document, picture, sound, video, font or app no viewer here shows, so its bytes say nothing. */
    private fun isAnotherApps(type: String, extension: String) =
        type in DOCUMENT_TYPES || DOCUMENT_TYPE_PREFIXES.any(type::startsWith) || extension in ZIPPED_FORMATS || extension in DOCUMENT_EXTENSIONS

    private fun kindOfType(type: String): ViewerKind? = when {
        type == "application/pdf" || type == "application/x-pdf" -> ViewerKind.PDF
        type in DOCUMENT_TYPES -> null
        type in IMAGE_TYPES -> ViewerKind.IMAGE
        type in VIDEO_TYPES -> ViewerKind.VIDEO
        type in AUDIO_TYPES -> ViewerKind.AUDIO
        type == "text/markdown" || type == "text/x-markdown" -> ViewerKind.MARKDOWN
        type.startsWith("text/") || type in TEXT_TYPES -> ViewerKind.TEXT
        type == DOCX_TYPE -> ViewerKind.DOCX
        type == PPTX_TYPE -> ViewerKind.PPTX
        type in ZIP_TYPES || type in ARCHIVE_TYPES -> ViewerKind.ARCHIVE
        else -> null
    }

    private fun kindOfExtension(extension: String): ViewerKind? = when (extension) {
        "pdf" -> ViewerKind.PDF
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp" -> ViewerKind.IMAGE
        "mp4", "m4v", "mov", "webm", "3gp", "mkv" -> ViewerKind.VIDEO
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav" -> ViewerKind.AUDIO
        "md", "markdown" -> ViewerKind.MARKDOWN
        in TEXT_EXTENSIONS -> ViewerKind.TEXT
        "docx" -> ViewerKind.DOCX
        "pptx" -> ViewerKind.PPTX
        in ARCHIVE_EXTENSIONS -> ViewerKind.ARCHIVE
        else -> null
    }

    private val WEB_TYPES = setOf(
        "text/html", "application/xhtml+xml", "image/svg+xml", "multipart/related", "application/x-mimearchive", "application/x-webarchive",
    )

    /** The rest of the web page and drawing names the iPhone never renders (tigerduck-app#1257). */
    private val MORE_WEB_EXTENSIONS = setOf("shtm", "xhtm", "xht", "webarchive", "svgz")

    private val XML_EXTENSIONS = setOf("xml", "xsl", "xslt")

    /** Rich text and PostScript are text inside, but nobody wants to read them so. */
    private val DOCUMENT_TYPES = setOf(
        "application/rtf", "text/rtf", "text/richtext", "application/postscript", "application/msword", "application/epub+zip",
        "application/java-archive", "application/x-rar-compressed", "application/x-rar",
    )
    private val DOCUMENT_TYPE_PREFIXES = listOf("application/vnd.", "image/", "video/", "audio/", "font/")
    private val DOCUMENT_EXTENSIONS = setOf(
        "doc", "dot", "xls", "xlt", "ppt", "pps", "pot", "rtf", "ps", "eps", "ai", "pages", "numbers", "key", "rar", "iso", "dmg", "exe", "msi",
        "apks", "xapk", "aab", "ipa", "psd", "tif", "tiff", "ico", "avi", "wmv", "flv", "mpg", "mpeg", "wma", "aiff", "mid", "ttf", "otf",
        "woff", "woff2",
    )

    /** Formats written in XML, whose names a server may not know. */
    private val XML_FORMATS = setOf("rss", "atom", "rdf", "kml", "gpx", "opml", "xsd", "wsdl", "dae", "mml", "owl")

    /** What a server sends for any file at all, some of them only to have it saved. */
    private val GENERIC_TYPES = setOf(
        "application/octet-stream", "binary/octet-stream", "application/x-octet-stream", "document/unknown", "application/unknown",
        "application/download", "application/x-download", "application/force-download", "application/x-force-download",
    )

    private val ZIP_TYPES = setOf("application/zip", "application/x-zip-compressed", "application/x-zip")

    /** Zips inside, which a server that only looks at the bytes may send as one. */
    private val ZIPPED_FORMATS = setOf(
        "docx", "pptx", "xlsx", "docm", "pptm", "xlsm", "odt", "ods", "odp", "epub", "apk", "jar",
    )

    /**
     * The other archives [Archives] reads: 7z, tar, and gzip, bzip2 or xz, around a tar or on their
     * own. Each spelling is one a real source declares; [Archives] goes by the bytes anyway.
     */
    private val ARCHIVE_TYPES = setOf(
        "application/x-7z-compressed", "application/x-tar", "application/x-gtar", "application/gzip", "application/x-gzip",
        "application/x-compressed-tar", "application/x-bzip2", "application/x-bzip", "application/x-bzip-compressed-tar",
        "application/x-xz", "application/x-xz-compressed-tar",
        // Moodle's own for .tgz, .gz and .gzip (lib/classes/filetypes.php), misspelling and all.
        "application/g-zip",
        // Debian's mime.types, which Android's type map starts from, for .tgz.
        "application/x-gtar-compressed",
        // shared-mime-info's names for bzip2 and a tar in it.
        "application/bzip2", "application/x-bzip2-compressed-tar",
    )
    private val ARCHIVE_EXTENSIONS = setOf("zip", "7z", "tar", "gz", "gzip", "tgz", "bz2", "tbz", "tbz2", "xz", "txz")

    private val IMAGE_TYPES = setOf(
        "image/jpeg", "image/png", "image/gif", "image/webp", "image/heic", "image/heif", "image/bmp", "image/x-ms-bmp",
    )
    private val VIDEO_TYPES = setOf(
        "video/mp4", "video/quicktime", "video/webm", "video/3gpp", "video/3gpp2", "video/x-matroska", "video/x-m4v",
    )

    /** What Media3 plays without an extension; WMA has no decoder on Android, so it isn't here. */
    private val AUDIO_TYPES = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4", "audio/aac", "audio/ogg", "audio/opus", "audio/flac", "audio/x-flac",
        "audio/wav", "audio/x-wav", "audio/wave", "audio/webm", "application/ogg",
    )
    private val TEXT_TYPES = setOf(
        "application/json", "application/x-yaml", "application/yaml", "application/javascript", "application/x-sh",
        "application/sql", "application/x-python-code",
    )

    /** Plain text by name; source code is [SourceLanguages]'. */
    private val TEXT_EXTENSIONS = setOf("txt", "text", "csv", "tsv", "log", "ini", "conf", "cfg", "properties", "srt", "vtt")

    const val DOCX_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val PPTX_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
}

/** How the PDF viewer lays its pages out. */
object PdfPages {
    /** The widest a page is rendered, whatever the screen: a full A4 page at this width is ~11 MB. */
    const val MAX_RENDER_WIDTH = 2048

    /** The page at the top of the list and the count, counted from one; 0 to 0 for no pages. */
    fun position(firstVisible: Int, count: Int): Pair<Int, Int> =
        if (count <= 0) 0 to 0 else (firstVisible.coerceIn(0, count - 1) + 1) to count

    /** How tall a page of [pageWidth] by [pageHeight] points is drawn [width] px wide. */
    fun displayHeight(pageWidth: Int, pageHeight: Int, width: Int): Int =
        if (pageWidth <= 0 || pageHeight <= 0) width
        else (width.toLong() * pageHeight / pageWidth).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** The most pixels one page is rendered with: 32 MB of bitmap. */
    const val MAX_RENDER_PIXELS = 8L * 1024 * 1024

    /**
     * The bitmap a page of [pageWidth] by [pageHeight] points renders into for a view [viewWidth]
     * px wide: [renderWidth] wide, unless that would pass [MAX_RENDER_PIXELS], as a long strip of
     * a page would, when it is narrower, its shape kept.
     */
    fun renderSize(pageWidth: Int, pageHeight: Int, viewWidth: Int): Pair<Int, Int> {
        // In doubles: a page's height in pixels may not fit an Int.
        var width = renderWidth(viewWidth).toDouble()
        var height = width * pageHeight.coerceAtLeast(1) / pageWidth.coerceAtLeast(1)
        if (width * height > MAX_RENDER_PIXELS) {
            val scale = kotlin.math.sqrt(MAX_RENDER_PIXELS / (width * height))
            width *= scale
            height *= scale
        }
        val w = width.toInt().coerceAtLeast(1)
        // A page too thin for a pixel's width: as tall as the budget allows.
        val h = height.toLong().coerceIn(1, MAX_RENDER_PIXELS / w).toInt()
        return w to h
    }

    /** The width to render a page at for a view [viewWidth] px wide: sharper, so a pinch in stays crisp. */
    fun renderWidth(viewWidth: Int): Int = (viewWidth.coerceAtLeast(1) * 1.5f).roundToInt().coerceAtMost(MAX_RENDER_WIDTH)
}

/**
 * What the Office viewer's WebView may load: the viewer's own files, from the app's assets, and
 * the one document it shows, at [DOCUMENT_PATH]. Everything else, another site or scheme, another
 * of the app's files, a path out of the viewer's folder, is blocked.
 */
object OfficeRequests {
    const val HOST = "appassets.androidplatform.net"
    const val DOCUMENT_PATH = "/document"
    const val PAGE = "https://$HOST/viewer/office.html"

    /** The viewer's files, in `assets/viewer/`. */
    val ASSETS = setOf(
        "office.html", "office-guard.js", "office.js", "office.css", "jszip.min.js", "jszip-shim.js", "docx-preview.min.js",
        "pptx-to-html.js",
    )

    sealed interface Route {
        /** A file of the viewer's, by its path in the app's assets. */
        data class Asset(val path: String) : Route

        /** The document being shown. */
        data object Document : Route

        data object Blocked : Route
    }

    fun route(url: String): Route {
        val uri = runCatching { URI(url) }.getOrNull() ?: return Route.Blocked
        if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals(HOST, ignoreCase = true)) return Route.Blocked
        // The raw path: an encoded dot or slash must not reach a folder outside the viewer's.
        val path = uri.rawPath ?: return Route.Blocked
        if (path == DOCUMENT_PATH) return Route.Document
        val name = path.removePrefix("/viewer/").takeIf { it != path } ?: return Route.Blocked
        return if (name in ASSETS) Route.Asset("viewer/$name") else Route.Blocked
    }
}
