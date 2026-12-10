package org.ntust.app.tigerduck.ui.screen.onboarding

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

/**
 * The first-run sign-in page's sign-in: the page moves on the moment the account shows as signed
 * in, while the Moodle token and the backend login still run, on the application's scope, off
 * the main thread, after the page is gone. Its spinner turns from the tap until the page has
 * moved on or the sign-in has ended without signing in.
 */
class OnboardingSignInTest {

    /** The page's main thread: runs what it was handed only when the test lets it. */
    private val page = QueuedDispatcher()
    private val pageScope = CoroutineScope(SupervisorJob() + page)

    /** The application's scope, on a thread of its own, as the app's runs on Dispatchers.Default. */
    private val appThread = Executors.newSingleThreadExecutor { Thread(it, APP_THREAD) }
    private val appJob = SupervisorJob()
    private val appScope = CoroutineScope(appJob + appThread.asCoroutineDispatcher())

    @After
    fun tearDown() {
        appScope.cancel()
        appThread.shutdownNow()
    }

    /** Whether the school takes the password. */
    private var accepts = true

    /** Told once the account shows: the page's [OnboardingSignIn] callback. */
    private val shown = CompletableDeferred<Unit>()

    /** The rest of the sign-in, the Moodle token and the backend login, held until completed. */
    private val rest = CompletableDeferred<Unit>()
    private val restDone = CompletableDeferred<Unit>()

    /** The threads the sign-in ran on. */
    private val signInThreads = CopyOnWriteArrayList<String>()

    /** As AuthService.login: the school, the account shown and told, then the rest. */
    private val signIns = CopyOnWriteArrayList<String>()

    private fun pageSignIn() = OnboardingSignIn(appScope, pageScope) { studentId, _, onSignedIn ->
        signIns += studentId
        // Less the coroutine's name, which the debug mode adds.
        signInThreads += Thread.currentThread().name.substringBefore(" @")
        if (!accepts) return@OnboardingSignIn false
        onSignedIn()
        shown.complete(Unit)
        rest.await()
        restDone.complete(Unit)
        true
    }

    private var moves = 0

    /** The page's move to the next page: its pager scroll, already over unless a test holds it. */
    private var move: Job = Job().apply { complete() }

    private fun OnboardingSignIn.tap() = start(STUDENT, "made-up-password") {
        moves++
        move
    }

    /** Waits for every sign-in on the application's scope to end. */
    private fun signInsEnded() = runBlocking { withTimeout(10_000) { appJob.children.toList().joinAll() } }

    private fun await(what: CompletableDeferred<Unit>) = runBlocking { withTimeout(10_000) { what.await() } }

    @Test
    fun `the page moves on once the account shows, while the rest of the sign-in still runs`() {
        val signIn = pageSignIn()

        signIn.tap()
        await(shown)
        page.runAll()

        assertEquals("moved on", 1, moves)
        assertFalse("the rest still runs", restDone.isCompleted)
        assertFalse("the spinner stops as the page moves on", signIn.busy.value)

        rest.complete(Unit)
        signInsEnded()
        page.runAll()
        assertEquals("moved on once, not again at the end", 1, moves)
    }

    @Test
    fun `the spinner turns from the tap until the page has moved on`() {
        val signIn = pageSignIn()

        signIn.tap()
        assertTrue("on at the tap", signIn.busy.value)
        await(shown)
        assertTrue("on while the page has yet to move on", signIn.busy.value)
        assertEquals(0, moves)

        page.runAll()
        assertEquals(1, moves)
        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    @Test
    fun `the spinner turns until the page has finished moving on`() {
        val signIn = pageSignIn()
        // The pager's scroll to the next page, which Back must not cut short.
        val scrolling = Job()
        move = scrolling

        signIn.tap()
        await(shown)
        page.runAll()
        assertEquals(1, moves)
        assertTrue("on while the page scrolls on", signIn.busy.value)

        scrolling.complete()
        page.runAll()
        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    @Test
    fun `a move the page never finishes still stops the spinner`() {
        val signIn = pageSignIn()
        // The scroll's scope goes with the page, as when the activity is made again.
        val scrolling = Job()
        move = scrolling

        signIn.tap()
        await(shown)
        page.runAll()
        scrolling.cancel()
        page.runAll()

        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    @Test
    fun `a refused sign-in never moves the page on, and the spinner stops once it has ended`() {
        accepts = false
        val signIn = pageSignIn()

        signIn.tap()
        signInsEnded()
        assertTrue("on until the page hears", signIn.busy.value)
        page.runAll()

        assertEquals(0, moves)
        assertFalse(signIn.busy.value)
    }

    @Test
    fun `the sign-in runs on the application's scope, off the page's thread`() {
        val signIn = pageSignIn()

        signIn.tap()
        await(shown)

        assertEquals(listOf(APP_THREAD), signInThreads)
        rest.complete(Unit)
    }

    @Test
    fun `the rest of the sign-in goes on after the page is gone`() {
        val signIn = pageSignIn()
        signIn.tap()
        await(shown)
        page.runAll()

        // The user finishes the wizard before the backend login is back: the page's scope ends.
        pageScope.cancel()
        rest.complete(Unit)

        await(restDone)
        signInsEnded()
    }

    @Test
    fun `a second tap while the sign-in runs starts no second one`() {
        val signIn = pageSignIn()

        signIn.tap()
        signIn.tap()
        await(shown)

        assertEquals(listOf(STUDENT), signIns)
        rest.complete(Unit)
    }

    private companion object {
        const val STUDENT = "B00000000"
        const val APP_THREAD = "app-scope"
    }
}

/** A main thread of the test's own: what it is handed waits until [runAll]. Safe from any thread. */
private class QueuedDispatcher : CoroutineDispatcher() {
    private val queued = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued.add(block)
    }

    fun runAll() {
        while (true) (queued.poll() ?: return).run()
    }
}
