package org.ntust.app.tigerduck.auth

import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.network.isTransientFailure

/**
 * An automatic sign-in failed after it posted the stored school password: its [cause] is what
 * failed. Final for the retries of every caller that gets it, the ones that joined the sign-in
 * included (#882), whatever [cause] is: the school may count a post whose answer was lost as a
 * refusal toward the account's lockout, and a resend as another.
 *
 * Only a failure that would otherwise be asked again is wrapped ([sentPassword]): the school's own
 * answer, a refused password say, is final already and stays the type its callers read.
 */
class PasswordSentFailure(override val cause: Exception) : Exception(cause.message, cause)

/** [error], a failure after the stored password went out, as the sign-in throws it; see [PasswordSentFailure]. */
internal fun sentPassword(error: Exception): Exception =
    if (error is PasswordSentFailure || !isTransientFailure(error)) error else PasswordSentFailure(error)

/** [block], whose failures once [posted] says the password went out are [sentPassword]'s. */
internal suspend fun <T> failingAfterPost(posted: () -> Boolean, block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw if (posted()) sentPassword(e) else e
}
