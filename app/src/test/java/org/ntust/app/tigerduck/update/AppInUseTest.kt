package org.ntust.app.tigerduck.update

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.ntust.app.tigerduck.mail.MainDispatcherRule

/** What asks at each return to the app asks nothing while an update is required, and once it no longer is. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppInUseTest {
    @get:Rule val main = MainDispatcherRule()

    private val phone = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private val stopped = MutableStateFlow(false)
    private var starts = 0

    @Test
    fun `returns are the app's own while nothing is required`() = runTest(UnconfinedTestDispatcher()) {
        follow(AppInUse(phone.lifecycle, stopped, backgroundScope))
        phone.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(1, starts)
        phone.registry.currentState = Lifecycle.State.CREATED
        phone.registry.currentState = Lifecycle.State.STARTED
        assertEquals(2, starts)
    }

    @Test
    fun `a required update holds them back, and its end while the app is in front is one`() = runTest(UnconfinedTestDispatcher()) {
        stopped.value = true
        follow(AppInUse(phone.lifecycle, stopped, backgroundScope))
        phone.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(0, starts)

        stopped.value = false
        assertEquals(1, starts)
        stopped.value = true
        phone.registry.currentState = Lifecycle.State.CREATED
        stopped.value = false
        assertEquals("not while the app is away", 1, starts)
        phone.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(2, starts)
    }

    private fun follow(use: AppInUse) = use.lifecycle.addObserver(
        LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) starts++ },
    )
}
