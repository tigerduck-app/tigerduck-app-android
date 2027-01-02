package org.ntust.app.tigerduck.files.rar

import android.os.ParcelFileDescriptor
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import java.io.IOException
import java.nio.ByteBuffer

/**
 * [archive] read by libarchive, which loads as the first of its classes is touched: only ever in
 * [RarService]'s process. Everything that knows libarchive is here.
 */
internal class LibarchiveReader(archive: ParcelFileDescriptor) : RarReader {
    private val rar = Archive.readNew()
    private val entry = ArchiveEntry.new1()
    private val buffer = ByteBuffer.allocateDirect(RarFrames.MAX_BYTES)

    init {
        telling {
            // What it turns an archive's Unicode names into: left to itself, it finds no charset here that holds them.
            Archive.setCharset(rar, Charsets.UTF_8.name().toByteArray())
            Archive.readSupportFormatRar(rar)
            Archive.readSupportFormatRar5(rar)
            Archive.readOpenFd(rar, archive.fd, BLOCK_BYTES)
        }
    }

    override fun next(): RarEntry? {
        if (!found()) return null
        return RarEntry(
            name = name(),
            kind = when {
                ArchiveEntry.hardlinkIsSet(entry) -> RarEntryKind.LINK
                else -> when (ArchiveEntry.filetype(entry)) {
                    ArchiveEntry.AE_IFREG -> RarEntryKind.FILE
                    ArchiveEntry.AE_IFDIR -> RarEntryKind.FOLDER
                    ArchiveEntry.AE_IFLNK -> RarEntryKind.LINK
                    else -> RarEntryKind.OTHER
                }
            },
            encrypted = ArchiveEntry.isEncrypted(entry),
            size = if (ArchiveEntry.sizeIsSet(entry)) ArchiveEntry.size(entry) else null,
            modifiedSeconds = if (ArchiveEntry.mtimeIsSet(entry)) ArchiveEntry.mtime(entry) else null,
        )
    }

    /**
     * The entry's name as the archive has it, or as text for a RAR 5 one that is more than ASCII: that one's
     * bytes it would only give in the charset of the process' locale, which here has no other characters.
     */
    private fun name(): ByteArray = ArchiveEntry.pathname(entry)
        ?: ArchiveEntry.pathnameUtf8(entry)?.toByteArray()
        ?: throw ArchiveProblemException(ArchiveProblem.BROKEN, IOException("An entry with no name"))

    /** Whether there is another entry: there is one, too, when all it has to say is that its name didn't quite convert. */
    private fun found(): Boolean = try {
        Archive.readNextHeader2(rar, entry) != 0L
    } catch (e: ArchiveException) {
        if (NAME_NOT_WHOLE !in e.message.orEmpty()) throw problem(e)
        true
    }

    override fun read(into: ByteArray): Int {
        buffer.clear().limit(minOf(into.size, buffer.capacity()))
        telling { Archive.readData(rar, buffer) }
        val count = buffer.position()
        buffer.flip()
        buffer.get(into, 0, count)
        return if (count == 0) -1 else count
    }

    override fun close() {
        ArchiveEntry.free(entry)
        Archive.readFree(rar)
    }

    private inline fun <T> telling(block: () -> T): T = try {
        block()
    } catch (e: ArchiveException) {
        throw problem(e)
    }

    private fun problem(e: ArchiveException) = ArchiveProblemException(problemIn(e.message.orEmpty()), e)

    companion object {
        /** Its code is the same for most of what stops it, so which it was shows in its [words] alone. */
        fun problemIn(words: String): ArchiveProblem = when {
            "ncrypt" in words -> ArchiveProblem.PASSWORD
            "allocate" in words -> ArchiveProblem.TOO_LARGE
            UNREAD.any { it in words } -> ArchiveProblem.UNSUPPORTED
            else -> ArchiveProblem.BROKEN
        }

        /** As "RAR solid archive support unavailable" and "Unsupported compression method for RAR file". */
        private val UNREAD = listOf("unavailable", "nsupported", "not supported", "No support")

        /** As "Pathname cannot be converted from UTF-16BE to UTF-8", for half a character: a warning, which its Java side throws too. */
        private const val NAME_NOT_WHOLE = "cannot be converted"

        private const val BLOCK_BYTES = 64L shl 10
    }
}
