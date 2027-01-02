package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.SyncOutcome
import org.ntust.app.tigerduck.util.testSignIn
import java.time.Instant
import kotlin.coroutines.CoroutineContext

/**
 * The one-run-at-a-time syncer every stamped settings document runs on, over a document of its
 * own here, as iOS's StampedDocumentSyncer. The club document's runs are ClubSubscriptionsSyncTest's.
 */
class StampedDocumentSyncerTest {

    /** Named notes, each stamped: `{"notes": {"a": {"text": "…", "at": "…"}}}`. */
    private data class Notes(val notes: Map<String, Stamped<String>> = emptyMap()) {
        fun with(key: String, text: String, minute: Int) = Notes(notes + (key to Stamped(text, at(minute))))
    }

    private object NotesCodec : StampedDocumentCodec<Notes> {
        override val namespace = "notes"

        override fun read(root: JsonObject): Notes = Notes(
            root.get("notes")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet().orEmpty().mapNotNull { (key, value) ->
                val note = value.asJsonObject
                DocumentStamp.read(note.get("at").asString)?.let { key to Stamped(note.get("text").asString, it) }
            }.toMap(),
        )

        override fun json(document: Notes): JsonObject = JsonObject().apply {
            add("notes", JsonObject().apply {
                document.notes.toSortedMap().forEach { (key, note) ->
                    add(key, JsonObject().apply { addProperty("text", note.value); addProperty("at", note.at.text) })
                }
            })
        }

        override fun merged(local: Notes, server: Notes): Notes =
            Notes((server.notes.keys + local.notes.keys).associateWith { later(local.notes[it], server.notes[it])!! })
    }

    private class NotesStore : StampedDocumentStore<Notes> {
        var document = Notes()
        override var hasUnsentChanges = false
        var follows = false
        val adopted = mutableListOf<Notes>()

        fun edit(key: String, text: String, minute: Int) {
            document = document.with(key, text, minute)
            hasUnsentChanges = true
        }

        override var sendsFor: String? = "first"

        override fun toSend(): Notes = document

        override suspend fun adopt(synced: Notes, signIn: SignIn): Boolean {
            adopted += synced
            document = NotesCodec.merged(document, synced)
            if (document == synced) hasUnsentChanges = false
            return follows
        }
    }

    /** The settings document's server for one namespace: reads and writes answered in turn. */
    private class Server : SettingsDocumentTransport {
        var stored: SettingsDocumentEnvelope<JsonObject>? = null
        val conflicts = ArrayDeque<SettingsDocumentEnvelope<JsonObject>>()
        var failReads = 0
        var reads = 0
        /** Holds each read until it completes. */
        var readGate: CompletableDeferred<Unit>? = null
        /** Whether a held read finishes though its run is cancelled, as one already on the wire may. */
        var readOutlivesCancel = false
        val writes = mutableListOf<Pair<JsonObject, Long?>>()

        /** Holds each request until it completes, as one waits for its bearer; it then asks whether it still goes. */
        var requestGate: CompletableDeferred<Unit>? = null

        override suspend fun read(isCurrent: () -> Boolean): SettingsDocumentEnvelope<JsonObject>? {
            requestGate?.await()
            if (!isCurrent()) throw SettingsDocumentApiException("read notes: no longer wanted")
            return read()
        }

        override suspend fun read(): SettingsDocumentEnvelope<JsonObject>? {
            reads++
            readGate?.let { gate -> if (readOutlivesCancel) withContext(NonCancellable) { gate.await() } else gate.await() }
            if (failReads > 0) { failReads--; throw SettingsDocumentApiException("read notes failed: HTTP 500") }
            return stored
        }

        override suspend fun write(document: JsonObject, baseRevision: Long?, isCurrent: () -> Boolean): SettingsWriteResult<JsonObject> {
            currentCoroutineContext().ensureActive()
            requestGate?.await()
            if (!isCurrent()) return SettingsWriteResult.Abandoned
            writes += document to baseRevision
            conflicts.removeFirstOrNull()?.let { stored = it; return SettingsWriteResult.Conflict(it) }
            val revision = (stored?.revision ?: 0) + 1
            stored = SettingsDocumentEnvelope(document, revision)
            return SettingsWriteResult.Written(revision)
        }
    }

