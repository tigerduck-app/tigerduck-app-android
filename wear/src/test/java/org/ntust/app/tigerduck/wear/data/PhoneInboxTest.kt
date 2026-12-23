package org.ntust.app.tigerduck.wear.data

import android.content.Context
import com.google.android.gms.common.api.Releasable
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.WearProtocol
import org.ntust.app.tigerduck.shared.tls.PinDocumentVerifier
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/**
 * A sign-out on the phone clears the watch once it is back, however the change was lost: the item
 * stays in the Data Layer, and [PhoneInbox.catchUp] reads it as the watch app starts
 * (tigerduck-app#1257, the iPhone's own case of it).
 */
@RunWith(RobolectricTestRunner::class)
class PhoneInboxTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val schedule = SchedulePersistence(context)
    private val credentials =
        WatchLibraryCredentialStore(context.getSharedPreferences("inbox-library", Context.MODE_PRIVATE))
    private val pins = WatchTlsPins(
        context.getSharedPreferences("inbox-pins", Context.MODE_PRIVATE), PinDocumentVerifier(emptyMap()), phoneBuild = 1,
    )

    /** The items the Data Layer holds. */
    @Volatile private var held: suspend () -> List<PhoneItem> = { emptyList() }
    @Volatile private var storage: () -> WatchLibraryCredentialStore = { credentials }
    @Volatile private var onPins: () -> Unit = {}
    @Volatile private var redraws = 0

    private val inbox = PhoneInbox(scope, { schedule }, { storage() }, { onPins(); pins }, { held() }, { redraws++ })

    // The schedule's store outlives a test: each starts from one no item here equals.
    @Before
    fun emptyTheSchedule() = runBlocking {
        val none = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("[]".toByteArray()) } }
        schedule.write(
            none.toByteArray(), SchedulePersistence.DEFAULT_ACCENT, accentGradient = null, syncedAtMs = 0, loggedIn = false, languageTag = null,
            disableScreenCaptureProtection = false, quietDays = null, visualPreset = null, courseChanges = null, phoneNode = null,
        )
    }

    @After
    fun stopTheInbox() = runBlocking { withTimeout(10_000) { scope.coroutineContext.job.cancelAndJoin() } }

    /** Waits for all handed to the inbox so far: TLS pins handed over last are stored last. */
    private fun settle() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        onPins = { reached.complete(Unit) }
        inbox.receive(listOf(PhoneItem(PHONE, WearProtocol.TlsPins.PATH, DataMap())))
        withTimeout(10_000) { reached.await() }
        onPins = {}
    }

    private fun tell(vararg items: PhoneItem) {
        inbox.receive(items.toList())
        settle()
    }

    private fun catchUp(vararg items: PhoneItem) {
        held = { items.toList() }
        inbox.catchUp()
        settle()
    }

    private fun account(version: Long, username: String?, sentAt: Long = System.currentTimeMillis()) = PhoneItem(
        PHONE,
        WearProtocol.LibraryCredentials.PATH,
        DataMap().apply {
            putBoolean(WearProtocol.LibraryCredentials.KEY_HAS_CREDENTIALS, username != null)
            putLong(WearProtocol.LibraryCredentials.KEY_VERSION, version)
            if (username != null) {
                putString(WearProtocol.LibraryCredentials.KEY_USERNAME, username)
                putString(WearProtocol.LibraryCredentials.KEY_PASSWORD, "pw")
                putString(WearProtocol.LibraryCredentials.KEY_TOKEN, "token")
                putLong(WearProtocol.LibraryCredentials.KEY_ISSUED_AT_MS, sentAt)
            }
        },
    )

    private fun courses(syncedAt: Long, vararg courseNos: String, gzipped: ByteArray? = null, node: String = PHONE) = PhoneItem(
        node,
        WearProtocol.Schedule.PATH,
        DataMap().apply {
            val json = courseNos.joinToString(",", "[", "]") {
                """{"courseNo":"$it","courseName":"$it","instructor":"","credits":3,"classroom":"","scheduleJson":"{}","isManual":false}"""
            }
            val bytes = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json.toByteArray()) } }
            putByteArray(WearProtocol.Schedule.KEY_COURSES, gzipped ?: bytes.toByteArray())
            putLong(WearProtocol.Schedule.KEY_SYNCED_AT, syncedAt)
            putBoolean(WearProtocol.Schedule.KEY_LOGGED_IN, courseNos.isNotEmpty())
        },
    )

    private fun stored(): WatchSnapshot = runBlocking { schedule.flow.first() }

    @Test
    fun `a sign-out the watch was never told of clears its library account and classes at its next start`() {
        tell(account(1, "B10000001"), courses(1_000, "CC900"))
        assertEquals("B10000001", credentials.libraryUsername)
        assertEquals(listOf("CC900"), stored().courses.map { it.courseNo })

        catchUp(account(2, username = null), courses(2_000))

        assertNull(credentials.libraryUsername)
        assertNull(credentials.libraryPassword)
        assertNull(credentials.libraryToken)
        assertFalse(stored().loggedIn)
        assertTrue(stored().courses.isEmpty())
    }

    @Test
    fun `a sign-out whose store failed is stored by the next catch up`() {
        tell(account(1, "B10000001"))
        storage = { throw SecurityException("the encrypted storage would not open") }
        tell(account(2, username = null))

        storage = { credentials }
        assertEquals("B10000001", credentials.libraryUsername)
        catchUp(account(2, username = null))

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `an account switched while the watch was away is the next one's, and the one before does not come back`() {
        tell(account(1, "B10000001"))

        catchUp(account(3, "B10000002"))
        assertEquals("B10000002", credentials.libraryUsername)

        // The first account's change, told late.
        tell(account(2, "B10000001"))
        assertEquals("B10000002", credentials.libraryUsername)
    }

    @Test
    fun `an account told late does not undo the sign-out read before it`() {
        catchUp(account(2, username = null))

        tell(account(1, "B10000001"))

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `a sign-out told while the Data Layer is read is stored after what was read`() {
        tell(courses(500, "CC800"))
        val reading = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        held = {
            reading.complete(Unit)
            answer.await()
            listOf(courses(1_000, "CC900"))
        }
        inbox.catchUp()
        runBlocking { withTimeout(10_000) { reading.await() } }

        inbox.receive(listOf(courses(2_000)))
        held = { listOf(courses(2_000)) }
        answer.complete(Unit)
        settle()

        assertEquals(2_000L, stored().syncedAtMs)
        assertFalse(stored().loggedIn)
        assertEquals("told, read, told", 3, redraws)
    }

    @Test
    fun `a schedule told before a sign-out that was read first does not bring the classes back`() {
        tell(courses(500, "CC900"))
        catchUp(courses(2_000))

        tell(courses(1_000, "CC900"))

        assertEquals(2_000L, stored().syncedAtMs)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `a sign-out told by a phone whose clock moved back is stored`() {
        tell(courses(5_000, "CC900"))

        held = { listOf(courses(1_000)) }
        tell(courses(1_000))

        assertEquals(1_000L, stored().syncedAtMs)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `a schedule told is stored when the Data Layer cannot be read`() {
        tell(courses(1_000, "CC900"))

        held = { throw IllegalStateException("made-up failure") }
        tell(courses(2_000))

        assertFalse(stored().loggedIn)
    }

    @Test
    fun `classes told before a sign-out do not come back when the Data Layer cannot be read`() {
        tell(courses(500, "CC900"))
        catchUp(courses(2_000))

        held = { throw IllegalStateException("made-up failure") }
        tell(courses(1_000, "CC900"))

        assertEquals(2_000L, stored().syncedAtMs)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `a new phone's sign-out whose store failed is stored by the next catch up`() {
        tell(courses(9_000, "CC900"))
        tell(courses(1_000, gzipped = byteArrayOf(1, 2, 3), node = "new"))
        assertTrue(stored().loggedIn)

        catchUp(courses(9_000, "CC900"), courses(1_000, node = "new"))

        assertFalse(stored().loggedIn)
    }

    @Test
    fun `an earlier phone's classes never replace this one's sign-out, whatever its clock says and wherever it comes`() {
        val earlier = courses(9_000, "CC900", node = "earlier")
        tell(courses(1_000, "CC100"))

        // The sign-out missed, then found, then held already.
        for (items in listOf(listOf(earlier, courses(2_000)), listOf(courses(2_000), earlier), listOf(earlier))) {
            catchUp(*items.toTypedArray())
            assertEquals(2_000L, stored().syncedAtMs)
            assertFalse(stored().loggedIn)
        }
    }

    @Test
    fun `a new phone's schedule is taken once told, and caught up with from then on`() {
        tell(courses(9_000, "CC900"))

        tell(courses(1_000, "CC100", node = "new"))
        assertEquals(listOf("CC100"), stored().courses.map { it.courseNo })

        catchUp(courses(9_000, "CC900"), courses(2_000, node = "new"))
        assertEquals(2_000L, stored().syncedAtMs)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `of two phones' accounts the newest version is kept, in either order`() {
        catchUp(account(1, "B10000001"), account(9, username = null))
        assertNull(credentials.libraryUsername)

        catchUp(account(11, "B10000002"), account(10, "B10000001"))
        assertEquals("B10000002", credentials.libraryUsername)
    }

    @Test
    fun `a schedule the watch holds already is not stored or drawn again`() {
        tell(courses(1_000, "CC900"))

        catchUp(courses(1_000, "CC900"))

        assertEquals(1, redraws)
    }

    @Test
    fun `a push that starts the process is stored and drawn once, though the start's catch up finds it too`() {
        catchUp(courses(1_000, "CC900"))

        tell(courses(1_000, "CC900"))
        assertEquals(1, redraws)

        // Another phone's of the same moment is another schedule.
        tell(courses(1_000, node = "new"))
        assertEquals(2, redraws)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `a catch up asked for during another does not read again`() {
        var reads = 0
        val reading = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        held = {
            reads++
            reading.complete(Unit)
            answer.await()
            emptyList()
        }
        inbox.catchUp()
        runBlocking { withTimeout(10_000) { reading.await() } }
        inbox.catchUp()
        answer.complete(Unit)
        settle()
        assertEquals(1, reads)

        inbox.catchUp()
        settle()
        assertEquals("one after it does", 2, reads)
    }

    @Test
    fun `a buffer that comes after the wait for it ended is released`() = runBlocking {
        val released = CompletableDeferred<Unit>()
        val source = TaskCompletionSource<Releasable>()
        val copied = source.task.copied { "items" }
        val waiting = launch { copied.await() }
        waiting.cancelAndJoin()

        source.setResult(Releasable { released.complete(Unit) })

        withTimeout(10_000) { released.await() }
    }

    @Test
    fun `a schedule that cannot be read does not hold back the sign-out beside it`() {
        tell(account(1, "B10000001"))

        tell(courses(2_000, gzipped = byteArrayOf(1, 2, 3)), account(2, username = null))

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `an account with no date, from an older phone, is taken when told and not when found`() {
        catchUp(account(1, "B10000001", sentAt = 0))
        assertNull(credentials.libraryUsername)

        tell(account(1, "B10000001", sentAt = 0))
        assertEquals("B10000001", credentials.libraryUsername)
    }

    private companion object {
        const val PHONE = "phone"
    }
}
