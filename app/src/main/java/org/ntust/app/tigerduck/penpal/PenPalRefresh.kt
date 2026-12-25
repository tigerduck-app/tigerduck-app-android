package org.ntust.app.tigerduck.penpal

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore.ETagChange
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.util.logSummary
import org.ntust.app.tigerduck.widget.WidgetUpdater
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads the pen pal list, and what each pen pal shares, into the class table list while TigerSync
 * is on on this device (iOS PenPalRefresh.swift). One run goes at a time; calls during a run get one
 * more run after it, which reads the list again.
 *
 * A run reads the list with its ETag and takes it into the list, then makes each read whose listed
 * version differs from the one applied. An answer is kept only while its sign-in stands, TigerSync
 * is on and the newest record still allows the read ([PenPalRecord.mayRead]); the version kept is
 * the one the answer names. Every write goes through [ImportedClassTableStore.update] with the run's
 * sign-in. The assignments are held in memory alone: they carry another student's descriptions, and
 * are read again after a launch. Each run ends by looking up the details of the courses each pen
 * pal's current term lists ([PenPalCourseLookups]). Nothing here logs more than a failure's class.
 */
@Singleton
class PenPalRefresh internal constructor(
    private val store: ImportedClassTableStore,
    /** Asked for on each use, so it is built where it may read its stored copy. */
    private val preferences: suspend () -> PenPalPreferences,
    private val backend: PenPalBackend,
    private val gate: PenPalGate,
    /** Sends the `pen_pals` document after a change made here ([PenPalsSyncer.requestSync]). */
    private val requestDocumentSync: (SignIn) -> Unit,
    private val now: () -> Instant,
    private val scope: CoroutineScope,
    /** Looks up the details of the courses a pen pal's current term lists, after each run; none in a test about something else. */
    private val lookups: PenPalCourseLookups? = null,
    /**
     * Told, on [scope], each imported class table that turned into a pen pal in its place, its id to
     * the pairing's, so a widget set to it follows ([WidgetUpdater.followReplaced]).
     */
    private val peopleReplaced: suspend (Map<String, String>) -> Unit = {},
) : AccountScoped {
    @Inject constructor(
        store: ImportedClassTableStore,
        preferences: dagger.Lazy<PenPalPreferences>,
        backend: PenPalBackend,
        gate: PenPalGate,
        documents: PenPalsSyncer,
        @IoDispatcher io: CoroutineDispatcher,
        @ApplicationScope scope: CoroutineScope,
        lookups: PenPalCourseLookups,
        // Lazy: the widgets are drawn only after a conversion, not as the read loop is built.
        widgets: dagger.Lazy<WidgetUpdater>,
    ) : this(
        store, { withContext(io) { preferences.get() } }, backend, gate, documents::requestSync, AppClock::instant, scope, lookups,
        { widgets.get().followReplaced(it) },
    )

    /** A pen pal's assignments as last read, with the version their answer named; "" for the demo's. */
    data class HeldAssignments(val version: String, val items: List<PenPalAssignment>) {
        /** The ones not done, of [courseNo] in [semester]. */
        fun unfinished(courseNo: String, semester: String): List<PenPalAssignment> =
            items.filter { !it.done && it.courseNo == courseNo && it.semester == semester }
    }

    private val _assignments = MutableStateFlow<Map<String, HeldAssignments>>(emptyMap())

    /** Each pen pal's assignments, by pairing id. */
    val assignments: StateFlow<Map<String, HeldAssignments>> = _assignments.asStateFlow()

    private val runLock = Mutex()

    /** The sign-in the next run is for, set by each call; null once a run took it. */
    private val wanted = AtomicReference<SignIn?>(null)

    /** A nickname given to a pen pal the list does not hold yet, under the sign-in it was given with. */
    private class HeldName(val signIn: SignIn, val name: String)

    // Held in memory, as on iOS: quitting before a read lists the pen pal loses the nickname.
    private val heldNames = ConcurrentHashMap<String, HeldName>()

    /** Reads the list and what changed, for [signIn] while it may read ([PenPalGate.mayRead]). */
    suspend fun refresh(signIn: SignIn) {
        if (!gate.mayRead(signIn)) return
        // A sign-in that has ended since its check never takes the place of the next one's call.
        wanted.updateAndGet { asked -> if (asked == null || signIn.isCurrent) signIn else asked }
        runLock.withLock {
            // A run that started after this call asked has covered it. Taken in one step, so a
            // call made meanwhile is never cleared unread.
            val next = wanted.getAndSet(null) ?: return@withLock
            run(next)
        }
    }

    /** [refresh] on the application scope. */
    fun requestRefresh(signIn: SignIn) {
        scope.launch { refresh(signIn) }
    }

    /**
     * Names the pen pal [id], just paired: at once when the list holds them, else held until the
     * read that lists them, which this starts. A blank [nickname] is none.
     */
    suspend fun name(id: String, nickname: String, signIn: SignIn) {
        val name = nickname.trim()
        if (!signIn.isCurrent || name.isEmpty()) return
        val pairing = PenPalsDocument.key(id)
        val held = HeldName(signIn, name)
        // Held before the rename looks, so a read that lists them meanwhile, on another thread, gives it;
        // and only while the sign-in stands, so a sign-out's forgetAccount never misses it.
        signIn.ifCurrent { heldNames[pairing] = held } ?: return
        if (rename(pairing, name, signIn) == ImportedClassTableChange.SKIPPED) refresh(signIn) else heldNames.remove(pairing, held)
    }

    /** Shows [items] as the pen pal [id]'s assignments, as read: the demo's, which nothing reads. */
    fun show(items: List<PenPalAssignment>, id: String) {
        _assignments.update { it + (id to HeldAssignments("", items.toList())) }
    }

    /** At the school's sign-out: the assignments, the nicknames held and which terms were looked up. */
    override fun forgetAccount() {
        _assignments.value = emptyMap()
        heldNames.clear()
        lookups?.forget()
    }

    private suspend fun run(signIn: SignIn) {
        if (!gate.mayRead(signIn)) return
        try {
            val read = backend.list(store.load().penPalsETag, signIn)
            if (read != null && !take(read, signIn)) return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pen pal list failed: ${e.logSummary()}")
            return
        }
        for (id in store.tables.value.people.filter { it.penPal != null }.map { it.id }) {
            for (shared in PenPalShared.entries) read(shared, id, signIn)
        }
        // On their own, so a slow school holds up no later run (iOS PenPalRefresh.swift:94).
        lookups?.lookUpCurrentTerm(signIn) { gate.mayRead(signIn) }
    }

    /**
     * Takes [read] into the list with its ETag, written with its recording in the document
     * ([PenPalPreferences.editingList]). An imported class table of a pen pal turns into the pen
     * pal in its place, and the class table shown follows it in the write. Returns whether the list was saved.
     */
    private suspend fun take(read: ETagged<PenPalList>, signIn: SignIn): Boolean {
        val preferences = preferences()
        val penPals = read.value.penPals
        var replaced: Map<String, String> = emptyMap()
        var stamped = false
        val change = preferences.editingList {
            if (!gate.mayRead(signIn)) return@editingList ImportedClassTableChange.SKIPPED
            // The class table on screen was the copy the pen pal replaced: it shows the pen pal, in
            // the same step as the write, so a pick made meanwhile stands (iOS PenPalRefresh.swift:123-125).
            // TigerSync is asked again under the store's lock, as it may have gone off while the write waited.
            store.update(signIn, ETagChange.Set(read.etag), renamed = { replaced }, allowed = { gate.mayRead(signIn) }) { people ->
                val taken = people.taking(penPals, now().truncatedTo(ChronoUnit.MILLIS))
                replaced = taken.replaced
                if (taken.replaced.isNotEmpty()) stamped = preferences.keepImports(taken.replaced.values, taken.people, signIn)
                preferences.stored.value.appliedTo(taken.people)
            }
        }
        if (stamped) requestDocumentSync(signIn)
        if (change != ImportedClassTableChange.SAVED) return false
        // After the save, so a widget never names a pairing id the list does not hold.
        val moved = replaced
        if (moved.isNotEmpty()) scope.launch { peopleReplaced(moved) }
        // Before anything that suspends: a run called off from here on has dropped what the list no longer allows.
        signIn.ifCurrent { _assignments.update { held -> held.filterKeys { record(it)?.mayRead(PenPalShared.ASSIGNMENTS) == true } } }
        giveHeldNames(penPals.mapTo(HashSet()) { it.id }, signIn)
        return true
    }

    private suspend fun giveHeldNames(listed: Set<String>, signIn: SignIn) {
        for ((id, held) in heldNames) {
            if (id !in listed || held.signIn !== signIn) continue
            rename(id, held.name, signIn)
            heldNames.remove(id, held)
        }
    }

    /**
     * Renames [id] in the list and records it in the `pen_pals` document, asking for its sync once
     * it changed, as a rename in the list does. SKIPPED when the list does not hold [id].
     */
    private suspend fun rename(id: String, name: String, signIn: SignIn): ImportedClassTableChange {
        val preferences = preferences()
        var recorded = false
        val change = preferences.editingList {
            if (store.load().people.none { it.id == id }) return@editingList ImportedClassTableChange.SKIPPED
            var renamed: List<ImportedPerson> = emptyList()
            val saved = store.update(signIn) { people ->
                people.map { if (it.id == id) it.copy(nickname = name) else it }.also { renamed = it }
            }
            if (saved == ImportedClassTableChange.SAVED) recorded = preferences.recordList(renamed, signIn)
            saved
        }
        if (recorded) requestDocumentSync(signIn)
        return change
    }

    private fun record(id: String): PenPalRecord? = store.tables.value.people.firstOrNull { it.id == id }?.penPal

    private fun applied(shared: PenPalShared, id: String): String? = when (shared) {
        PenPalShared.CLASS_TABLE -> record(id)?.applied?.classTable
        PenPalShared.CLUBS -> record(id)?.applied?.clubs
        PenPalShared.ASSIGNMENTS -> assignments.value[id]?.version
    }

    private fun mayRead(shared: PenPalShared, id: String, signIn: SignIn): Boolean =
        gate.mayRead(signIn) && record(id)?.mayRead(shared) == true

    /** Reads what [id] shares as [shared] when the list names a version other than the one applied. */
    private suspend fun read(shared: PenPalShared, id: String, signIn: SignIn) {
        if (!mayRead(shared, id, signIn) || record(id)?.listed?.get(shared) == applied(shared, id)) return
        try {
            when (shared) {
                PenPalShared.CLASS_TABLE -> {
                    val answer = backend.classTable(id, signIn)
                    change(id, shared, signIn) { it.takingClassTable(answer, now().truncatedTo(ChronoUnit.MILLIS)) }
                }
                PenPalShared.CLUBS -> {
                    val answer = backend.clubs(id, signIn)
                    change(id, shared, signIn) { person ->
                        person.copy(penPal = person.penPal?.let { it.copy(clubs = answer.clubs, applied = it.applied.copy(clubs = answer.version)) })
                    }
                }
                PenPalShared.ASSIGNMENTS -> {
                    val answer = backend.assignments(id, signIn)
                    if (!mayRead(shared, id, signIn)) return
                    signIn.ifCurrent { _assignments.update { it + (id to HeldAssignments(answer.version, answer.assignments)) } }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PenPalRefusedException) {
            refused(shared, id, signIn)
        } catch (e: Exception) {
            Log.w(TAG, "pen pal read failed: ${e.logSummary()}")
        }
    }

    /** Applies [edit] to [id], while a read of [shared] may still go and the newest record allows it. */
    private suspend fun change(id: String, shared: PenPalShared, signIn: SignIn, edit: (ImportedPerson) -> ImportedPerson) {
        if (!mayRead(shared, id, signIn)) return
        // Asked again under the store's lock: TigerSync may have gone off while the write waited for it.
        store.update(signIn, allowed = { gate.mayRead(signIn) }) { people ->
            people.map { if (it.id == id && it.penPal?.mayRead(shared) == true) edit(it) else it }
        }
    }

    /** A refused read: the class table stays as last read, the clubs go with their version, the assignments go. */
    private suspend fun refused(shared: PenPalShared, id: String, signIn: SignIn) {
        if (!gate.mayRead(signIn)) return
        when (shared) {
            PenPalShared.CLASS_TABLE -> Unit
            PenPalShared.CLUBS -> {
                if (record(id)?.run { applied.clubs == null && clubs.isEmpty() } != false) return
                store.update(signIn) { people -> people.map { if (it.id == id) it.copy(penPal = it.penPal?.withoutClubs()) else it } }
            }
            PenPalShared.ASSIGNMENTS -> signIn.ifCurrent { _assignments.update { it - id } }
        }
    }

    private companion object {
        const val TAG = "PenPalRefresh"
    }
}

/** The list as a list answer leaves it, and the imported class tables that became pen pals, each id to its pairing's. */
private class Taken(val people: List<ImportedPerson>, val replaced: Map<String, String>)

/**
 * These people as [penPals] list them (iOS PenPalRefresh.swift:97-120): imported class tables and
 * the pen pals still listed stay, each pen pal known takes what the list says, an imported class
 * table of a pen pal's student turns into the pen pal in its place, keeping its nickname, import
 * time, terms and placement, and anyone else joins at the end with the default nickname, at [now].
 */
private fun List<ImportedPerson>.taking(penPals: List<ListedPenPal>, now: Instant): Taken {
    val listed = penPals.mapTo(HashSet()) { it.id }
    val people = filter { it.penPal == null || it.id in listed }.toMutableList()
    val replaced = LinkedHashMap<String, String>()
    for (penPal in penPals) {
        val known = people.indexOfFirst { it.id == penPal.id }
        val copy = people.indexOfFirst { it.penPal == null && it.studentId == penPal.studentId }
        when {
            known >= 0 -> people[known] = people[known].let { it.copy(penPal = it.penPal?.took(penPal)) }
            copy >= 0 -> {
                replaced[people[copy].id] = penPal.id
                people[copy] = people[copy].copy(id = penPal.id, penPal = PenPalRecord.of(penPal).copy(tableFromCode = true))
            }
            else -> {
                val person = ImportedPerson(penPal.id, penPal.studentId, "", now, null, emptyList(), penPal = PenPalRecord.of(penPal))
                people += person.copy(nickname = person.defaultNickname)
            }
        }
    }
    return Taken(people, replaced)
}

/**
 * This pen pal with [answer] as their class table, read [at] (iOS PenPalRefresh.swift:205-220): the
 * course details looked up for courses still listed stay, and the owner's colors come with it.
 */
private fun ImportedPerson.takingClassTable(answer: PenPalClassTable, at: Instant): ImportedPerson {
    val penPal = penPal ?: return this
    val terms = answer.terms.map { term ->
        val courseNos = term.courses.map { it.courseNo }
        val listed = courseNos.toHashSet()
        val held = courses(term.semester) + withdrawnCourses(term.semester)
        ImportedPerson.Term(term.semester, courseNos, held.filter { it.courseNo in listed }, term.withdrawn, held.filter { it.courseNo in term.withdrawn })
    }
    val colors = LinkedHashMap<String, MutableMap<String, String>>()
    for (term in answer.terms) {
        val bySemester = colors.getOrPut(term.semester) { LinkedHashMap() }
        for (course in term.courses) {
            if (course.color != null) bySemester[course.courseNo] = course.color else bySemester.remove(course.courseNo)
        }
    }
    return copy(
        terms = terms,
        importedAt = at,
        penPal = penPal.copy(colors = colors, applied = penPal.applied.copy(classTable = answer.version), tableFromCode = false),
    )
}
