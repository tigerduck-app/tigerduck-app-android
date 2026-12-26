package org.ntust.app.tigerduck.apphome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An answer of `GET /v4/app-home` as this build reads it, `snow` included (backend 4.19.0), as the
 * iPhone's `AppHomeAnswer` (`AppHomeTests`): a backend before it, and a copy stored before it, have
 * no snow, and a value this build cannot read costs nothing else.
 */
class AppHomeTest {

    private fun decode(extra: String) = AppHome.decode("""{"greetings":[],"icon_order":["Naihu"]$extra}""", 7L)

    @Test
    fun `snow is read from the answer`() {
        assertTrue(decode(""","snow":true""").snow)
        assertFalse(decode(""","snow":false""").snow)
    }

    @Test
    fun `an answer before snow, or a copy stored before it, has no snow and keeps the rest`() {
        val home = decode("")

        assertFalse(home.snow)
        assertEquals(listOf("Naihu"), home.iconOrder)
        assertEquals(7L, home.fetchedAtMs)
    }

    /** Only a JSON boolean, as the iPhone's `decodeIfPresent(Bool.self)`: not even the string "true". */
    @Test
    fun `a snow this build cannot read is no snow, and the rest is still read`() {
        listOf(""","snow":null""", ""","snow":1""", ""","snow":{}""", ""","snow":"yes"""", ""","snow":"true"""").forEach {
            val home = decode(it)
            assertFalse(it, home.snow)
            assertEquals(it, listOf("Naihu"), home.iconOrder)
        }
    }

    @Test
    fun `keys this build does not know are left alone`() {
        val home = decode(""","snow":true,"aurora":{"on":true},"fetched_at":"2026-12-21T00:00:00Z"""")

        assertTrue(home.snow)
        assertEquals(listOf("Naihu"), home.iconOrder)
    }
}
