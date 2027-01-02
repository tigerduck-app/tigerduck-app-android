package org.ntust.app.tigerduck.shared

/**
 * The library's token as it can be used now. The library can end one before the expiry it came with,
 * as when its sessions are reset: [withToken] then signs in once for another, where the stored expiry
 * alone would leave the page without a code until it passed.
 */
internal class LibraryTokens(private val credentials: LibraryCredentialStore, private val clock: () -> Long) {
    /** A token of [username]'s, as it stood [at] that time. */
    private class Mark(val username: String, val token: String, val at: Long)

    /** The stored token once the library refused it, until a sign-in brings another. Guarded by this. */
    private var refused: Mark? = null

    /** The last token a sign-in brought, until the library takes it. Guarded by this. */
    private var unproven: Mark? = null

    private val Mark?.ofAccount: Mark? get() = takeIf { sameStudentId(it?.username, credentials.libraryUsername) }

    /** The stored token, unless it ran out or the library refused it. */
    val live: String?
        get() = synchronized(this) {
            credentials.libraryToken?.takeIf { credentials.isLibraryTokenValid && it != refused.ofAccount?.token }
        }

    /** A sign-in of [username] brought [token], which is stored. */
    fun issued(username: String, token: String) = synchronized(this) {
        refused = null
        unproven = Mark(username, token, clock())
    }

    /**
     * Runs [request] with [ensure]'s token, and once more with a new one where the library refuses
     * that token and [canSignIn]. A sign-in does not help while the library refuses what it brings:
     * none within [LibraryService.SIGN_IN_PAUSE_MS] of one whose token the library has not taken.
     */
    suspend fun <T> withToken(canSignIn: () -> Boolean, ensure: suspend () -> String, request: suspend (String) -> T): T {
        val username = credentials.libraryUsername
        val token = ensure()
        try {
            return request(token).also { taken(token) }
        } catch (e: LibraryServiceError.QRGenerationFailed) {
            if (!e.tokenRefused || !sameStudentId(username, credentials.libraryUsername) || !replaces(token, canSignIn)) throw e
        }
        val other = ensure()
        return request(other).also { taken(other) }
    }

    private fun taken(token: String) = synchronized(this) { if (unproven?.token == token) unproven = null }

    /** Whether there is, or a sign-in may bring, a token in place of [token], which the library refused. */
    private fun replaces(token: String, canSignIn: () -> Boolean): Boolean = synchronized(this) {
        // Refused late: another was stored meanwhile, and this says nothing of that one.
        if (credentials.libraryToken != token) return true
        if (!canSignIn() || !LibraryService.signInIsDue(unproven.ofAccount?.at, clock())) return false
        refused = Mark(credentials.libraryUsername ?: return false, token, clock())
        true
    }

    companion object {
        /**
         * Whether an answer to a code request refuses its token. Which one an ended token gets is
         * unchecked, so any [error] counts; a server error or a 429 says nothing of the token.
         */
        fun refusedBy(status: Int, error: Boolean): Boolean =
            status == 401 || status == 403 || (error && status < 500 && status != 429)
    }
}