    private val store = NotesStore()
    private val server = Server()
    private var syncOn = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val followed = mutableListOf<SignIn>()
    /** Holds what follows an adopt until it completes. */
    private var followGate: CompletableDeferred<Unit>? = null
    private val syncer = StampedDocumentSyncer(
        documents = { server },
        codec = NotesCodec,
        store = { store },
        tigerSyncOn = { syncOn },
        scope = scope,
        afterAdopt = { followGate?.await(); followed += it },
    )
    private val signIn = testSignIn()

    private fun envelope(document: Notes, revision: Long) = SettingsDocumentEnvelope(NotesCodec.json(document), revision)

    private fun snapshotOf(document: Notes, revision: Long) =
        SettingsDocumentsSnapshot(mapOf(NotesCodec.namespace to DocumentCopy(envelope(document, revision))))

    private suspend fun idle() = scope.coroutineContext.job.children.toList().joinAll()

    @Test
    fun `two calls during a run get exactly one more run after it`() = runBlocking {
        store.edit("a", "mine", 1)
        val gate = CompletableDeferred<Unit>()
        server.readGate = gate

        val calls = List(3) { scope.async { syncer.sync(signIn) } }
        assertEquals(1, server.reads)
        server.readGate = null
        gate.complete(Unit)

        assertEquals(List(3) { SyncOutcome.SYNCED }, calls.awaitAll())
        assertEquals(2, server.reads)
        assertEquals(1, server.writes.size)
        assertFalse(store.hasUnsentChanges)
    }

    @Test
    fun `a run whose copy is another student's by its request writes and adopts nothing, and theirs goes in a run after it`() = runBlocking {
        store.edit("a", "the first one's", 1)
        // Held at the read, and with a snapshot in hand at the write, which asks again once it has its bearer.
        for (snapshot in listOf(null, snapshotOf(Notes(), revision = 1))) {
            store.sendsFor = "first"
            store.document = Notes().with("a", "the first one's", 1)
            val gate = CompletableDeferred<Unit>()
            server.requestGate = gate
            val run = syncer.afterFullSync(signIn, revision = 1, documents = snapshot)

            store.sendsFor = "second"
            store.document = Notes().with("b", "the second one's", 2)
            server.requestGate = null
            gate.complete(Unit)
            run.join()

            assertEquals(Notes().with("b", "the second one's", 2), NotesCodec.read(server.writes.single().first))
            assertEquals(listOf(Notes().with("b", "the second one's", 2)), store.adopted)
            assertFalse(syncer.owesRun)
            server.writes.clear(); server.stored = null; store.adopted.clear(); store.hasUnsentChanges = true
        }
    }

    @Test
    fun `a run for nobody asks and sends nothing, owes none, and leaves the change unsent`() = runBlocking {
        store.edit("a", "mine", 1)
        store.sendsFor = null
        assertEquals(SyncOutcome.SKIPPED, syncer.sync(signIn))
        assertEquals(0, server.reads)
        assertFalse(syncer.owesRun)

        // Signed out while it waits: nobody to run again for.
        store.sendsFor = "first"
        server.requestGate = CompletableDeferred()
        val run = scope.async { syncer.sync(signIn) }
        store.sendsFor = null
        server.requestGate!!.complete(Unit)
        assertEquals(SyncOutcome.SKIPPED, run.await())
        assertEquals(0, server.writes.size)
        assertTrue(store.hasUnsentChanges)
    }

    @Test
    fun `a late call for a sign-in that has ended does not take the place of the next one's run`() = runBlocking {
        val series = SignInSeries()
        val ended = series.current
        series.end(); series.open()
        store.edit("a", "mine", 1)
        server.requestGate = CompletableDeferred()
        val first = scope.async { syncer.sync(series.current) }
        store.edit("b", "since", 2)
        val next = scope.async { syncer.sync(series.current) }
        val late = scope.async { syncer.sync(ended) }
        server.requestGate!!.complete(Unit)

        assertEquals(List(2) { SyncOutcome.SYNCED } + SyncOutcome.SKIPPED, listOf(first, next, late).awaitAll())
        assertEquals(store.document, NotesCodec.read(server.stored!!.document))
        assertFalse(store.hasUnsentChanges)
    }

