package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How a `Retry-After` reads as a wait (#928). */
class HttpAnswersTest {

    @Test
    fun `seconds and an HTTP date read as the wait they ask for`() {
        assertEquals(120_000L, parseRetryAfter("120", 0L))
        assertEquals(0L, parseRetryAfter("0", 0L))
        // Wed, 21 Oct 2015 07:28:00 GMT is 1445412480000.
        assertEquals(60_000L, parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", 1_445_412_420_000L))
        assertEquals(0L, parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", 1_445_412_540_000L))
    }

    @Test
    fun `none, a negative or an unreadable one asks nothing`() {
        assertNull(parseRetryAfter(null, 0L))
        assertNull(parseRetryAfter("  ", 0L))
        assertNull(parseRetryAfter("-5", 0L))
        assertNull(parseRetryAfter("soon", 0L))
    }

    @Test
    fun `a huge one does not overflow`() {
        assertEquals(Long.MAX_VALUE, parseRetryAfter(Long.MAX_VALUE.toString(), 0L))
        assertEquals(Long.MAX_VALUE, parseRetryAfter((Long.MAX_VALUE / 1_000 + 1).toString(), 0L))
    }
}
