package org.ntust.app.tigerduck.ui.screen.debug

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.ui.screen.settings.SignOutLoss

/**
 * A change of the Moodle backend, kept for the next start. A move to another site, or to another
 * account's token on the same one, signs the school account out first, so NTUST's and a local
 * site's records never mix; it asks first, as the sign-out's losses say. Anything else only keeps.
 */
class MoodleSiteChangeTest {

    private val steps = mutableListOf<String>()
    private var held = true
    private var applied: MoodleSite.LocalMoodle? = null
    private var kept: MoodleSite.LocalMoodle? = null

    private val change = MoodleSiteChange(
        applied = { applied },
        store = { steps += "store ${it?.let(::describe)}"; kept = it; true },
        holdsSchoolAccount = { held },
        signOutLosses = { setOf(SignOutLoss.UNSYNCED_DATA) },
        signOutSchool = { steps += "sign out" },
        awaitWipe = { steps += "await" },
    )

    private fun local(site: String = "https://localhost:8443", token: String = "a", privateToken: String? = "p") =
        MoodleSite.LocalMoodle.of(site, token, privateToken)!!

    private fun describe(moodle: MoodleSite.LocalMoodle) = "${MoodleSite.originOf(moodle.origin)} ${moodle.token}"

    @Test
    fun `a move is another site, or another token on the same one`() {
        assertTrue(change.moves(local()))
        assertFalse(change.moves(null))

        applied = local()
        assertFalse(change.moves(local()))
        assertFalse("a new private token alone", change.moves(local(privateToken = "other")))
        assertTrue(change.moves(local(token = "b")))
        assertTrue(change.moves(local(site = "https://localhost:9443")))
        assertTrue(change.moves(null))
    }

    @Test
    fun `a move with a school account signs it out before it keeps the change`() = runTest {
        assertTrue(change.asks(local()))
        assertEquals(setOf(SignOutLoss.UNSYNCED_DATA), change.losses())

        assertTrue(change.apply(local()))

        assertEquals(listOf("sign out", "store https://localhost:8443 a"), steps)
    }

    @Test
    fun `with no school account, or no move, it only keeps the change`() = runTest {
        held = false
        assertFalse(change.asks(local()))
        assertEquals(emptySet<SignOutLoss>(), change.losses())
        change.apply(local())

        held = true
        applied = local()
        assertFalse(change.asks(local(privateToken = "other")))
        change.apply(local(privateToken = "other"))

        assertEquals(listOf("store https://localhost:8443 a", "store https://localhost:8443 a"), steps)
    }

    @Test
    fun `back to NTUST from a local site signs out too, and keeps nothing`() = runTest {
        applied = local()
        kept = local()

        change.apply(null)
        change.awaitSignOut()

        assertEquals(listOf("sign out", "store null", "await"), steps)
        assertEquals(null, kept)
    }
}
