package org.ntust.app.tigerduck.clubs

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.push.DocumentServer
import org.ntust.app.tigerduck.push.SettingsDocumentEnvelope
import org.ntust.app.tigerduck.push.syncClubSubscriptions
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.util.JvmContext
import java.time.Instant
import java.time.LocalDate

/**
 * The club activities the student ignores (iOS ClubIgnoreTests, ClubSubscriptionsDocumentTests and
 * ClubIgnoresDocumentMoveMigrationTests): by activity id and day in the `ignored` part of the
 * `club_subscriptions` document, which follows the student.
 */
class ClubIgnoresTest {

    private val context = JvmContext()
    private val prefs = context.getSharedPreferences("club_subscriptions", 0)
    private val earlier = context.getSharedPreferences("club_activities", 0)
    private var now = taipei(5, 9)
    private val series = SignInSeries()
    private val signIn: SignIn get() = series.current

    private fun taipei(day: Int, hour: Int): Instant = LocalDate.of(2026, 11, day).atTime(hour, 0).atZone(TaipeiClock.zone).toInstant()

    private fun store(clock: () -> Instant = { now }) =
        ClubSubscriptions(prefs, earlier, { clock().atZone(TaipeiClock.zone).toLocalDate() }, clock)

    /** Another device of the student, with a store and a clock of its own. */
    private fun device(clock: () -> Instant) = ClubSubscriptions(
        JvmContext().getSharedPreferences("club_subscriptions", 0), null, { clock().atZone(TaipeiClock.zone).toLocalDate() }, clock,
    )

    private val server = DocumentServer()

    private fun sync(store: ClubSubscriptions, at: Instant) = runBlocking {
        store.adopt(syncClubSubscriptions(store.document.value, server, now = at) { true }!!, signIn)
    }

    private fun ignored(): JsonObject = server.stored!!.document.getAsJsonObject("ignored")

    @Test
    fun `an ignored activity is kept for this account and unsent, a store opened later still holds it, and undoing stops it`() {
        val store = store()
        store.setIgnored(true, 1, "2026-11-05", signIn)

        assertEquals(mapOf(1 to "2026-11-05"), store.ignoredNow())
        assertTrue(store.hasUnsentChanges)
        assertEquals(mapOf(1 to "2026-11-05"), store().ignoredNow())

        store.setIgnored(false, 1, "2026-11-05", signIn)
        assertEquals(emptyMap<Int, String>(), store.ignoredNow())
        assertEquals("a stop is an entry with its own time", setOf(1), store.document.value.ignored.keys)
    }

    @Test
    fun `an ignore ends with its day, even in a store kept open, and leaves this phone a day later`() {
        val store = store()
        store.setIgnored(true, 1, "2026-11-05", signIn)

        now = taipei(6, 9)
        assertEquals(emptyMap<Int, String>(), store.ignoredNow())
        store.dropExpiredIgnores(signIn)
        assertEquals("it stays through the day after its own", setOf(1), store.document.value.ignored.keys)

        now = taipei(7, 9)
        store.dropExpiredIgnores(signIn)
        assertEquals(emptySet<Int>(), store.document.value.ignored.keys)
        assertEquals(emptySet<Int>(), store().document.value.ignored.keys)
    }

    @Test
    fun `an ignore holds for its activity on one day, and ignoring it on another moves it`() {
        val store = store()
        store.setIgnored(true, 1, "2026-12-15", signIn)
        store.setIgnored(true, 1, "2026-11-05", signIn)
        assertEquals(mapOf(1 to "2026-11-05"), store.ignoredNow())
        assertFalse(store.setIgnored(false, 1, "2026-12-15", signIn).changed)
    }

    @Test
    fun `a sign-out forgets the ignores, and one for an ended sign-in is not kept`() {
        val store = store()
        store.setIgnored(true, 1, "2026-11-05", signIn)
        store.forgetAccount()
        assertEquals(emptyMap<Int, String>(), store().ignoredNow())

        val ended = signIn.also { series.end() }
        store.setIgnored(true, 1, "2026-11-05", ended)
        assertEquals(emptyMap<Int, String>(), store.ignoredNow())
    }

    @Test
    fun `what an earlier build ignored on this phone is taken up once, older than any change, and sent`() {
        earlier.edit().putString("ignoredClubActivities", """{"1": "2020-01-06", "2": "2026-11-06", "x": "2026-11-06", "3": 4}""").apply()

        val store = store()

        assertEquals(mapOf(2 to "2026-11-06"), store.ignoredNow())
        assertEquals("1970-01-01T00:00:00.000Z", store.document.value.ignored.getValue(2).at.text)
        assertEquals(setOf(2), store.document.value.ignored.keys)
        assertTrue(store.hasUnsentChanges)
        assertNull(earlier.getString("ignoredClubActivities", null))
        assertEquals(mapOf(2 to "2026-11-06"), store().ignoredNow())
    }

