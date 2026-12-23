package org.ntust.app.tigerduck.wear

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A watch that asks again gets every item, the library sign-out it missed included. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnswerSyncRequestTest {

    @Test
    fun `an item that fails or is slow holds back none of the others`() = runTest {
        // As the app's scope: supervised, a failure logged.
        val failures = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> failures += e },
        )
        val sent = mutableListOf<String>()

        scope.answerSyncRequest(
            { throw IllegalStateException("the schedule could not be read") },
            { CompletableDeferred<Unit>().await() },
            { sent += "library credentials" },
        )
        runCurrent()

        assertEquals(listOf("library credentials"), sent)
        assertEquals(1, failures.size)
        scope.cancel()
        runCurrent()
    }
}
