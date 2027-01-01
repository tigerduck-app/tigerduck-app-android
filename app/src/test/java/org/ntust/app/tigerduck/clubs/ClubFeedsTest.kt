package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.clubs.FakeClubServer.Answer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.activity
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.club
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File
import java.time.Instant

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

    /** A store holding the pen pal Lin, who shares the club 9001, drawn unless [paused]. */
    private fun penPalSharingClubs(paused: Boolean = false) = ImportedClassTableStore(
        { File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined, pausesPenPals = { paused },
    ).also { people ->
        val switches = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = false)
        val lin = ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51", studentId = "B11300001", nickname = "Lin", importedAt = Instant.EPOCH,
            sharedAt = null, terms = emptyList(),
            penPal = PenPalRecord("Lin", Instant.EPOCH, switches, switches, clubs = listOf(PenPalClub(9001, "#2ECC71"))),
        )
        runBlocking { people.update(signIn) { listOf(lin) } }
    }

    @Test
    fun `a refresh with no subscription but a pen pal's clubs drawn fetches the feed and the directory`() = runBlocking {
        server.enqueue("activities", Answer(body = envelope(activity(1, 9001, "2026-11-05", "19:00", "21:00"))))
        server.enqueue("clubs", Answer(body = envelope(club(9001, "測試棋藝社", "Test Chess Club"))))
        val feeds = ClubFeeds(counted.stores, counted.io, penPalSharingClubs())

        assertTrue(feeds.holdsFeed())
        feeds.refresh(signIn)

        assertEquals(1, server.requests("activities").size)
        assertEquals(1, server.requests("clubs").size)
    }

    @Test
    fun `a pen pal's clubs hold no feed while the device's own sync pauses the pen pals`() = runBlocking {
        val feeds = ClubFeeds(counted.stores, counted.io, penPalSharingClubs(paused = true))

        assertFalse(feeds.holdsFeed())
        feeds.refresh(signIn)

        assertEquals(0, server.requests.size)
    }
}
