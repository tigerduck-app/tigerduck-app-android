package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.push.ClubSubscriptionsSyncer
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The subscribe screen's edits, which the class table makes on the main thread: the store is built
 * on the stores' own thread ([ClubStores]), so an edit made before it is in waits for it, and the
 * edits keep the order they were made in.
 */
class ClubEditsTest {

    private val context = JvmContext()
    private val counted = CountedClubStores(context, FakeClubServer())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
        counted.close()
    }

    private fun edits(): ClubEdits {
        // TigerSync off: an edit is kept and nothing is sent.
        val syncer = ClubSubscriptionsSyncer({ error("TigerSync is off") }, { counted.stores.subscriptions() }, { false }, scope)
        return ClubEdits(counted.stores, syncer, ClubFeeds(counted.stores, counted.io), scope)
    }

    @Test
    fun `edits made before the store is in wait for it, built off the caller's thread, and keep their order`() = runBlocking {
        val held = counted.hold()
        val edits = edits()
        val signIn = testSignIn()

        edits.subscribe(9001, signIn)
        edits.subscribe(9002, signIn)
        edits.subscribe(9003, signIn)
        edits.unsubscribe(9002, signIn)
        assertEquals("built by the thread that made the edits", emptyList<String>(), counted.built.toList())

        held.countDown()
        withTimeout(10_000) { while (scope.coroutineContext.job.children.any { it.isActive }) delay(5) }

        assertEquals(listOf(9001, 9003), counted.subscriptions.get().subscribedIds)
        assertTrue(counted.built.toList().toString(), counted.built.all { it.endsWith(" on club-io") })
    }
}