    @Test
    fun `a full sync at the revision the last run read asks nothing while nothing waits to go up`() = runBlocking {
        syncer.afterFullSync(signIn, revision = 5).join()
        syncer.afterFullSync(signIn, revision = 5).join()
        assertEquals(1, server.reads)

        store.edit("a", "mine", 1)
        syncer.afterFullSync(signIn, revision = 5).join()
        assertEquals(2, server.reads)
        syncer.afterFullSync(signIn, revision = 6).join()
        assertEquals(3, server.reads)
        syncer.afterFullSync(signIn, revision = 7).join()
        assertEquals(4, server.reads)
    }

    @Test
    fun `a failed read leaves the run owed though nothing is unsent, and a poll runs it again`() = runBlocking {
        server.failReads = 1

        assertEquals(SyncOutcome.FAILED, syncer.sync(signIn))
        assertTrue(syncer.owesRun)
        assertFalse(store.hasUnsentChanges)

        syncer.retryIfOwed(signIn)
        idle()
        assertEquals(2, server.reads)
        assertFalse(syncer.owesRun)

        syncer.retryIfOwed(signIn)
        idle()
        assertEquals(2, server.reads)
    }

    @Test
    fun `with TigerSync off nothing is asked, every run is skipped, and the edit stays unsent`() = runBlocking {
        store.edit("a", "mine", 1)
        syncOn = false

        assertEquals(SyncOutcome.SKIPPED, syncer.sync(signIn))
        syncer.requestSync(signIn)
        syncer.retryIfOwed(signIn)
        syncer.afterFullSync(signIn, revision = 1).join()
        idle()

        assertEquals(0, server.reads)
        assertTrue(store.hasUnsentChanges)
        assertEquals(emptyList<Notes>(), store.adopted)
    }

    @Test
    fun `a 409 is merged once with the copy it carries, and a second one in a row leaves the run owed`() = runBlocking {
        store.edit("a", "mine", 5)
        server.stored = envelope(Notes().with("b", "theirs", 1), 3)
        server.conflicts += envelope(Notes().with("a", "older", 1).with("c", "newer", 9), 4)

        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertEquals(listOf(3L, 4L), server.writes.map { it.second })
        val written = Notes().with("a", "mine", 5).with("c", "newer", 9)
        assertEquals(written, NotesCodec.read(server.writes.last().first))
        assertEquals(listOf(written), store.adopted)
        assertFalse(store.hasUnsentChanges)

        store.edit("d", "again", 10)
        server.conflicts += envelope(Notes(), 5)
        server.conflicts += envelope(Notes(), 6)
        assertEquals(SyncOutcome.FAILED, syncer.sync(signIn))
        assertEquals(4, server.writes.size)
        assertTrue(syncer.owesRun)
        assertTrue(store.hasUnsentChanges)
        assertEquals(1, store.adopted.size)
    }

