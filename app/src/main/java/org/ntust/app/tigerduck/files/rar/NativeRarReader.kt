package org.ntust.app.tigerduck.files.rar

import android.os.ParcelFileDescriptor
import app.tigerduck.rarreader.RarException
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.IOException
import app.tigerduck.rarreader.RarReader as Library

/**
 * [archive] read by rar-reader, libarchive's RAR readers in native code, which loads as an archive
 * is opened: only ever in [RarService]'s process. Everything that knows the library is here.
 */
internal class NativeRarReader(archive: ParcelFileDescriptor) : RarReader {
    private val rar = telling { Library.open(archive) }

    override fun next(): RarEntry? = telling { rar.nextEntry() }?.let { entry ->
        RarEntry(
            name = entry.rawName,
            kind = when {
                entry.isLink -> RarEntryKind.LINK
                entry.isDirectory -> RarEntryKind.FOLDER
                else -> RarEntryKind.FILE
            },
            encrypted = entry.isEncrypted,
            size = entry.size.takeUnless { entry.isLink },
            modifiedSeconds = entry.modifiedSeconds,
        )
    }

    override fun read(into: ByteArray): Int = telling { rar.read(into) }

    override fun close() = rar.close()

    private inline fun <T> telling(block: () -> T): T = try {
        block()
    } catch (e: RarException) {
        throw ArchiveProblemException(problem(e.kind), e)
    } catch (e: IOException) {
        // The archive itself couldn't be read.
        throw ArchiveProblemException(ArchiveProblem.BROKEN, e)
    }

    companion object {
        fun problem(kind: RarException.Kind): ArchiveProblem = when (kind) {
            RarException.Kind.ENCRYPTED -> ArchiveProblem.PASSWORD
            RarException.Kind.MULTI_VOLUME, RarException.Kind.UNSUPPORTED -> ArchiveProblem.UNSUPPORTED
            RarException.Kind.DICTIONARY_TOO_LARGE -> ArchiveProblem.TOO_LARGE
            // Only what begins as a RAR does is opened as one ([RarStart]).
            RarException.Kind.DAMAGED, RarException.Kind.NOT_RAR -> ArchiveProblem.BROKEN
        }
    }
}
