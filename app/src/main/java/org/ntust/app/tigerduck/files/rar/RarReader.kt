package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.Closeable

/** What an entry of a RAR archive is. */
internal enum class RarEntryKind { FILE, FOLDER, LINK }

/**
 * An entry of a RAR archive, as the archive describes it, none of it checked: [name] is its path,
 * in UTF-8 or in an encoding nothing names, or empty where it can't be read; [size] and
 * [modifiedSeconds] are null when it gives none.
 */
internal class RarEntry(
    val name: ByteArray,
    val kind: RarEntryKind,
    val encrypted: Boolean,
    val size: Long?,
    val modifiedSeconds: Long?,
)

/**
 * One RAR archive, read once from front to back, in the process made for it ([RarService]). What
 * decodes it is known to its one implementation ([NativeRarReader]) and to nothing else, so
 * another decoder is another class. What can't be read, it says with an [ArchiveProblemException]:
 * [ArchiveProblem.BROKEN] for a damaged archive, [ArchiveProblem.PASSWORD] for an encrypted one,
 * [ArchiveProblem.UNSUPPORTED] for one in several volumes or packed in a way it doesn't read, and
 * [ArchiveProblem.TOO_LARGE] for one that takes more memory than it may.
 *
 * The file's own offset goes along with its reading: by that the app, which has the same file open,
 * sees it get on where it has nothing to say for long ([RarProcess.position]).
 */
internal interface RarReader : Closeable {
    /** The next entry, past what is left of the one before; null after the last. */
    fun next(): RarEntry?

    /** More of the file [next] gave, into [into] from its start: how many bytes, or -1 after the last. */
    fun read(into: ByteArray): Int
}
