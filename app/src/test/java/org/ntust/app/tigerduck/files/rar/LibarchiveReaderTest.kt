package org.ntust.app.tigerduck.files.rar

import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.files.ArchiveProblem

/** What of libarchive runs without its library: how its words are read. The words are those of its RAR readers. */
class LibarchiveReaderTest {

    @Test
    fun `what stops libarchive is told by its words`() {
        val words = mapOf(
            ArchiveProblem.PASSWORD to listOf(
                "RAR encryption support unavailable", "Encryption is not supported", "Reading encrypted data is not currently supported",
            ),
            ArchiveProblem.UNSUPPORTED to listOf(
                "RAR solid archive support unavailable", "Unsupported compression method for RAR file",
                "No support for RAR VM program filter", "Parsing filters is unsupported",
                "Declared dictionary size is not supported", "Compression method not supported: 0x8",
            ),
            ArchiveProblem.TOO_LARGE to listOf("Can't allocate memory for filter data", "Can't allocate rar data"),
            ArchiveProblem.BROKEN to listOf("Truncated RAR file data", "Bad RAR file data", "Header CRC error", ""),
        )
        for ((problem, said) in words) for (each in said) assertEquals(each, problem, LibarchiveReader.problemIn(each))
    }
}
