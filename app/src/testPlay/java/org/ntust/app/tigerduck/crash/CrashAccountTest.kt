package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

/**
 * The account a crash names: the internal user id the backend's access token is for (`sub`), as
 * iOS's `CrashReport.userId(fromAccessToken:)`, noted at each change and kept with the process
 * for a native crash or an ANR read at a later launch.
 */
class CrashAccountTest {

    private val kept = mutableListOf<ByteArray?>()
    private val account = CrashAccount { kept += it }

    /** A made-up token of the backend's shape: header, claims and a signature nothing checks here. */
    private fun token(claims: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return encoder.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray()) + "." +
            encoder.encodeToString(claims.toByteArray()) + ".not-a-real-signature"
    }

    @Test
    fun `the account is the token's subject, kept with the process`() {
        account.note(token("""{"sub":"$USER","sid":"x","exp":1}"""))

        assertEquals(USER, account.userId)
        assertArrayEquals(USER.toByteArray(), kept.single())
        assertEquals(USER, CrashAccount.userIdOfSummary(kept.single()))
    }

    @Test
    fun `a dropped token, or one this cannot read, names no account`() {
        account.note(token("""{"sub":"$USER"}"""))
        listOf(null, "", "abc", "a.b.c", token("""{"sub":"B11000000"}"""), token("""{"sid":"x"}"""), token("[1]")).forEach {
            account.note(it)
            assertNull(it, account.userId)
            assertNull(it, kept.last())
        }
    }

    @Test
    fun `a summary that is no account names none`() {
        assertNull(CrashAccount.userIdOfSummary(null))
        assertNull(CrashAccount.userIdOfSummary(ByteArray(0)))
        assertNull(CrashAccount.userIdOfSummary("B11000000".toByteArray()))
    }

    @Test
    fun `a failure to keep it with the process still notes it`() {
        val failing = CrashAccount { error("no ActivityManager here") }

        failing.note(token("""{"sub":"$USER"}"""))

        assertEquals(USER, failing.userId)
    }

    private companion object {
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    }
}
