package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.files.RasterImage
import java.io.File

/** A member's picture as a file to open full screen; see [MoodleCourseStore.fullPicture]. */
data class MoodleOpenedPicture(val file: File, val mimeType: String)

/** A picture's file type, by its first bytes; JPEG, as Moodle mostly serves, when they say none. */
internal enum class MoodlePictureType(val extension: String, val mimeType: String) {
    JPEG("jpg", "image/jpeg"),
    PNG("png", "image/png"),
    GIF("gif", "image/gif"),
    WEBP("webp", "image/webp"),
    ;

    companion object {
        fun of(bytes: ByteArray): MoodlePictureType = when (RasterImage.of(bytes)) {
            RasterImage.PNG -> PNG
            RasterImage.GIF -> GIF
            RasterImage.WEBP -> WEBP
            else -> JPEG
        }

        fun ofExtension(extension: String): MoodlePictureType =
            entries.firstOrNull { it.extension.equals(extension, ignoreCase = true) } ?: JPEG
    }
}

/** Moodle's 512 px size of a member's picture: `f3` where the list's is `f1`. */
internal fun largePictureUrl(url: String): String = url.replace(Regex("/f1(?=[?#]|$)"), "/f3")

/** A file name of [name], with nothing a file system or a viewer would trip on. */
internal fun openedPictureName(name: String): String =
    name.map { if (it.isISOControl() || it in FORBIDDEN_NAME_CHARS) '_' else it }
        .joinToString("").trim().trimStart('.').take(80).ifEmpty { "picture" }

private const val FORBIDDEN_NAME_CHARS = "/\\:*?\"<>|"
