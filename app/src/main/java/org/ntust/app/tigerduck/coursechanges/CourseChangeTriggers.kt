package org.ntust.app.tigerduck.coursechanges

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the course changes are asked for, as the iPhone asks: at the app's start and every return to
 * the foreground (SceneActivation.becameActive), and whenever the list may have changed
 * (SceneActivation.followCourseChangeList), which asks only for a list the stored copy does not
 * answer. A pull to refresh on the class table and the end of onboarding ask too, from their own
 * screens.
 */
@Singleton
class CourseChangeTriggers internal constructor(
    /** Asks for the list as it stands ([CourseChangeStore.refresh]). */
    private val refresh: suspend (SignIn) -> Unit,
    /** Asks for a list the copy does not answer ([CourseChangeStore.listChanged]). */
    private val listChanged: suspend (SignIn) -> Unit,
    /** Each moment the list may have changed ([CourseChangeLists.changes]). */
    private val listChanges: Flow<Unit>,
) {
    @Inject constructor(store: CourseChangeStore, lists: CourseChangeLists) :
        this({ store.refresh(it) }, store::listChanged, lists.changes)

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
    }
}
