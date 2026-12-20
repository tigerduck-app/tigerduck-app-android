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
