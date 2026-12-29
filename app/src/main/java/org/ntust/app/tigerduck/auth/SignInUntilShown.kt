package org.ntust.app.tigerduck.auth

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.util.logSummary
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Runs a typed sign-in whose caller waits only until the account shows as signed in, which is once
 * the school took the password, as on the iPhone (tigerduck-app#1320). The rest, the Moodle token,
 * the backend login and the registration, goes on in [scope], whatever becomes of the caller: what
 * needs it meanwhile joins it, a Moodle call at the token's lock and a backend one at the sign-in
 * under way ([AuthTokenManager.signInInteractively]).
 *
 * Called under one lock, one sign-in at a time.
 */
internal class SignInUntilShown(private val scope: CoroutineScope) {

    /** The last sign-in, its rest included. */
    private var last: Job? = null

    /**
     * What [signIn] says, or true as soon as it calls the `shown` it is handed. It runs on the
     * caller's dispatcher. A caller cancelled before that cancels it; one it fails before that
     * gets its failure.
     *
     * A sign-in whose rest is still under way is stopped first: that rest may post the password
     * typed then, once the new sign-in empties the session it goes on.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run(signIn: suspend (shown: () -> Unit) -> Boolean): Boolean {
        last?.cancelAndJoin()
        // A Result, as a failure thrown through a deferred may come out as a copy without its reason.
        val answer = CompletableDeferred<Result<Boolean>>()
        val job = scope.launch(currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext) {
            val outcome = runCatching { signIn { answer.complete(Result.success(true)) } }
            val untold = answer.complete(outcome)
            val failure = outcome.exceptionOrNull() ?: return@launch
            if (failure is CancellationException) throw failure
            if (!untold) Log.w("AuthService", "after the sign-in showed: ${failure.logSummary()}")
        }
        // A scope that has ended runs nothing, and must not leave the caller waiting.
        job.invokeOnCompletion { answer.complete(Result.failure(it ?: CancellationException("the sign-in never ran"))) }
        last = job
        try {
            return answer.await().getOrThrow()
        } catch (e: CancellationException) {
            if (answer.isCompleted && answer.getCompleted().isSuccess) throw e
            withContext(NonCancellable) { job.cancelAndJoin() }
            throw e
        }
    }
}
