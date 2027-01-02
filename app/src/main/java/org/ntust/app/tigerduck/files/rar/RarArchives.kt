package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveFormat
import org.ntust.app.tigerduck.files.ArchiveItem
import org.ntust.app.tigerduck.files.ArchiveItems
import org.ntust.app.tigerduck.files.ArchiveLimits
import org.ntust.app.tigerduck.files.ArchiveListing
import org.ntust.app.tigerduck.files.ArchiveNames
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveProblemException
import org.ntust.app.tigerduck.files.ArchiveSource
import org.ntust.app.tigerduck.files.Archives
import java.io.InputStream
import java.io.OutputStream

/**
 * RAR archives, for [Archives]. What decodes them is native code, in which holes turn up now and then,
 * and the files are other people's, so none of it runs here: a process of its own with no access to the
 * app's data reads the archive ([RarService]), a new one for each pass. What it says is taken for
 * the archive's own word at most, and held to the limits and names every other format is.
 */
internal object RarArchives {

    fun list(source: ArchiveSource, limits: ArchiveLimits, deadline: Long): ArchiveListing =
        pass(source, entry = null, limits, deadline) { pass ->
            val items = ArchiveItems(limits)
            var index = 0
            while (true) {
                val frame = pass.next()
                if (frame == RarFrame.End) break
                val item = item(source, index++, entry(frame)) ?: continue
                if (!items.add(item)) break
            }
            items.listing(ArchiveFormat.RAR)
        }

    fun extract(source: ArchiveSource, item: ArchiveItem, out: OutputStream, limits: ArchiveLimits, deadline: Long) =
        pass(source, item.index, limits, deadline) { pass ->
            val entry = entry(pass.next())
            val found = item(source, item.index, entry)?.takeIf { it.path == item.path } ?: throw ArchiveProblemException(ArchiveProblem.BROKEN)
            found.problem?.let { throw ArchiveProblemException(it) }
            if (found.isDirectory) throw ArchiveProblemException(ArchiveProblem.UNSUPPORTED)
            val data = EntryData(pass)
            Archives.copyLimited(data, out, source.size, limits, deadline)
            // Cut short, or with bytes in it that aren't the file's.
            if (entry.size != null && entry.size != data.count) throw ArchiveProblemException(ArchiveProblem.BROKEN)
        }

    private inline fun <T> pass(source: ArchiveSource, entry: Int?, limits: ArchiveLimits, deadline: Long, block: (RarPass) -> T): T {
        val rar = source.rar ?: throw ArchiveProblemException(ArchiveProblem.UNSUPPORTED)
        RarStart.problem(Archives.headOf(source))?.let { throw ArchiveProblemException(it) }
        return RarPass(rar.start(entry), limits, deadline).use(block)
    }

    private fun entry(frame: RarFrame): RarEntry =
        (frame as? RarFrame.Entry)?.entry ?: throw ArchiveProblemException(ArchiveProblem.BROKEN)

    /** [entry] as the viewer lists it, or null for one whose name is none, as `./`. */
    private fun item(source: ArchiveSource, index: Int, entry: RarEntry): ArchiveItem? {
        // In UTF-8 but for an old archive's plain names, which don't say what they are in, as a zip's.
        // Where the name couldn't be read it is the archive's: left out, the file would be missing without a word.
        val name = ArchiveNames.zipName(entry.name, utf8 = false).ifEmpty { Archives.defaultName(source) }
        val path = ArchiveNames.normalize(name)
        if (path.isEmpty()) return null
        val isDirectory = entry.kind == RarEntryKind.FOLDER
        return ArchiveItem(
            index = index,
            path = path,
            size = entry.size?.takeIf { !isDirectory },
            modified = entry.modifiedSeconds?.takeIf { it in 1..LAST_SECOND }?.let { it * 1000 },
            isDirectory = isDirectory,
            problem = when {
                isDirectory -> null
                entry.encrypted -> ArchiveProblem.PASSWORD
                entry.kind == RarEntryKind.LINK -> ArchiveProblem.LINK
                else -> null
            },
        )
    }

    /** The end of the year 9999: past it, a date is a damaged one, which the page couldn't show either. */
    private const val LAST_SECOND = 253_402_300_799L

    /** The bytes of the entry a pass asked for, [count] of them so far. */
    private class EntryData(private val pass: RarPass) : InputStream() {
        var count = 0L
            private set
        private var bytes = ByteArray(0)
        private var at = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (at == bytes.size) {
                bytes = when (val frame = pass.next()) {
                    RarFrame.End -> return -1
                    is RarFrame.Bytes -> frame.bytes
                    else -> throw ArchiveProblemException(ArchiveProblem.BROKEN)
                }
                at = 0
            }
            val read = minOf(len, bytes.size - at)
            bytes.copyInto(b, off, at, at + read)
            at += read
            count += read
            return read
        }
    }
}
