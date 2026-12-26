package org.ntust.app.tigerduck.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant

/** The stamps every value of a stamped settings document carries, as iOS's `DocumentStamp` and `StampedValue`. */
class StampedValuesTest {

    private fun stamp(text: String): DocumentStamp = DocumentStamp.read(text)!!

    private val now = Instant.parse("2026-12-10T08:00:00Z")

    @Test
    fun `an edit is stamped now, or 1 ms after the latest stamp when that is not behind now`() {
        assertEquals("2026-12-10T08:00:00.000Z", DocumentStamp.after(emptyList(), now).text)
        assertEquals("2026-12-10T08:00:00.000Z", DocumentStamp.after(listOf(stamp("2026-12-10T07:59:59.998Z")), now).text)
        assertEquals("2026-12-10T08:00:00.001Z", DocumentStamp.after(listOf(stamp("2026-12-10T16:00:00+08:00")), now).text)

        val ahead = listOf(stamp("2026-12-10T07:00:00Z"), stamp("2099-01-01T00:00:00.500+08:00"), stamp("2030-01-01T00:00:00Z"))
        val after = DocumentStamp.after(ahead, now)
        assertEquals("2098-12-31T16:00:00.501Z", after.text)
        assertEquals(Instant.parse("2098-12-31T16:00:00.501Z"), after.instant)
    }

    @Test
    fun `a stamp is written in UTC to the millisecond, and reads back as the time it holds`() {
        val written = DocumentStamp.of(Instant.parse("2026-12-10T08:00:00.123456789Z"))

        assertEquals("2026-12-10T08:00:00.123Z", written.text)
        assertEquals(Instant.parse("2026-12-10T08:00:00.123Z"), written.instant)
        assertEquals(written, DocumentStamp.read(written.text))
        assertEquals("2026-12-10T08:00:00.124Z", DocumentStamp.after(listOf(stamp("2026-12-10T08:00:00.123456Z")), now).text)
    }

    @Test
    fun `the later value wins, a tie keeps the server's, and a missing side gives way`() {
        val server = Stamped("there", stamp("2026-12-10T16:00:00+08:00"))
        val tied = Stamped("here", stamp("2026-12-10T08:00:00.000Z"))
        val newer = Stamped("newer", stamp("2026-12-10T08:00:00.001Z"))
        val older = Stamped("older", stamp("2026-12-10T07:59:59.999Z"))

        assertSame(server, later(tied, server))
        assertSame(newer, later(newer, server))
        assertSame(server, later(older, server))
        assertSame(tied, later(tied, null))
        assertSame(server, later(null, server))
        assertNull(later<String>(null, null))
    }

    @Test
    fun `a stamp reads any ISO 8601 offset and precision, keeps its text, and refuses anything else`() {
        val offset = stamp("2026-12-10T16:00:00+08:00")
        assertEquals(Instant.parse("2026-12-10T08:00:00Z"), offset.instant)
        assertEquals("2026-12-10T16:00:00+08:00", offset.text)
        assertEquals("2026-12-10T16:00:00+08:00", offset.toString())
        assertEquals(Instant.parse("2026-12-10T08:00:00.123456Z"), stamp("2026-12-10T08:00:00.123456Z").instant)
        assertEquals(Instant.parse("2026-12-10T08:00:00.5Z"), stamp("2026-12-10T13:30:00.5+05:30").instant)
        // The text is what a write sends back, so two spellings of one time are two stamps.
        assertNotEquals(stamp("2026-12-10T08:00:00Z"), stamp("2026-12-10T08:00:00.000Z"))

        val refused = listOf(
            "", "2026-12-10", "2026-12-10T08:00:00", "2026-12-10 08:00:00Z", "1765353600", "yesterday",
            "2026-13-10T08:00:00Z", "2026-12-10T08:00:00Z trailing",
        )
        for (text in refused) assertNull(text, DocumentStamp.read(text))
    }
}
