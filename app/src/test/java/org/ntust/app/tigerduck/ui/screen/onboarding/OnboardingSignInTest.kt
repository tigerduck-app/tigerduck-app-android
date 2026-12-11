package org.ntust.app.tigerduck.ui.screen.onboarding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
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
 * moved on or the sign-in has ended without signing in. The move is owed to whichever page is
 * there when the account shows, so an activity made again meanwhile still moves on.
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

    private fun OnboardingSignIn.tap() = start(STUDENT, "made-up-password")

    /** The page's move on, as its effect makes it on the main thread: its pager scroll, over at once. */
    private fun OnboardingSignIn.pageMoves() = runBlocking { moveOn { moves++ } }

    /** Waits for every sign-in on the application's scope to end. */
    private fun signInsEnded() = runBlocking { withTimeout(10_000) { appJob.children.toList().joinAll() } }

    private fun await(what: CompletableDeferred<Unit>) = runBlocking { withTimeout(10_000) { what.await() } }

    @Test
    fun `the page moves on once the account shows, while the rest of the sign-in still runs`() {
        val signIn = pageSignIn()

        signIn.tap()
        await(shown)
        page.runAll()
        assertTrue("the move is owed", signIn.moveOwed.value)
        signIn.pageMoves()

        assertEquals("moved on", 1, moves)
        assertFalse("the rest still runs", restDone.isCompleted)
        assertFalse("the spinner stops as the page moves on", signIn.busy.value)
        assertFalse(signIn.moveOwed.value)

        rest.complete(Unit)
        signInsEnded()
        page.runAll()
        assertFalse("not owed again at the end", signIn.moveOwed.value)
        signIn.pageMoves()
        assertEquals("moved on once", 1, moves)
    }

    @Test
    fun `the spinner turns from the tap until the page has moved on`() {
        val signIn = pageSignIn()

        signIn.tap()
        assertTrue("on at the tap", signIn.busy.value)
        await(shown)
        assertTrue("on while the page has yet to hear", signIn.busy.value)
        page.runAll()
        assertTrue("on while the page has yet to move on", signIn.busy.value)
        assertEquals(0, moves)

        signIn.pageMoves()
        assertEquals(1, moves)
        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    @Test
    fun `the spinner turns until the page has finished moving on`() {
        val signIn = pageSignIn()
        // The pager's scroll to the next page, which Back must not cut short.
        val scrolling = CompletableDeferred<Unit>()

        signIn.tap()
        await(shown)
        page.runAll()
        runBlocking {
            val moving = launch(Dispatchers.Unconfined) { signIn.moveOn { scrolling.await() } }
            assertTrue("on while the page scrolls on", signIn.busy.value)
            scrolling.complete(Unit)
            moving.join()
        }
        assertFalse(signIn.busy.value)
        assertFalse(signIn.moveOwed.value)
        rest.complete(Unit)
    }

    /**
     * Nothing of the page that tapped is kept for the answer, so a page made after it, as when a
     * dark-mode switch makes the activity again, moves on; OwedMoveOnTest composes the pages.
     */
    @Test
    fun `the move is owed to whichever page there is once the account shows, not the one that tapped`() {
        val signIn = pageSignIn()

        signIn.tap()
        // The first page goes; nothing of it is kept for the answer.
        await(shown)
        page.runAll()

        assertTrue("on until the new page has moved on", signIn.busy.value)
        assertTrue(signIn.moveOwed.value)
        signIn.pageMoves()
        assertEquals(1, moves)
        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    /** As above, made again while its scroll to the next page is under way. */
    @Test
    fun `a page that goes before it has moved on leaves the move to the page made after it`() {
        val signIn = pageSignIn()

        signIn.tap()
        await(shown)
        page.runAll()
        runBlocking {
            // The first page's effect, cancelled with its composition mid-scroll.
            val moving = launch(Dispatchers.Unconfined) { signIn.moveOn { awaitCancellation() } }
            moving.cancelAndJoin()
        }

        assertTrue("still owed", signIn.moveOwed.value)
        assertTrue("still on", signIn.busy.value)
        signIn.pageMoves()
        assertEquals(1, moves)
        assertFalse(signIn.busy.value)
        rest.complete(Unit)
    }

    /** Another scroll cuts the page's short while the page is still there: the spinner still stops. */
    @Test
    fun `a move cut short with the page still there still stops the spinner`() {
        val signIn = pageSignIn()

        signIn.tap()
        await(shown)
        page.runAll()
        runBlocking {
            try {
                signIn.moveOn { throw CancellationException("another scroll took over") }
            } catch (_: CancellationException) {
            }
        }

        assertFalse(signIn.busy.value)
        assertFalse(signIn.moveOwed.value)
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

        assertFalse(signIn.moveOwed.value)
        signIn.pageMoves()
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
        signIn.pageMoves()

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
