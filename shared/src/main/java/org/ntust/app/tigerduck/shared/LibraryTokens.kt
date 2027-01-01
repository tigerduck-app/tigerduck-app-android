package org.ntust.app.tigerduck.shared

/**
 * The library's token as it can be used now. The library can end one before the expiry it came with,
 * as when its sessions are reset: [withToken] then signs in once for another, where the stored expiry
 * alone would leave the page without a code until it passed.
 */
internal class LibraryTokens(private val credentials: LibraryCredentialStore, private val clock: () -> Long) {
    /** The token the library refused, until a sign-in brings another. */
    @Volatile private var refused: String? = null

    /** When the library last refused a token just issued: a sign-in does not help, so the next waits. */
    @Volatile private var newOneRefusedAt: Long? = null

    /** The stored token, unless it ran out or the library refused it. */
    val live: String? get() = credentials.libraryToken?.takeIf { credentials.isLibraryTokenValid && it != refused }

    /**
     * Runs [request] with [ensure]'s token, and once more with a new one where the library refuses
     * that token and [canSignIn]. Not again within [LibraryService.SIGN_IN_PAUSE_MS] of a new one refused.
     */
    suspend fun <T> withToken(canSignIn: () -> Boolean, ensure: suspend () -> String, request: suspend (String) -> T): T {
        val token = ensure()
        try {
            return request(token)
        } catch (e: LibraryServiceError.QRGenerationFailed) {
            if (!e.tokenRefused || !canSignIn() || !LibraryService.signInIsDue(newOneRefusedAt, clock())) throw e
        }
        refused = token
        val renewed = ensure()
        refused = null
        try {
            return request(renewed)
        } catch (e: LibraryServiceError.QRGenerationFailed) {
            if (e.tokenRefused) newOneRefusedAt = clock()
            throw e
        }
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
