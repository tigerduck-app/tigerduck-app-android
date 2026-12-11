package org.ntust.app.tigerduck.coursechanges

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries

/**
 * When the course changes are asked for (iOS SceneActivation): at the start and each return to the
 * foreground, for the sign-in as it is then, and at each moment the list may have changed, which
 * asks only for a list the copy does not answer.
 */
class CourseChangeTriggersTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val series = SignInSeries()
    private val refreshed = mutableListOf<SignIn>()
    private val listChanged = mutableListOf<SignIn>()
    private val listChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val signedIn = MutableStateFlow(true)
    private val sessionsGained = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    private val app = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val triggers = CourseChangeTriggers({ refreshed += it }, { listChanged += it }, listChanges, signedIn, sessionsGained)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `the start and every return to the foreground ask for the list as it stands, for the sign-in then`() {
        triggers.start(scope, { series.current }, app.registry)
        app.registry.currentState = Lifecycle.State.CREATED
        assertEquals(emptyList<SignIn>(), refreshed)

        app.registry.currentState = Lifecycle.State.STARTED
        app.registry.currentState = Lifecycle.State.RESUMED
        val first = series.current
        series.end()
        series.open()
        app.registry.currentState = Lifecycle.State.CREATED
        app.registry.currentState = Lifecycle.State.STARTED

        assertEquals(listOf(first, series.current), refreshed)
        assertEquals(emptyList<SignIn>(), listChanged)
    }

    /** iOS SceneActivation.backendSignedIn: a sign-in can make a class table count that no list change shows. */
    @Test
    fun `each school sign-in asks, for the sign-in it opened, and the state held at the start does not`() {
        triggers.start(scope, { series.current }, app.registry)
        assertEquals("signed in from the start: the start's own ask is enough", emptyList<SignIn>(), refreshed)

        signedIn.value = false
        series.end()
        series.open()
        signedIn.value = true

        assertEquals(listOf(series.current), refreshed)
    }

    /** iOS SceneActivation.backendSignedIn: an ask that found no session, offline say, is asked again once there is one. */
    @Test
    fun `each backend session gained asks again`() {
        triggers.start(scope, { series.current }, app.registry)

        sessionsGained.tryEmit(Unit)

        assertEquals(listOf(series.current), refreshed)
    }

    @Test
    fun `each moment the list may have changed asks whether the copy answers it`() {
        triggers.start(scope, { series.current }, app.registry)

        listChanges.tryEmit(Unit)
        listChanges.tryEmit(Unit)

        assertEquals(listOf(series.current, series.current), listChanged)
        assertEquals(emptyList<SignIn>(), refreshed)
    }
}
