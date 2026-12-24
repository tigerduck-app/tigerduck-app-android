package org.ntust.app.tigerduck.evaluation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the course evaluation list is read for the red dot by itself, as the iPhone reads it after its
 * scene's refresh: at the app's start and every return to the foreground, once the app has had
 * [SETTLE_MS] to sign in and fetch what it shows first, unless it went to the background meanwhile.
 * [EvaluationReminder.check] decides whether one is due. Home's pull asks too
 * ([org.ntust.app.tigerduck.ui.screen.home.HomeBackendSync.refreshOnPull]). A refusal of the stored
 * password, whichever page asked for the sign-in, ends the dot read before it
 * ([EvaluationMemory.forgetPending]).
 */
@Singleton
class EvaluationTriggers internal constructor(
    /** When the school last called the stored password wrong, at each change of it; null while it has not. */
    private val passwordRefusals: Flow<Long?> = emptyFlow(),
    private val passwordRefused: (atMs: Long?, SignIn) -> Unit = { _, _ -> },
    private val check: (SignIn) -> Unit,
) {
    @Inject constructor(reminder: EvaluationReminder, memory: EvaluationMemory, latch: StoredPasswordLatch) : this(
        passwordRefusals = latch.changes.map { latch.lastRefusedAtMs },
        passwordRefused = memory::forgetPending,
        check = { reminder.check(it, manual = false) },
    )

    private var pending: Job? = null

    /** Starts the trigger on [scope] for the life of the process, from the main thread as the app starts. */
    fun start(scope: CoroutineScope, currentSignIn: () -> SignIn) = start(scope, currentSignIn, ProcessLifecycleOwner.get().lifecycle)

    internal fun start(scope: CoroutineScope, currentSignIn: () -> SignIn, lifecycle: Lifecycle) {
        scope.launch { passwordRefusals.distinctUntilChanged().collect { passwordRefused(it, currentSignIn()) } }
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    pending?.cancel()
                    pending = scope.launch {
                        delay(SETTLE_MS)
                        check(currentSignIn())
                    }
                }
                Lifecycle.Event.ON_STOP -> pending?.cancel()
                else -> Unit
            }
        })
    }

    companion object {
        const val SETTLE_MS = 10_000L
    }
}
