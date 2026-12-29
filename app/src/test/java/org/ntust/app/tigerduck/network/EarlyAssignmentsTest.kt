package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.MoodleAssignmentsCourse
import java.io.IOException

/** The last round's courses' assignments, asked for beside the enrolled courses (tigerduck-app#1319). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EarlyAssignmentsTest {

    /** Each request, its token with the courses it named. */
    private val asked = mutableListOf<Pair<String, List<Int>>>()
    private var answer: suspend (List<Int>) -> List<MoodleAssignmentsCourse> = { ids -> ids.map { MoodleAssignmentsCourse(it) } }
    private var clock = 0L

    private fun TestScope.early() = EarlyAssignments(backgroundScope, 60_000, { clock }) { token, ids ->
        asked += token to ids
        answer(ids)
    }

    @Test
    fun `the same courses as last time take one request, sent before the round asks`() = runTest {
        val early = early()
        early.start("t1") { listOf(1, 2) }
        runCurrent()
        assertEquals(listOf("t1" to listOf(1, 2)), asked)

        assertEquals(listOf(1, 2), early.of("t1", listOf(1, 2)).map { it.id })
        assertEquals(1, asked.size)
    }

    @Test
    fun `a new course is asked for after, and one that is gone is left out`() = runTest {
        val early = early()
        early.start("t1") { listOf(1, 2) }

        assertEquals(listOf(2, 3), early.of("t1", listOf(2, 3)).map { it.id })

        assertEquals(listOf("t1" to listOf(1, 2), "t1" to listOf(3)), asked)
    }

    @Test
    fun `an early request that failed leaves the round to ask for all, and its failure is the round's own`() = runTest {
        val early = early()
        answer = { throw MoodleWebserviceError.InvalidToken() }
        early.start("t1") { listOf(1, 2) }
        runCurrent()

        val failure = runCatching { early.of("t1", listOf(1, 2)) }.exceptionOrNull()

        assertTrue(failure is MoodleWebserviceError.InvalidToken)
        assertEquals(2, asked.size)
        // The round again, as with the token its renewal got.
        answer = { ids -> ids.map { MoodleAssignmentsCourse(it) } }
        assertEquals(listOf(1, 2), early.of("t2", listOf(1, 2)).map { it.id })
        assertEquals("t2" to listOf(1, 2), asked.last())
    }

    @Test
    fun `no token or no known course asks nothing early`() = runTest {
        val early = early()
        early.start(null) { listOf(1) }
        early.start("") { listOf(1) }
        early.start("t1") { emptyList() }
        runCurrent()
        assertTrue(asked.isEmpty())

        early.of("t1", listOf(1))
        assertEquals(listOf("t1" to listOf(1)), asked)
    }

    @Test
    fun `pages loading together ask once, and an answer serves one round`() = runTest {
        val early = early()
        early.start("t1") { listOf(1) }
        early.start("t1") { listOf(1) }
        runCurrent()
        assertEquals(1, asked.size)

        early.of("t1", listOf(1))
        early.of("t1", listOf(1))
        assertEquals("the second round asks for itself", 2, asked.size)
    }

    @Test
    fun `another token's answer, an old one and one a pull expired are not taken`() = runTest {
        answer = { ids -> ids.map { MoodleAssignmentsCourse(it) } }
        val early = early()
        early.start("t1") { listOf(1) }
        runCurrent()
        early.of("t2", listOf(1))
        assertEquals("t2", asked.last().first)

        clock = 60_000
        early.of("t1", listOf(1))
        assertEquals(3, asked.size)

        early.start("t1") { listOf(1) }
        runCurrent()
        early.expire()
        early.of("t1", listOf(1))
        assertEquals(5, asked.size)
    }

    @Test
    fun `a sign-out stops the request, and the round waiting on it asks for itself`() = runTest {
        val never = CompletableDeferred<Unit>()
        answer = { ids -> if (asked.size == 1) never.await(); ids.map { MoodleAssignmentsCourse(it) } }
        val early = early()
        early.start("t1") { listOf(1) }
        val round = async { early.of("t1", listOf(1)) }
        runCurrent()

        early.cancel()

        assertEquals(listOf(1), round.await().map { it.id })
        assertEquals(2, asked.size)
    }

    @Test
    fun `an early request the network dropped is no failure of the round`() = runTest {
        val early = early()
        answer = { ids -> if (asked.size == 1) throw IOException("dropped") else ids.map { MoodleAssignmentsCourse(it) } }
        early.start("t1") { listOf(1) }

        assertEquals(listOf(1), early.of("t1", listOf(1)).map { it.id })
    }
}
