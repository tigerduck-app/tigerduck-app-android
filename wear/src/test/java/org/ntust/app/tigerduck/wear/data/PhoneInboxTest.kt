package org.ntust.app.tigerduck.wear.data

import android.content.Context
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    @Volatile private var redraws = 0

    private val inbox = PhoneInbox(scope, { schedule }, { storage() }, { pins }, { held() }, { redraws++ })

    @After
    fun stopTheInbox() = runBlocking { withTimeout(10_000) { scope.coroutineContext.job.cancelAndJoin() } }

    /** Waits for all handed to the inbox so far: a read of the Data Layer handed over last comes last. */
    private fun settle() = runBlocking {
        val items = held
        val reached = CompletableDeferred<Unit>()
        held = { reached.complete(Unit); emptyList() }
        inbox.catchUp()
        withTimeout(10_000) { reached.await() }
        held = items
    }

    private fun catchUp(vararg items: PhoneItem) = runBlocking {
        val read = CompletableDeferred<Unit>()
        held = { read.complete(Unit); items.toList() }
        inbox.catchUp()
        withTimeout(10_000) { read.await() }
        settle()
    }

    private fun account(version: Long, username: String?, sentAt: Long = System.currentTimeMillis()) = PhoneItem(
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

    private fun courses(syncedAt: Long, vararg courseNos: String, gzipped: ByteArray? = null) = PhoneItem(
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
        inbox.receive(listOf(account(1, "B10000001"), courses(1_000, "CC900")))
        settle()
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
        inbox.receive(listOf(account(1, "B10000001")))
        settle()
        storage = { throw SecurityException("the encrypted storage would not open") }
        inbox.receive(listOf(account(2, username = null)))
        settle()
        assertEquals("B10000001", credentials.libraryUsername)

        storage = { credentials }
        catchUp(account(2, username = null))

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `an account switched while the watch was away is the next one's, and the one before does not come back`() {
        inbox.receive(listOf(account(1, "B10000001")))

        catchUp(account(3, "B10000002"))
        assertEquals("B10000002", credentials.libraryUsername)

        // The first account's change, told late.
        inbox.receive(listOf(account(2, "B10000001")))
        settle()
        assertEquals("B10000002", credentials.libraryUsername)
    }

    @Test
    fun `an account told late does not undo the sign-out read before it`() {
        catchUp(account(2, username = null))

        inbox.receive(listOf(account(1, "B10000001")))
        settle()

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `a change told while the Data Layer is read is stored after what was read`() {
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
        answer.complete(Unit)
        settle()

        assertFalse(stored().loggedIn)
    }

    @Test
    fun `of the items two phones left, the newest schedule and account are kept`() {
        catchUp(
            account(9, username = null), courses(9_000),
            account(1, "B10000001"), courses(1_000, "CC900"),
        )

        assertNull(credentials.libraryUsername)
        assertFalse(stored().loggedIn)
    }

    @Test
    fun `a schedule the watch holds already is not stored or drawn again`() {
        inbox.receive(listOf(courses(1_000, "CC900")))
        settle()

        catchUp(courses(1_000, "CC900"))

        assertEquals(1, redraws)
    }

    @Test
    fun `a schedule that cannot be read does not hold back the sign-out beside it`() {
        inbox.receive(listOf(account(1, "B10000001")))

        inbox.receive(listOf(courses(2_000, gzipped = byteArrayOf(1, 2, 3)), account(2, username = null)))
        settle()

        assertNull(credentials.libraryUsername)
    }

    @Test
    fun `an account with no date, from an older phone, is taken when told and not when found`() {
        catchUp(account(1, "B10000001", sentAt = 0))
        assertNull(credentials.libraryUsername)

        inbox.receive(listOf(account(1, "B10000001", sentAt = 0)))
        settle()
        assertEquals("B10000001", credentials.libraryUsername)
    }
}
