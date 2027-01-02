package org.ntust.app.tigerduck.data.moodle

import android.util.Log
import org.ntust.app.tigerduck.files.RasterImage
import org.ntust.app.tigerduck.util.logSummary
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

/** The picture kept in [folder], its one whole file: never one a write left cut short. */
internal fun keptOpenedPicture(folder: File): MoodleOpenedPicture? {
    val file = folder.listFiles()?.singleOrNull { it.isFile && !it.name.startsWith(".") } ?: return null
    return MoodleOpenedPicture(file, MoodlePictureType.ofExtension(file.extension).mimeType)
}

/**
 * Writes [bytes] as [name]'s picture in [target], which drops what it held; null when it could not,
 * or when a sign-out began meanwhile. One blocking step, the sign-out's question ([isCurrent]) last:
 * a cancellation, as the sign-out ends the screen, cannot come between the write and the question. A
 * sign-out says so before its wipe starts, so a copy written as it began goes here, and one written
 * before is the wipe's to delete.
 */
internal fun keepOpenedPicture(target: File, name: String, bytes: ByteArray, isCurrent: () -> Boolean): MoodleOpenedPicture? = runCatching {
    val type = MoodlePictureType.of(bytes)
    target.deleteRecursively()
    target.mkdirs()
    val file = File(target, "${openedPictureName(name)}.${type.extension}")
    writeWhole(bytes, file)
    if (isCurrent()) {
        MoodleOpenedPicture(file, type.mimeType)
    } else {
        target.deleteRecursively()
        null
    }
}.onFailure { Log.w("MoodlePictureFiles", "member picture not kept to open: ${it.logSummary()}") }.getOrNull()

/**
 * Written apart and moved in once whole: a write cut short, as on a full disk, leaves no copy a
 * later open would take.
 */
internal fun writeWhole(bytes: ByteArray, file: File) {
    val part = File(file.parentFile, ".${file.name}.part")
    try {
        part.writeBytes(bytes)
        check(part.renameTo(file)) { "not moved into place" }
    } finally {
        part.delete()
    }
}

/** A file name of [name], with nothing a file system or a viewer would trip on. */
internal fun openedPictureName(name: String): String =
    name.map { if (it.isISOControl() || it in FORBIDDEN_NAME_CHARS) '_' else it }
        .joinToString("").trim().trimStart('.').take(80).ifEmpty { "picture" }

private const val FORBIDDEN_NAME_CHARS = "/\\:*?\"<>|"
