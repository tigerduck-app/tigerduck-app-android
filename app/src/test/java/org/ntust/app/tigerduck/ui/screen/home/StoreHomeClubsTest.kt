package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.clubs.CountedClubStores
import org.ntust.app.tigerduck.clubs.FakeClubServer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.activity
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * Home's clubs as Home opens, on the main thread (HomeClubsViewModel): the stores are built on
 * their own thread, as each reads and decodes its stored copy, and the time machine has no club
 * until they are in, then theirs.
 */
class StoreHomeClubsTest {

    private val context = JvmContext()
    private val counted = CountedClubStores(context, FakeClubServer())
    private val day = setOf("2026-11-05")

    @After
    fun tearDown() = counted.close()

    @Test
    fun `Home's clubs are built off the thread that makes them, and come once they are in`() = runBlocking {
        // What the stores hold from before: a subscribed club, and the feed with its activity.
        ClubSubscriptions(context.getSharedPreferences("club_subscriptions", 0)).subscribe(9001, testSignIn())
        context.getSharedPreferences("club_activities", 0).edit()
            .putString("payload", envelope(activity(1, 9001, "2026-11-05", "19:00", "21:00")))
            .commit()
        val held = counted.hold()

        val clubs = storeHomeClubs(CoroutineScope(Dispatchers.Unconfined), counted.stores, emptyFlow(), emptyFlow())

        assertEquals("built by the thread that made Home's clubs", emptyList<String>(), counted.built.toList())
        assertEquals(emptyList<Int>(), clubs.occurrences(day).map { it.id })

        held.countDown()
        withTimeout(10_000) { clubs.changes.first() }

        assertEquals(setOf("subscriptions on club-io", "feed on club-io", "directory on club-io"), counted.built.toSet())
        assertEquals(listOf(1), clubs.occurrences(day).map { it.id })
    }
}