    @Test
    fun `the write splices over the document read, so keys this build does not know survive`() = runBlocking {
        server.stored = SettingsDocumentEnvelope(
            JsonParser.parseString(
                """{"future": {"x": 1}, "notes": {"b": {"text": "theirs", "at": "${at(1).text}", "color": "red"}}}""",
            ).asJsonObject,
            2,
        )
        store.edit("a", "mine", 5)

        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))

        val (written, base) = server.writes.single()
        assertEquals(2L, base)
        assertEquals(1, written.getAsJsonObject("future").get("x").asInt)
        assertEquals("red", written.getAsJsonObject("notes").getAsJsonObject("b").get("color").asString)
        assertEquals(Notes().with("a", "mine", 5).with("b", "theirs", 1), NotesCodec.read(written))
    }

    @Test
    fun `what follows an adopt runs on the scope, for the sign-in of the run, only when the store says so`() = runBlocking {
        syncer.sync(signIn)
        idle()
        assertEquals(emptyList<SignIn>(), followed)

        store.follows = true
        val gate = CompletableDeferred<Unit>()
        followGate = gate
        // Neither run waits for what follows the one before: it is launched, not run inside the run.
        assertEquals(SyncOutcome.SYNCED, withTimeout(5_000) { syncer.sync(signIn) })
        assertEquals(SyncOutcome.SYNCED, withTimeout(5_000) { syncer.sync(signIn) })
        assertEquals(2, scope.coroutineContext.job.children.count())
        assertEquals(emptyList<SignIn>(), followed)
        gate.complete(Unit)
        idle()
        assertEquals(listOf(signIn, signIn), followed)
    }

    @Test
    fun `the documents run side by side after a full sync, in one job, and a run is owed while any is`() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        server.readGate = first
        val other = Server().apply { readGate = second; failReads = 1 }
        val otherSyncer = StampedDocumentSyncer({ other }, NotesCodec, { NotesStore() }, { syncOn }, scope)
        val documents = StampedDocumentSyncs(listOf(syncer, otherSyncer), scope)

        val runs = documents.afterFullSync(signIn, revision = 1)
        assertEquals("both read at once", listOf(1, 1), listOf(server.reads, other.reads))
        first.complete(Unit)
        assertFalse("waits for every run", runs.isCompleted)
        second.complete(Unit)
        runs.join()
        assertFalse(syncer.owesRun)
        assertTrue(documents.owesRun)

        documents.retryIfOwed(signIn)
        idle()
        assertFalse(documents.owesRun)
        assertEquals(listOf(1, 2), listOf(server.reads, other.reads))
    }

    /** As a parent, and as cancelling the club document's own run did before the documents ran together. */
    @Test
    fun `cancelling the full sync's job cancels every run in it, and it ends once they have`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        server.readGate = gate
        server.readOutlivesCancel = true
        store.edit("a", "mine", 1)
        val documents = StampedDocumentSyncs(listOf(syncer), scope)

        val runs = documents.afterFullSync(signIn, revision = 1)
        runs.cancel()
        assertFalse("ends only once its runs have", runs.isCompleted)
        gate.complete(Unit)
        runs.join()

        assertTrue(runs.isCancelled)
        assertEquals(emptyList<Pair<JsonObject, Long?>>(), server.writes)
        assertTrue(store.hasUnsentChanges)
        assertFalse(syncer.owesRun)
    }

    /**
     * On a dispatcher that queues every resumption, as the application scope's does: both reads
     * have answered but neither run has resumed when the job is cancelled. Neither may go on to
     * write, as the club document's run, cancelled itself, never did.
     */
    @Test
    fun `cancelling the full sync's job stops every run at once, before any resumes`() {
        val queued = ArrayDeque<Runnable>()
        val queueing = CoroutineScope(SupervisorJob() + object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { queued += block }
        })
        fun runQueued() { while (queued.isNotEmpty()) queued.removeFirst().run() }
        val gates = List(2) { CompletableDeferred<Unit>() }
        val servers = gates.map { gate -> Server().apply { readGate = gate } }
        val stores = List(2) { NotesStore().apply { edit("a", "mine", 1) } }
        val syncers = servers.zip(stores) { server, store ->
            StampedDocumentSyncer({ server }, NotesCodec, { store }, { syncOn }, queueing)
        }
        val runs = StampedDocumentSyncs(syncers, queueing).afterFullSync(signIn, revision = 1)
        runQueued()
        assertEquals(listOf(1, 1), servers.map { it.reads })

        gates.forEach { it.complete(Unit) }
        runs.cancel()
        runQueued()

        assertTrue(runs.isCancelled && runs.isCompleted)
        assertEquals(listOf(0, 0), servers.map { it.writes.size })
        assertEquals(listOf(true, true), stores.map { it.hasUnsentChanges })
    }

    private companion object {
        fun at(minute: Int): DocumentStamp = DocumentStamp.of(Instant.ofEpochSecond(1_793_620_800L + minute * 60L))
    }
}
