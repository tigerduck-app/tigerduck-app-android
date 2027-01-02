package org.ntust.app.tigerduck.files.rar

import app.tigerduck.rarreader.RarException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.files.ArchiveProblem

/** What of the reader runs without its native library: what the page makes of each thing that stops it. */
class NativeRarReaderTest {

    @Test
    fun `what stops rar-reader is a problem the page has words for`() {
        assertEquals(
            mapOf(
                RarException.Kind.DAMAGED to ArchiveProblem.BROKEN,
                RarException.Kind.ENCRYPTED to ArchiveProblem.PASSWORD,
                RarException.Kind.MULTI_VOLUME to ArchiveProblem.UNSUPPORTED,
                RarException.Kind.NOT_RAR to ArchiveProblem.BROKEN,
                RarException.Kind.DICTIONARY_TOO_LARGE to ArchiveProblem.TOO_LARGE,
                RarException.Kind.UNSUPPORTED to ArchiveProblem.UNSUPPORTED,
            ),
            RarException.Kind.entries.associateWith(NativeRarReader::problem),
        )
    }
}
