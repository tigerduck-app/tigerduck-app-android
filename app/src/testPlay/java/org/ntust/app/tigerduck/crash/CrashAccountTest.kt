package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * The account a crash names: the internal user id the backend's access token is for (`sub`), as
 * iOS's `CrashReport.userId(fromAccessToken:)`, noted at each change and kept with the process
 * for a native crash or an ANR read at a later launch.
 */
class CrashAccountTest {

    private val kept = mutableListOf<ByteArray?>()
    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    private val account = CrashAccount(facts) { kept += it }

    /** A made-up token of the backend's shape: header, claims and a signature nothing checks here. */
    private fun token(claims: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return encoder.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray()) + "." +
            encoder.encodeToString(claims.toByteArray()) + ".not-a-real-signature"
    }

    @Test
    fun `the account is the token's subject, kept with the process beside the build that runs`() {
        account.note(token("""{"sub":"$USER","sid":"x","exp":1}"""))

        assertEquals(USER, account.userId)
        assertEquals(CrashAccount.PastProcess("4.1.1", "32", "14", USER), CrashAccount.pastProcessOf(kept.single()))
        assertTrue("within the system's 128 bytes", kept.single()!!.size <= 128)
    }

    @Test
    fun `with no account the process still keeps its build`() {
        account.note(null)

        assertEquals(CrashAccount.PastProcess("4.1.1", "32", "14", null), CrashAccount.pastProcessOf(kept.single()))
    }

    @Test
    fun `a dropped token, or one this cannot read, names no account`() {
        account.note(token("""{"sub":"$USER"}"""))
        listOf(null, "", "abc", "a.b.c", token("""{"sub":"B11000000"}"""), token("""{"sid":"x"}"""), token("[1]")).forEach {
            account.note(it)
            assertNull(it, account.userId)
            assertNull(it, CrashAccount.pastProcessOf(kept.last())!!.userId)
        }
    }

    @Test
    fun `a summary this build did not write is none`() {
        assertNull(CrashAccount.pastProcessOf(null))
        assertNull(CrashAccount.pastProcessOf(ByteArray(0)))
        assertNull("an account alone, with no build", CrashAccount.pastProcessOf(USER.toByteArray()))
        assertNull(CrashAccount.pastProcessOf("1\n4.1.1\n32\n14\nB11000000".toByteArray()))
        assertNull(CrashAccount.pastProcessOf("2\n4.1.1\n32\n14\n".toByteArray()))
        assertNull(CrashAccount.pastProcessOf("1\n\n32\n14\n".toByteArray()))
    }

    @Test
    fun `a failure to keep it with the process still notes it`() {
        val failing = CrashAccount(facts) { error("no ActivityManager here") }

        failing.note(token("""{"sub":"$USER"}"""))

        assertEquals(USER, failing.userId)
    }

    private companion object {
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    }
}
