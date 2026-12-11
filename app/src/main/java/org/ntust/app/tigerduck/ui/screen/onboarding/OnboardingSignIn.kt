package org.ntust.app.tigerduck.ui.screen.onboarding

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The first-run sign-in page's sign-in, [login] being AuthService.login. The page moves on the
 * moment the account shows as signed in, which is once the school has taken the password: the
 * fresh Moodle token and the backend login that follow, about 4 s of a 7.75 s sign-in, never
 * change whether it signed in, so the page waits for neither.
 *
 * The sign-in runs on [appScope], the application's scope. That is off the main thread, so its
 * blocking steps never freeze the spinner: the bundled demo file read before anything is sent,
 * the encrypted credential reads and writes, the disk writes. And it outlives the page, so a
 * user who finishes the wizard before the backend login is back does not cut it off.
 *
 * [busy], the page's spinner and locks, is on from the tap until the page has moved on, its
 * scroll to the next page over, or until the sign-in ends without signing in, by when its error
 * is up. It goes off on [pageScope], the page's main thread, so the form and its spinner stay
 * until then even though the account already shows as signed in, and Back cannot cut the scroll
 * short.
 */
internal class OnboardingSignIn(
    private val appScope: CoroutineScope,
    private val pageScope: CoroutineScope,
    private val login: suspend (studentId: String, password: String, onSignedIn: () -> Unit) -> Boolean,
) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** The sign-in still owed its answer; only the main thread reads or writes it, and [busy]. */
    private var waitingOn: Any? = null

    /**
     * Called on the main thread. Signs in as [studentId], and calls [onSignedIn] there once the
     * account shows as signed in, at most once; never when it does not sign in. [onSignedIn]
     * starts the page's move on and hands it back, and [busy] stays on until it is over.
     */
    fun start(studentId: String, password: String, onSignedIn: () -> Job) {
        if (_busy.value) return
        val attempt = Any()
        waitingOn = attempt
        _busy.value = true

        // The page's answer, on its thread, the first time only: moved on, or not.
        fun answer(signedIn: Boolean) {
            pageScope.launch {
                if (waitingOn !== attempt) return@launch
                waitingOn = null
                try {
                    if (signedIn) onSignedIn().join()
                } finally {
                    _busy.value = false
                }
            }
        }
        appScope.launch {
            try {
                val _ = login(studentId, password) { answer(signedIn = true) }
            } finally {
                answer(signedIn = false)
            }
        }
    }
}
