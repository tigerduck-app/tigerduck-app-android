package org.ntust.app.tigerduck.wear.data

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * What the phone sends keeps the watch's own library sign-in, begun before it,
 * from storing the account it was for (tigerduck-app/tigerduck-app-android#293).
 */
@RunWith(RobolectricTestRunner::class)
class WatchLibraryCredentialStoreTest {

    // Plain preferences: Robolectric has no Android keystore for the encrypted ones.
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch-library-test", Context.MODE_PRIVATE)
    private val store = WatchLibraryCredentialStore(prefs)

    private var version = 0L

    private fun push(
        username: String?,
        sentAt: Long = System.currentTimeMillis(),
        password: String = "pw",
        token: String? = null,
        tokenExpiry: Long = 0L,
    ) = store.applyPush(
        hasCredentials = username != null,
        username = username,
        password = username?.let { password },
        token = token,
        tokenExpiry = tokenExpiry,
        version = ++version,
        issuedAtMs = sentAt,
    )

    // The watch signing in with what the phone sent, as LibraryService does once the library answers.
    private fun signIn(generation: Int, username: String = "B10000001") =
        store.saveLibrarySignIn(generation, username, "pw", "token", Long.MAX_VALUE, byUser = false)

    @Test
    fun `the watch's sign-in stores its token for the account the phone sent`() {
        push("B10000001")
        assertTrue(signIn(store.libraryAccountGeneration))
        assertEquals("B10000001", store.libraryUsername)
        assertEquals("token", store.libraryToken)
    }

    @Test
    fun `a wipe from the phone keeps a sign-in begun before it from storing the account`() {
        push("B10000001")
        val generation = store.libraryAccountGeneration

        assertEquals(WatchLibraryCredentialStore.ApplyResult.WIPED, push(null))

        assertFalse(signIn(generation))
        assertNull(store.libraryUsername)
        assertNull(store.libraryPassword)
        assertNull(store.libraryToken)
    }

    @Test
    fun `another account from the phone keeps a sign-in for the one before from storing it`() {
        push("B10000001")
        val generation = store.libraryAccountGeneration

        push("B10000002")

        assertFalse(signIn(generation))
        assertEquals("B10000002", store.libraryUsername)
        assertNull(store.libraryToken)
    }

    @Test
    fun `the same account in another case from the phone is not another account`() {
        push("B10000001")
        val generation = store.libraryAccountGeneration

        push("b10000001")

        assertTrue(signIn(generation))
        assertEquals("token", store.libraryToken)
    }

    @Test
    fun `the same account with spaces around it from the phone is not another account`() {
        push(" b10000001 ")
        val generation = store.libraryAccountGeneration

        push("B10000001")

        assertTrue(signIn(generation))
        assertEquals("token", store.libraryToken)
    }

    @Test
    fun `a purge keeps a sign-in begun before it from storing the account`() {
        push("B10000001")
        val generation = store.libraryAccountGeneration

        store.clear()

        assertFalse(signIn(generation))
        assertNull(store.libraryUsername)
    }

    private val now = System.currentTimeMillis()

    /** The watch holds a token of its own, good for an hour. */
    private fun signedInOnTheWatch(expiry: Long = now + 3_600_000) {
        push("B10000001")
        assertTrue(store.saveLibrarySignIn(store.libraryAccountGeneration, "B10000001", "pw", "watch", expiry, byUser = false))
    }

    @Test
    fun `the phone's expired, missing or shorter token does not replace the watch's live one`() {
        signedInOnTheWatch()

        push("B10000001", token = "phone", tokenExpiry = now - 1_000)
        push("B10000001", token = null)
        push("b10000001", token = "phone", tokenExpiry = now + 60_000)

        assertEquals("watch", store.libraryToken)
        assertEquals(now + 3_600_000, store.libraryTokenExpiry)
    }

    @Test
    fun `the phone's longer token replaces the watch's, and any of its replaces one that ran out`() {
        signedInOnTheWatch()
        push("B10000001", token = "phone", tokenExpiry = now + 7_200_000)
        assertEquals("phone", store.libraryToken)

        push(null)
        signedInOnTheWatch(expiry = now - 1_000)
        push("B10000001", token = null)
        assertNull(store.libraryToken)
    }

    @Test
    fun `another password or account takes the watch's live token away`() {
        signedInOnTheWatch()
        push("B10000001", password = "new")
        assertNull(store.libraryToken)

        push(null)
        signedInOnTheWatch()
        push("B10000002")
        assertNull(store.libraryToken)
        assertEquals(0L, store.libraryTokenExpiry)
    }

    @Test
    fun `an account sent over seven days ago is never written to the watch`() {
        val old = System.currentTimeMillis() - WatchLibraryCredentialStore.CREDENTIAL_TTL_MS - 1_000

        assertEquals(WatchLibraryCredentialStore.ApplyResult.REJECTED_EXPIRED, push("B10000001", sentAt = old))

        // The stored values themselves: the getters purge what is too old.
        assertTrue(prefs.all.isEmpty())
    }
}
