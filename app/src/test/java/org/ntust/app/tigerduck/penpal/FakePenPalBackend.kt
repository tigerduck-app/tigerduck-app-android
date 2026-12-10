package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicy
import java.time.Instant

/**
 * The pen pal routes for a test: each read answers with what a test queued for it, in order, and
 * every request is recorded by name, such as `list`, `class-table <id>`, or the code owner's
 * `issue`, `owner`, `code <id>`, `accept <id>` and `take-back <id>`. A request with nothing queued
 * fails the test, as does any route neither a read loop nor a code owner takes.
 */
internal class FakePenPalBackend : PenPalBackend {
    /** Every request made, in order. */
    val requests: MutableList<String> = mutableListOf()

    /** The ETag each list read sent. */
    val listETags: MutableList<String?> = mutableListOf()

    private val answers = HashMap<String, ArrayDeque<suspend () -> Any?>>()

    /** Queues [answer] for the next [request]; it may throw, as a refusal or a failure. */
    fun answer(request: String, answer: suspend () -> Any?) {
        synchronized(answers) { answers.getOrPut(request) { ArrayDeque() } += answer }
    }

    fun count(request: String): Int = synchronized(requests) { requests.count { it == request } }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> answered(request: String): T {
        synchronized(requests) { requests += request }
        val next = synchronized(answers) { answers[request]?.removeFirstOrNull() } ?: throw AssertionError("nothing queued for $request")
        return next() as T
    }

    override suspend fun list(etag: String?, signIn: SignIn): ETagged<PenPalList>? {
        synchronized(listETags) { listETags += etag }
        return answered("list")
    }

    override suspend fun classTable(id: String, signIn: SignIn): PenPalClassTable = answered("class-table $id")

    override suspend fun clubs(id: String, signIn: SignIn): PenPalClubs = answered("clubs $id")

    override suspend fun assignments(id: String, signIn: SignIn): PenPalAssignments = answered("assignments $id")

    override suspend fun allow(change: PenPalAllowChange, id: String, signIn: SignIn): ListedPenPal = unexpected("allow")

    override suspend fun end(id: String, signIn: SignIn) = unexpected("end")

    override suspend fun issueCode(signIn: SignIn): IssuedPenPalCode = answered("issue")

    override suspend fun owner(code: String, signIn: SignIn): PenPalStudent = answered("owner")

    override suspend fun code(id: String, signIn: SignIn): PenPalCodeState = answered("code $id")

    override suspend fun accept(id: String, signIn: SignIn): ListedPenPal = answered("accept $id")

    override suspend fun takeBack(id: String, signIn: SignIn) = answered<Unit>("take-back $id")

    override suspend fun look(code: String, signIn: SignIn): PenPalCodeState = unexpected("look")

    override suspend fun ask(code: String, signIn: SignIn): PenPalCodeState = unexpected("ask")

    override suspend fun withdraw(code: String, signIn: SignIn) = unexpected("withdraw")

    private fun unexpected(route: String): Nothing = throw AssertionError("$route is no read")
}

/** A read loop over [store] that never reads, TigerSync being off, for a test about something else. */
internal fun quietPenPalRefresh(store: ImportedClassTableStore, preferences: PenPalPreferences): PenPalRefresh = PenPalRefresh(
    store = store,
    preferences = { preferences },
    backend = FakePenPalBackend(),
    gate = PenPalGate({ SyncPolicy(cloudSync = false, flavorSyncs = true, switchedOn = emptySet(), held = emptySet()) }, { false }),
    requestDocumentSync = {},
    now = Instant::now,
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
)
