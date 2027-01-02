package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * [StampedDocumentSyncer.sync]'s promise with calls that really overlap, on a thread each: once it
 * returns, a run for its sign-in that began after the call has read the store. Every call writes a
 * newer version first, which that run then has read, or a later one.
 *
 * With one sign-in a request lost to another's is made good by the other's run, which begins later
 * all the same. It is the account changing between two calls that loses one: the run is then the
 * last sign-in's, which does nothing. So each round some threads ask for the sign-in there is, as
 * another ends it, opens the next and asks for that. The window is a few instructions wide: the
 * syncer that read the waiting request and then cleared it failed this within milliseconds.
 */
class StampedDocumentSyncerOverlapTest {

    private object Nothing : StampedDocumentCodec<Unit> {
        override val namespace = "nothing"
        override fun read(root: JsonObject) = Unit
        override fun json(document: Unit) = JsonObject()
        override fun merged(local: Unit, server: Unit) = Unit
    }

    private val noServer = object : SettingsDocumentTransport {
        override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? = null
        override suspend fun write(document: JsonObject, baseRevision: Long?, isCurrent: () -> Boolean) = error("nothing to write")
    }

    private val version = AtomicInteger()

    private class Run(val signIn: SignIn, val version: Int)

    @Volatile
    private var lastRun: Run? = null

    /** What the run under way read, until it names its sign-in. */
    private var read = 0

    private val store = object : StampedDocumentStore<Unit> {
        override val hasUnsentChanges = false
        override fun toSend() { read = version.get() }
        override suspend fun adopt(synced: Unit, signIn: SignIn) = false
    }

    private val syncer = StampedDocumentSyncer(
        documents = { lastRun = Run(it, read); noServer }, codec = Nothing, store = { store },
        tigerSyncOn = { true }, scope = CoroutineScope(Dispatchers.Unconfined),
    )

    /** Calls for [signIn], and answers whether the call was covered; one whose sign-in has ended needs nothing. */
    private suspend fun isCovered(signIn: SignIn): Boolean {
        val written = version.incrementAndGet()
        syncer.sync(signIn)
        val run = lastRun
        return !signIn.isCurrent || run != null && run.signIn === signIn && run.version >= written
    }

    /** Has every thread at [turn] at once, round after round, until [MILLIS] are over or a turn says no; answers the rounds and whether none did. */
    private fun rounds(turn: suspend (thread: Int, round: Int) -> Boolean): Pair<Int, Boolean> {
        val arrived = AtomicInteger()
        val start = System.nanoTime()
        fun isPast(millis: Long) = System.nanoTime() - start > millis * 1_000_000
        val isKept = AtomicBoolean(true)
        // The first thread's to name, before it comes to the round after: one still on its way into the last takes its turn there.
        val lastRound = AtomicInteger(Int.MAX_VALUE)
        Executors.newFixedThreadPool(THREADS).asCoroutineDispatcher().use { threads ->
            runBlocking(threads) {
                List(THREADS) { me ->
                    async {
                        var round = 0
                        while (true) {
                            if (me == 0 && (isPast(MILLIS) || !isKept.get())) lastRound.set(round)
                            round++
                            arrived.incrementAndGet()
                            var spins = 0
                            while (arrived.get() < round * THREADS) {
                                if (++spins % 1_000 != 0) { Thread.onSpinWait(); continue }
                                ensureActive()
                                check(!isPast(MILLIS + 20_000)) { "a thread never came to round $round" }
                                Thread.yield()
                            }
                            if (round > lastRound.get()) break
                            if (!turn(me, round)) isKept.set(false)
                        }
                    }
                }.awaitAll()
            }
        }
        return lastRound.get() to isKept.get()
    }

    @Test
    fun `a call is covered by a run for its sign-in that began after it, however calls overlap a change of account`() {
        val series = SignInSeries()
        // This round's and the next one's, each written in the round before.
        val signIns = arrayOf(series.current, series.current)
        val (rounds, isKept) = rounds { thread, round ->
            val last = signIns[round % 2]
            if (thread == 0) {
                series.end()
                series.open()
                isCovered(series.current.also { signIns[(round + 1) % 2] = it })
            } else {
                // A little later each round, over the time the other takes.
                repeat(round * thread % 16) { Thread.onSpinWait() }
                isCovered(last)
            }
        }
        assertTrue("a call's run was lost in round $rounds", isKept)
    }

    private companion object {
        const val THREADS = 3
        const val MILLIS = 400L
    }
}
