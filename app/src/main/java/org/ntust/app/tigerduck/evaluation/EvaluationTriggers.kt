package org.ntust.app.tigerduck.evaluation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the course evaluation list is read for the red dot by itself, as the iPhone reads it after its
 * scene's refresh: at the app's start and every return to the foreground, once the app has had
 * [SETTLE_MS] to sign in and fetch what it shows first, unless it went to the background meanwhile.
 * [EvaluationReminder.check] decides whether one is due. Home's pull asks too
 * ([org.ntust.app.tigerduck.ui.screen.home.HomeBackendSync.refreshOnPull]).
 */
@Singleton
class EvaluationTriggers internal constructor(private val check: (SignIn) -> Unit) {
    @Inject constructor(reminder: EvaluationReminder) : this({ reminder.check(it, manual = false) })

    private var pending: Job? = null

    /** Starts the trigger on [scope] for the life of the process, from the main thread as the app starts. */
    fun start(scope: CoroutineScope, currentSignIn: () -> SignIn) = start(scope, currentSignIn, ProcessLifecycleOwner.get().lifecycle)

    internal fun start(scope: CoroutineScope, currentSignIn: () -> SignIn, lifecycle: Lifecycle) {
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
