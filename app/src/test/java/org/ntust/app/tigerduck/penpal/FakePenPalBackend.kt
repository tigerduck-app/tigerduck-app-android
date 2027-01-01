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
 * every request is recorded by name: `list`, `class-table <id>`, the own link's `link` and
 * `reset-link`, the requests' `requests`, `request <student ID>`, `withdraw-request <student ID>`,
 * `accept <id>` and `refuse <student ID>`, `blocks`, `unblock <student ID>`, `report <student ID>`,
 * a scanned code's `look <code>`, `ask <code>` and `withdraw <code>`, or a pen pal's page's
 * `allow <id>` and `end <id>`; an end or a refusal that blocks ends in ` blocking`. A request with
 * nothing queued fails the test.
 */
internal class FakePenPalBackend : PenPalBackend {
    /** Every request made, in order. */
    val requests: MutableList<String> = mutableListOf()

    /** The ETag each list read sent. */
    val listETags: MutableList<String?> = mutableListOf()

    /** The switches each `allow` sent. */
    val allowChanges: MutableList<PenPalAllowChange> = mutableListOf()

    /** The reports sent. */
    val reports: MutableList<PenPalReport> = mutableListOf()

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

    override suspend fun allow(change: PenPalAllowChange, id: String, signIn: SignIn): ListedPenPal {
        synchronized(allowChanges) { allowChanges += change }
        return answered("allow $id")
    }

    override suspend fun end(id: String, blocking: Boolean, signIn: SignIn) = answered<Unit>(blocking("end $id", blocking))

    override suspend fun link(signIn: SignIn): OwnPenPalLink = answered("link")

    override suspend fun resetLink(signIn: SignIn): OwnPenPalLink = answered("reset-link")

    override suspend fun requests(signIn: SignIn): PenPalRequestLists = answered("requests")

    override suspend fun request(studentId: String, signIn: SignIn): ListedPenPal? = answered("request $studentId")

    override suspend fun withdrawRequest(studentId: String, signIn: SignIn) = answered<Unit>("withdraw-request $studentId")

    override suspend fun acceptRequest(id: String, signIn: SignIn): ListedPenPal = answered("accept $id")

    override suspend fun refuseRequest(studentId: String, blocking: Boolean, signIn: SignIn) =
        answered<Unit>(blocking("refuse $studentId", blocking))

    override suspend fun blocks(signIn: SignIn): List<PenPalBlock> = answered("blocks")

    override suspend fun unblock(studentId: String, signIn: SignIn) = answered<Unit>("unblock $studentId")

    override suspend fun report(report: PenPalReport, signIn: SignIn) {
        synchronized(reports) { reports += report }
        answered<Unit>("report ${report.studentId}")
    }

    private fun blocking(request: String, blocking: Boolean) = if (blocking) "$request blocking" else request

    override suspend fun look(code: String, signIn: SignIn): PenPalCodeState = answered("look $code")

    override suspend fun ask(code: String, signIn: SignIn): PenPalCodeState = answered("ask $code")

    override suspend fun withdraw(code: String, signIn: SignIn) = answered<Unit>("withdraw $code")
}

/**
 * A read loop over [store] that never reads, TigerSync being off, for a test about something else;
 * without [preferences] for one that never names a pen pal either.
 */
internal fun quietPenPalRefresh(store: ImportedClassTableStore, preferences: PenPalPreferences? = null): PenPalRefresh = PenPalRefresh(
    store = store,
    preferences = { preferences ?: throw AssertionError("this test keeps no pen_pals document") },
    backend = FakePenPalBackend(),
    gate = PenPalGate({ SyncPolicy(cloudSync = false, flavorSyncs = true, switchedOn = emptySet(), held = emptySet()) }, { false }),
    requestDocumentSync = {},
    now = Instant::now,
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
)

/** The pen pal requests and the student's own link, which ask nothing, for a test about something else. */
internal fun quietPenPalRequests(context: android.content.Context): PenPalRequestStore = PenPalRequestStore(
    context.getSharedPreferences("pen_pal_requests", android.content.Context.MODE_PRIVATE), FakePenPalBackend(), DemoPenPalBlocks(),
    covers = { it.isDemo }, blocked = { null }, refreshPenPals = {},
)

internal fun quietPenPalLink(context: android.content.Context): PenPalLinkStore = PenPalLinkStore(
    context.getSharedPreferences("pen_pal_link", android.content.Context.MODE_PRIVATE), FakePenPalBackend(),
    CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
)

/** The gate of a build with pen pals, Play's, with TigerSync off, as in the demo; for a test about something else. */
internal fun playPenPalGate(): PenPalGate =
    PenPalGate({ SyncPolicy(cloudSync = false, flavorSyncs = true, switchedOn = emptySet(), held = emptySet()) }, { it.isDemo })

/** The class table list's edits over [store], recorded in a `pen_pals` document of their own that nothing sends, for a test about something else. */
internal fun quietListEdits(store: ImportedClassTableStore): ClassTableListEdits {
    val preferences = PenPalPreferences(
        org.ntust.app.tigerduck.util.JvmContext().getSharedPreferences("pen_pals", android.content.Context.MODE_PRIVATE), store, covers = { it.isDemo },
    )
    return ClassTableListEdits(store, { preferences }, {})
}
