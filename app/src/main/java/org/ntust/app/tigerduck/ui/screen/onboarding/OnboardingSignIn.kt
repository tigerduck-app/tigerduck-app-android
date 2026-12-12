package org.ntust.app.tigerduck.ui.screen.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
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
 * The move on is owed ([moveOwed]) rather than handed to the page that tapped: an activity made
 * again while the sign-in runs, as a dark-mode switch does, has a page of its own by the time the
 * account shows, and that page moves on ([moveOn]).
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

    private val _moveOwed = MutableStateFlow(false)

    /** On once the account shows as signed in, at most once a sign-in, until the page has moved on. */
    val moveOwed: StateFlow<Boolean> = _moveOwed.asStateFlow()

    /** The sign-in still owed its answer; only the main thread reads or writes it, and [busy]. */
    private var waitingOn: Any? = null

    /**
     * Called on the main thread. Signs in as [studentId]; once the account shows as signed in, a
     * move on is owed to the page ([moveOwed]), and [busy] stays on until it is made. Never when it
     * does not sign in.
     */
    fun start(studentId: String, password: String) {
        if (_busy.value) return
        val attempt = Any()
        waitingOn = attempt
        _busy.value = true

        // The page's answer, on its thread, the first time only: moved on, or not.
        fun answer(signedIn: Boolean) {
            pageScope.launch {
                if (waitingOn !== attempt) return@launch
                waitingOn = null
                if (signedIn) _moveOwed.value = true else _busy.value = false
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

    /**
     * Called by the page, on its main thread, while [moveOwed]: moves it on with [scroll], its pager
     * scroll to the next page, then ends the move and [busy]. A page that goes before its scroll is
     * over, its effect cancelled, leaves the move owed to the page made after it. A scroll cut short
     * while the page is still there, by another, ends the move all the same, so the spinner never
     * stays on. Nothing while no move is owed.
     */
    suspend fun moveOn(scroll: suspend () -> Unit) {
        if (!_moveOwed.value) return
        var pageGone = false
        try {
            scroll()
        } catch (e: CancellationException) {
            pageGone = !currentCoroutineContext().isActive
            throw e
        } finally {
            if (!pageGone) {
                _moveOwed.value = false
                _busy.value = false
            }
        }
    }
}

/**
 * The page's side of [OnboardingSignIn.moveOwed]: while a move is owed, [startMove] starts the page's
 * scroll to the next page, and the move ([OnboardingSignIn.moveOn]) lasts until that is over. Every
 * page composes it, so one made again since the tap, as a dark-mode switch makes it, moves on.
 */
@Composable
internal fun OwedMoveOn(moveOwed: Boolean, moveOn: suspend (suspend () -> Unit) -> Unit, startMove: () -> Job) {
    LaunchedEffect(moveOwed) {
        if (moveOwed) moveOn { startMove().join() }
    }
}
