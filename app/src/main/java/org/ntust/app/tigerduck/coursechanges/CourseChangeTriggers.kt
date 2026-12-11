package org.ntust.app.tigerduck.coursechanges

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.follow
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the course changes are asked for, as the iPhone asks: at the app's start and every return to
 * the foreground (SceneActivation.becameActive), at each school sign-in and backend session gained
 * (backendSignedIn), and whenever the list may have changed (followCourseChangeList), which asks
 * only for a list the stored copy does not answer. A pull to refresh on the class table and the end
 * of onboarding ask too, from their own screens.
 */
@Singleton
class CourseChangeTriggers internal constructor(
    /** Asks for the list as it stands ([CourseChangeStore.refresh]). */
    private val refresh: suspend (SignIn) -> Unit,
    /** Asks for a list the copy does not answer ([CourseChangeStore.listChanged]). */
    private val listChanged: suspend (SignIn) -> Unit,
    /** Each moment the list may have changed ([CourseChangeLists.changes]). */
    private val listChanges: Flow<Unit>,
    /** Whether the school account is signed in, then each change ([AccountSession.changes]). */
    private val schoolSignedIn: Flow<Boolean>,
    /** Each backend session gained where there was none ([AuthService.backendSignIns]). */
    private val sessionsGained: Flow<Unit>,
) {
    @Inject constructor(
        store: CourseChangeStore,
        lists: CourseChangeLists,
        sessions: AccountSessions,
        auth: AuthService,
    ) : this({ store.refresh(it) }, store::listChanged, lists.changes, sessions.school.changes, auth.backendSignIns)

    /**
     * Starts every trigger on [scope] for the life of the process, each for [currentSignIn] as it
     * fires. Called once, from the main thread, as the app starts.
     */
    fun start(scope: CoroutineScope, currentSignIn: () -> SignIn) =
        start(scope, currentSignIn, ProcessLifecycleOwner.get().lifecycle)

    internal fun start(scope: CoroutineScope, currentSignIn: () -> SignIn, lifecycle: Lifecycle) {
        // Each on its own, so a newer list's request drops an older one's rather than wait behind
        // it, and none is cancelled by a trip to the background.
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) scope.launch { refresh(currentSignIn()) }
        })
        scope.launch { listChanges.collect { scope.launch { listChanged(currentSignIn()) } } }
        // A sign-in can make a class table count that no list change shows, as one imported while
        // signed out: asked then, as iOS asks at each backend sign-in. The state at the start is the
        // start's own ask.
        scope.follow(schoolSignedIn.drop(1)) { signedIn -> if (signedIn) scope.launch { refresh(currentSignIn()) } }
        // An ask that found no session, offline say, is asked again once one is gained.
        scope.launch { sessionsGained.collect { scope.launch { refresh(currentSignIn()) } } }
    }
}