    @Test
    fun `stored ignores of an earlier build the app cannot read are dropped, not a crash, with nothing to send`() {
        earlier.edit().putString("ignoredClubActivities", "not json").apply()
        val store = store()
        assertEquals(emptyMap<Int, String>(), store.ignoredNow())
        assertFalse(store.hasUnsentChanges)
    }

    @Test
    fun `an old ignore gives way to a stop another device made since`() {
        val tablet = device { taipei(5, 8) }
        tablet.setIgnored(true, 2, "2026-11-06", signIn)
        tablet.setIgnored(false, 2, "2026-11-06", signIn)
        sync(tablet, taipei(5, 8))
        earlier.edit().putString("ignoredClubActivities", """{"2": "2026-11-06"}""").apply()

        val store = store()
        sync(store, now)

        assertEquals(emptyMap<Int, String>(), store.ignoredNow())
        assertEquals("nothing to write", 1, server.writes.size)
        assertFalse(store.hasUnsentChanges)
    }

    @Test
    fun `ignored on one device and stopped later on another, both show it again whichever syncs first`() {
        val tablet = device { taipei(5, 11) }
        val phone = store()
        phone.setIgnored(true, 7, "2026-11-08", signIn)
        tablet.setIgnored(true, 7, "2026-11-08", signIn)
        tablet.setIgnored(false, 7, "2026-11-08", signIn)

        sync(tablet, taipei(5, 11))
        sync(phone, now)

        assertEquals(emptyMap<Int, String>(), phone.ignoredNow())
        assertEquals(emptyMap<Int, String>(), tablet.ignoredNow())
    }

    @Test
    fun `an expired ignore leaves the server with a change and never alone, so two dates apart do not write in turn`() {
        val phone = store()
        phone.setIgnored(true, 1, "2026-11-05", signIn)
        sync(phone, now)
        ignored().getAsJsonObject("1").addProperty("note", "another writer's")
        val writes = server.writes.size

        // A tablet whose date is three days ahead counts it as over.
        val ahead = { taipei(8, 9) }
        val tablet = device(ahead)
        repeat(3) { sync(tablet, ahead()); sync(phone, now) }
        assertEquals("nothing written for the date alone", writes, server.writes.size)
        assertEquals(mapOf(1 to "2026-11-05"), phone.ignoredNow())

        tablet.setIgnored(true, 9, "2026-11-20", signIn)
        sync(tablet, ahead())
        assertEquals("the expired entry goes whole, with a real change", setOf("9"), ignored().keySet())

        // It still counts by the phone's date, which puts it back, once: then neither writes until someone changes something.
        sync(phone, now)
        assertEquals(setOf("1", "9"), ignored().keySet())
        assertEquals(writes + 2, server.writes.size)
        repeat(3) { sync(tablet, ahead()); sync(phone, now) }
        assertEquals(writes + 2, server.writes.size)

        // The phone's own date comes to it too: a change then takes it off, and no sync of either brings it back.
        now = taipei(8, 9)
        phone.setIgnored(true, 10, "2026-11-21", signIn)
        sync(phone, now)
        repeat(3) { sync(tablet, ahead()); sync(phone, now) }
        assertEquals(setOf("9", "10"), ignored().keySet())
        assertEquals(writes + 3, server.writes.size)
    }

    @Test
    fun `an entry of another shape reads as none and stays in the stored document`() {
        val held = JsonParser.parseString(
            """{"ignored": {"5": {"value": "yes", "day": "2026-11-09", "at": "2026-11-05T00:00:00.000Z"}, "x": {"value": true},
               "6": {"value": true, "day": "2026-11-09", "at": "2026-11-05T00:00:00.000Z", "color": 3}}, "future": [1]}""",
        ).asJsonObject
        server.stored = SettingsDocumentEnvelope(held, 4)
        val store = store()
        store.setIgnored(true, 1, "2026-11-10", signIn)

        sync(store, now)

        assertEquals(mapOf(1 to "2026-11-10", 6 to "2026-11-09"), store.ignoredNow())
        val written = server.stored!!.document
        assertEquals(setOf("5", "x", "6", "1"), ignored().keySet())
        assertEquals("yes", ignored().getAsJsonObject("5").get("value").asString)
        assertEquals(3, ignored().getAsJsonObject("6").get("color").asInt)
        assertEquals(1, written.getAsJsonArray("future").size())
    }
}
