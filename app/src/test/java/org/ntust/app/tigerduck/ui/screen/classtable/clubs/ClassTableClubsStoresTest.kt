package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.clubs.CountedClubStores
import org.ntust.app.tigerduck.clubs.FakeClubServer
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.activity
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.club
import org.ntust.app.tigerduck.clubs.FakeClubServer.Companion.envelope
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The class table's clubs as the page opens, on the main thread (`hiltViewModel()` in
 * ClassTableScreen): no club store is built there. Each is built on the stores' own thread, and the
 * week, the subscriptions and the directory come once they are in; an edit made then is applied at
 * once, as before.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClassTableClubsStoresTest {

    private val context = JvmContext()
    private val counted = CountedClubStores(context, FakeClubServer())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
        counted.close()
        Dispatchers.resetMain()
    }

    private fun clubs(): ClassTableClubsViewModel = testClubsViewModel(counted, scope)

    /** Waits for its flows, one of which may be on the stores' thread and come back to a main dispatcher that is gone. */
    private suspend fun ClassTableClubsViewModel.end() = viewModelScope.coroutineContext.job.cancelAndJoin()

    @Test
    fun `the subscribe screen's search takes a club's keywords too`() = runBlocking {
        context.getSharedPreferences("club_directory", 0).edit()
            .putString("payload", envelope(club(9001, "測試棋藝社", "Test Chess Club") + "," + club(9002, "登山社", "Hiking Club"))).commit()
        val clubs = clubs()
        try {
            withTimeout(10_000) { while (clubs.directoryState.value.clubs.isEmpty()) delay(5) }

            assertEquals(listOf(9001), clubs.search("gmaster").map { it.id })
            assertEquals(listOf(9002), clubs.search("hiking").map { it.id })
        } finally {
            clubs.end()
        }
    }

    @Test
    fun `opening the class table builds no club store on its thread, and the clubs come once the stores are in`() = runBlocking {
        // What the stores hold from before: a subscribed club, its activity today, and the directory.
        ClubSubscriptions(context.getSharedPreferences("club_subscriptions", 0)).subscribe(9001, testSignIn())
        context.getSharedPreferences("club_activities", 0).edit()
            .putString("payload", envelope(activity(1, 9001, TaipeiClock.today().toString(), "19:00", "21:00"))).commit()
        context.getSharedPreferences("club_directory", 0).edit()
            .putString("payload", envelope(club(9001, "測試棋藝社", "Test Chess Club"))).commit()
        val held = counted.hold()

        val clubs = clubs()
        try {
            assertEquals("built by the thread that opened the page", emptyList<String>(), counted.built.toList())
            assertEquals(emptyMap<Int, Any>(), clubs.week.value)

            held.countDown()
            withTimeout(10_000) {
                while (clubs.week.value.isEmpty() || clubs.directoryState.value.clubs.isEmpty() || clubs.document.value.subscribedIds.isEmpty()) delay(5)
            }

            assertEquals(setOf("subscriptions on club-io", "feed on club-io", "directory on club-io"), counted.built.toSet())
            assertEquals(listOf(1), clubs.week.value.values.flatten().map { it.id })
            assertEquals(listOf(9001), clubs.directoryState.value.clubs.map { it.id })
            assertEquals("測試棋藝社", clubs.displayName(clubs.directoryState.value.clubs.single()))
            assertEquals(listOf(9001), clubs.search("棋藝").map { it.id })

            clubs.subscribe(9002)
            assertEquals("an edit once the stores are in is applied at once", listOf(9001, 9002), counted.subscriptions.get().subscribedIds)
        } finally {
            clubs.end()
        }
    }

    @Test
    fun `a block's ignore marks the activity, its unsubscribe drops the club, and the page's opening trims passed ignores`() = runBlocking {
        val today = TaipeiClock.today()
        ClubSubscriptions(context.getSharedPreferences("club_subscriptions", 0)).subscribe(9001, testSignIn())
        val prefs = context.getSharedPreferences("club_activities", 0)
        prefs.edit()
            .putString("payload", envelope(activity(1, 9001, today.toString(), "19:00", "21:00")))
            .putString("ignoredClubActivities", """{"7": "2020-01-06", "8": "${today.plusDays(1)}"}""")
            .commit()

        val clubs = clubs()
        try {
            withTimeout(10_000) { while (clubs.week.value.isEmpty()) delay(5) }
            // The page trims passed ignores in a coroutine of its own (dropPassedIgnores), which can
            // land after the week shows: wait for it rather than read the file at once.
            val trimmed = """{"8":"${today.plusDays(1)}"}"""
            withTimeout(10_000) { while (prefs.getString("ignoredClubActivities", null) != trimmed) delay(5) }
            assertEquals(trimmed, prefs.getString("ignoredClubActivities", null))

            clubs.setIgnored(true, clubs.week.value.values.flatten().single())
            withTimeout(10_000) { while (clubs.week.value.values.flatten().none { it.isIgnored }) delay(5) }

            clubs.setIgnored(false, clubs.week.value.values.flatten().single())
            withTimeout(10_000) { while (clubs.week.value.values.flatten().any { it.isIgnored }) delay(5) }

            clubs.unsubscribe(9001)
            assertEquals(emptyList<Int>(), counted.subscriptions.get().subscribedIds)
        } finally {
            clubs.end()
        }
    }
}
