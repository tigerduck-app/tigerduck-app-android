package org.ntust.app.tigerduck.ui.screen.debug

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
 * The switch runs to its restart on the application's scope, whatever the page does meanwhile.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoodleSiteChangeTest {

    private val steps = mutableListOf<String>()
    private var held = true
    private var keeps = true
    private var applied: MoodleSite.LocalMoodle? = null
    private var kept: MoodleSite.LocalMoodle? = null

    private fun TestScope.change() = MoodleSiteChange(
        applied = { applied },
        store = { steps += "store ${it?.let(::describe)}"; if (keeps) kept = it; keeps },
        holdsSchoolAccount = { held },
        signOutLosses = { setOf(SignOutLoss.UNSYNCED_DATA) },
        signOutSchool = { steps += "sign out" },
        awaitWipe = { steps += "await" },
        scope = backgroundScope,
    )

    private fun local(site: String = "https://localhost:8443", token: String = "a", privateToken: String? = "p") =
        MoodleSite.LocalMoodle.of(site, token, privateToken)!!

    private fun describe(moodle: MoodleSite.LocalMoodle) = "${MoodleSite.originOf(moodle.origin)} ${moodle.token}"

    @Test
    fun `a move is another site, or another token on the same one`() = runTest {
        val change = change()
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
    fun `a move with a school account signs it out before it keeps the change, and says so`() = runTest {
        val change = change()
        assertTrue(change.asks(local()))
        assertEquals(setOf(SignOutLoss.UNSYNCED_DATA), change.losses())

        assertEquals(MoodleSiteChange.Applied(kept = true, signedOut = true), change.apply(local()))

        assertEquals(listOf("sign out", "store https://localhost:8443 a"), steps)
    }

    @Test
    fun `a change that could not be kept still says the account signed out`() = runTest {
        keeps = false

        assertEquals(MoodleSiteChange.Applied(kept = false, signedOut = true), change().apply(local()))
    }

    @Test
    fun `with no school account, or no move, it only keeps the change`() = runTest {
        val change = change()
        held = false
        assertFalse(change.asks(local()))
        assertEquals(emptySet<SignOutLoss>(), change.losses())
        assertEquals(MoodleSiteChange.Applied(kept = true, signedOut = false), change.apply(local()))

        held = true
        applied = local()
        assertFalse(change.asks(local(privateToken = "other")))
        change.apply(local(privateToken = "other"))

        assertEquals(listOf("store https://localhost:8443 a", "store https://localhost:8443 a"), steps)
    }

    @Test
    fun `a switch keeps, waits out the wipe and restarts, on the application's scope`() = runTest(UnconfinedTestDispatcher()) {
        applied = local()
        kept = local()
        var failed: MoodleSiteChange.Applied? = null

        change().switchTo(null, restart = { steps += "restart" }, failed = { failed = it })

        assertEquals(listOf("sign out", "store null", "await", "restart"), steps)
        assertEquals(null, kept)
        assertEquals(null, failed)
    }

    @Test
    fun `a switch runs on to its restart when the page that started it goes during the wait`() = runTest(UnconfinedTestDispatcher()) {
        val wiped = CompletableDeferred<Unit>()
        val change = MoodleSiteChange(
            applied = { applied },
            store = { steps += "store ${it?.let(::describe)}"; true },
            holdsSchoolAccount = { held },
            signOutLosses = { emptySet() },
            signOutSchool = { steps += "sign out" },
            awaitWipe = { steps += "await"; wiped.await() },
            scope = backgroundScope,
        )
        val page = CoroutineScope(Job() + Dispatchers.Unconfined)

        page.launch { change.switchTo(local(), restart = { steps += "restart" }, failed = {}) }
        assertEquals(listOf("sign out", "store https://localhost:8443 a", "await"), steps)
        page.cancel()
        wiped.complete(Unit)

        assertEquals(listOf("sign out", "store https://localhost:8443 a", "await", "restart"), steps)
    }

    @Test
    fun `a switch that could not keep the change restarts nothing, and says what happened`() = runTest(UnconfinedTestDispatcher()) {
        keeps = false
        var failed: MoodleSiteChange.Applied? = null

        change().switchTo(local(), restart = { steps += "restart" }, failed = { failed = it })

        assertEquals(listOf("sign out", "store https://localhost:8443 a"), steps)
        assertEquals(MoodleSiteChange.Applied(kept = false, signedOut = true), failed)
    }
}
