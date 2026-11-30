package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.clubs.FakeClubServer.Answer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.activity
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.club
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The club fetches as the app's start reaches them: TigerDuckApp injects [ClubFeeds] in
 * `Application.onCreate` and refreshes it on every return to the foreground, both on the main
 * thread. Built, a club store reads and decodes its stored copy, the whole school's activity feed
 * among them, so no store is built with the feeds, and a refresh builds the ones it reads on the
 * stores' own thread.
 */
class ClubFeedsTest {

    private val context = JvmContext()
    private val server = FakeClubServer()
    private val counted = CountedClubStores(context, server)
    private val signIn = testSignIn()

    private fun feeds() = ClubFeeds(counted.stores, counted.io)

    @After
    fun tearDown() = counted.close()

    @Test
    fun `the feeds build no club store`() {
        feeds()

        assertEquals(emptyList<String>(), counted.built.toList())
    }

    @Test
    fun `a refresh with no subscription builds the subscriptions alone, on the stores' thread`() = runBlocking {
        feeds().refresh(signIn)

        assertEquals(listOf("subscriptions on club-io"), counted.built.toList())
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `a refresh with a subscription fetches the feed and the directory, each store built on the stores' thread`() = runBlocking {
        ClubSubscriptions(context.getSharedPreferences("club_subscriptions", 0)).subscribe(9001, signIn)
        server.enqueue("activities", Answer(body = envelope(activity(1, 9001, "2026-11-05", "19:00", "21:00"))))
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社", "Test Chess Club"))))

        feeds().refresh(signIn)

        assertEquals(setOf("subscriptions on club-io", "feed on club-io", "directory on club-io"), counted.built.toSet())
        assertEquals(1, server.requests("activities").size)
        assertEquals(1, server.requests("clubs").size)
    }
}
