package org.ntust.app.tigerduck.penpal

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicy

/**
 * When the pen pals are read, as the iPhone reads them (SceneActivation, AppEnvironment and
 * SchoolRefresh.penPals): at the start and each return to the foreground, at each backend sign-in,
 * and as TigerSync turns on; and the class tables drawn again as the device's own sync starts or
 * stops pausing them.
 */
class PenPalTriggersTest {

    // Failures reach no test runner's handler: a read that fails is logged and the triggers go on.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
    private val signIn = SignInSeries().current
    private val reads = mutableListOf<SignIn>()
    private var tigerSync = true
    private val switches = MutableStateFlow(policy())
    private val backendSignIns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val demoChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var redraws = 0
    private var holdsFeed = false
    private val feedRefreshes = mutableListOf<SignIn>()
    private val gate = PenPalGate({ policy() }, { it.isDemo })

    private var failing = false

    private val triggers = PenPalTriggers(
        refresh = {
            reads += it
            if (failing) throw IllegalStateException("the club stores could not be read")
        },
        holdsClubFeed = { holdsFeed },
        refreshClubFeed = { feedRefreshes += it },
        policies = switches,
        backendSignIns = backendSignIns,
        demoChanges = demoChanges,
        gate = gate,
        redraw = { redraws++ },
        scope = scope,
    )

    private val app = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun policy() = SyncPolicy(cloudSync = tigerSync, flavorSyncs = true, switchedOn = setOf(SyncCategory.COURSES), held = emptySet())

    /** A write to the switches' preferences: a new reading, whether it changed or not. */
    private fun switchesWritten() {
        switches.value = policy()
    }

    private fun started() = triggers.start(scope, { signIn }, app.registry)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `the start and each return to the foreground read the pen pals once`() {
        app.registry.currentState = Lifecycle.State.CREATED
        started()
        assertEquals(0, reads.size)

        app.registry.currentState = Lifecycle.State.STARTED
        app.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(listOf(signIn), reads)

        app.registry.currentState = Lifecycle.State.CREATED
        app.registry.currentState = Lifecycle.State.STARTED
        assertEquals(2, reads.size)
    }

    @Test
    fun `TigerSync turned on reads them once, and nothing reads them while it stays off`() {
        tigerSync = false
        switchesWritten()
        started()

        switchesWritten()
        assertEquals(0, reads.size)

        tigerSync = true
        switchesWritten()
        switchesWritten()
        assertEquals(listOf(signIn), reads)
    }

    @Test
    fun `TigerSync on at the start is no turn on`() {
        started()
        switchesWritten()

        assertEquals(0, reads.size)
    }

    @Test
    fun `each backend sign-in reads them`() {
        started()

        backendSignIns.tryEmit(Unit)

        assertEquals(listOf(signIn), reads)
    }

    @Test
    fun `the class tables are drawn again as the device's own sync starts and stops pausing the pen pals`() {
        started()
        val atStart = redraws

        tigerSync = false
        switchesWritten()
        assertTrue(gate.ownSyncPausesPenPals.value)
        assertEquals(atStart + 1, redraws)

        switchesWritten()
        assertEquals("no change, no redraw", atStart + 1, redraws)
        tigerSync = true
        demoChanges.tryEmit(Unit)
        assertEquals(atStart + 2, redraws)
    }

    @Test
    fun `a read starts the club feed when the account held none before it`() = runBlocking {
        triggers.read(signIn)
        assertEquals(listOf(signIn), feedRefreshes)

        holdsFeed = true
        triggers.read(signIn)

        assertEquals("the feed held already is the start's to fetch", 1, feedRefreshes.size)
        assertEquals(2, reads.size)
    }

    @Test
    fun `a read that fails ends no trigger`() {
        started()
        failing = true
        backendSignIns.tryEmit(Unit)
        tigerSync = false
        switchesWritten()
        tigerSync = true
        switchesWritten()

        failing = false
        backendSignIns.tryEmit(Unit)
        tigerSync = false
        switchesWritten()
        tigerSync = true
        switchesWritten()

        assertEquals(4, reads.size)
    }
}
