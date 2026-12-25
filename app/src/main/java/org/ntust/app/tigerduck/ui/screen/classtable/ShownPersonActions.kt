package org.ntust.app.tigerduck.ui.screen.classtable

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.penpal.ClassTableListEdits
import org.ntust.app.tigerduck.penpal.PenPalCourseLookups
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalTriggers
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.ShownPenPalAssignments
import javax.inject.Inject

/**
 * What the class table page does with someone else's class table it shows, beside the page's own
 * state ([ClassTableViewModel]): a rename or a deletion from its menu, made as the list's own
 * ([ClassTableListEdits]), and a pull to refresh, which reads the pen pals first and then looks the
 * term on screen up again (iOS ClassTableView.swift:92-100, ShownPersonModel). It also looks up a
 * pen pal's term on screen whose details are missing, names the user's own class table, and gives
 * the page a pen pal's assignments ([penPalAssignments]). A step that does not go through is told
 * to the page ([problems]).
 */
class ShownPersonActions internal constructor(
    private val store: ImportedClassTableStore,
    /** [ImportedCourseLookup.refreshed]: a term's courses looked up again, null when no lookup went through. */
    private val lookUpTerm: suspend (semester: String, courseNos: List<String>, current: List<Course>, signIn: SignIn) -> List<Course>?,
    /** Reads the pen pals for a sign-in, and the club feed they may come to need ([PenPalTriggers.read]). */
    private val read: suspend (SignIn) -> Unit,
    /** [read] on the application's scope ([PenPalTriggers.requestRead]). */
    private val requestRead: (SignIn) -> Unit,
    /** Looks up a pen pal's term whose details are missing ([PenPalCourseLookups.lookUp]). */
    private val lookUpPenPal: (id: String, semester: String, signIn: SignIn) -> Unit,
    /** The own nickname ([PenPalPreferences.ownNickname]). */
    private val ownNickname: Flow<String>,
    /** Each pen pal's assignments as last read, by pairing id ([PenPalRefresh.assignments]). */
    private val assignments: Flow<Map<String, PenPalRefresh.HeldAssignments>> = flowOf(emptyMap()),
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]), which has no school to look a term up at. */
    private val demo: (SignIn) -> Boolean = { false },
    /** Renames and deletes, recorded for the pen pals' document as the list's own edits are. */
    private val edits: ClassTableListEdits,
    /** The language [lookUpTerm] asks in ([ImportedPerson.Term.language]); null in a test about something else. */
    private val language: () -> String? = { null },
) {
    @Inject constructor(
        store: ImportedClassTableStore,
        lookup: ImportedCourseLookup,
        triggers: PenPalTriggers,
        lookups: PenPalCourseLookups,
        preferences: dagger.Lazy<PenPalPreferences>,
        @IoDispatcher io: CoroutineDispatcher,
        refresh: PenPalRefresh,
        demo: DemoPenPals,
        edits: ClassTableListEdits,
        courseService: CourseService,
    ) : this(
        store = store,
        lookUpTerm = lookup::refreshed,
        read = triggers::read,
        requestRead = triggers::requestRead,
        lookUpPenPal = { id, semester, signIn -> lookups.lookUp(id, semester, signIn) },
        // Built where it may read its stored copy.
        ownNickname = flow { emitAll(withContext(io) { preferences.get() }.ownNickname) },
        assignments = refresh.assignments,
        demo = demo::covers,
        edits = edits,
        language = courseService::preferredCourseApiLanguage,
    )

    private val _isRefreshing = MutableStateFlow(false)

    /** A pull to refresh on someone else's class table, which reads the pen pals and looks their term up again. */
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _problems = MutableSharedFlow<ImportedTableProblem>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** A lookup or a save for someone else's class table that did not go through. */
    val problems: SharedFlow<ImportedTableProblem> = _problems.asSharedFlow()

    /** A pen pal's new nickname is recorded in the pen pals' document, as one given on the list is. */
    suspend fun rename(personId: String, nickname: String, signIn: SignIn) {
        val change = edits.rename(personId, nickname, signIn)
        if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
    }

    /** Deleting the shown person shows the user's own class table again, as any switch does. */
    suspend fun delete(personId: String, signIn: SignIn) {
        val change = edits.delete(personId, signIn)
        if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
    }

    /** A pull to refresh on the user's own class table: the pen pals are read too, on their own. */
    fun requestPenPalRead(signIn: SignIn) = requestRead(signIn)

    /**
     * A pull to refresh on someone else's class table, [shown] as the page draws it, for [signIn]:
     * reads the pen pals, then looks the person and the term the pull was made on up again as the
     * read left them, though another is shown or picked meanwhile (iOS
     * ShownPersonModel.refresh(semester:for:after:)); an imported class table the read turned into a
     * pen pal is looked up as that one. A person the read took away is not looked up, nor anyone once
     * [signIn] has ended, and a lookup that fails is told only while their class table is shown.
     * The demo looks nothing up: the school would refuse it, as every request of the demo's.
     */
    suspend fun refresh(shown: () -> ShownClassTable, signIn: SignIn) {
        val table = shown()
        val pulled = table.person ?: return
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        try {
            read(signIn)
            if (!signIn.isCurrent || demo(signIn)) return
            // From the store, which the read has written, rather than the page, which may not have drawn it yet.
            val people = store.tables.value.people
            val person = people.firstOrNull { it.id == pulled.id }
                ?: people.firstOrNull { it.penPal != null && it.studentId != null && it.studentId == pulled.studentId }
                ?: return
            val term = person.terms.firstOrNull { it.semester == table.semester } ?: return
            val language = language()
            val refreshed = lookUpTerm(term.semester, term.courseNos, term.courses, signIn)
            if (refreshed == null) {
                if (signIn.isCurrent && shown().person?.id == person.id && store.tables.value.people.any { it.id == person.id }) _problems.tryEmit(ImportedTableProblem.LOOKUP_FAILED)
                return
            }
            val change = store.updateCourses(person.id, term.semester, term.courseNos, refreshed, person.importedAt, signIn, language)
            if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
        } finally {
            _isRefreshing.value = false
        }
    }

    /**
     * Looks up the term a pen pal's class table [shown] draws, at each person, term or read of
     * them it draws, when its details are missing, for the sign-in [signIn] gives then (iOS
     * ClassTableViewModel.reloadFromCache): a term other than the current one is looked up only so.
     */
    suspend fun lookUpShown(shown: Flow<ShownClassTable>, signIn: () -> SignIn) {
        shown.map { table -> table.person?.takeIf { it.penPal != null }?.let { Triple(it.id, table.semester, it.importedAt) } }
            .distinctUntilChanged()
            .collect { drawn -> if (drawn != null) lookUpPenPal(drawn.first, drawn.second, signIn()) }
    }

    /**
     * The assignments of the pen pal [shown] draws, at each class table drawn and each read of them,
     * while they may be read; none on anyone else's (iOS SharedAssignments.swift:18-25).
     */
    fun penPalAssignments(shown: Flow<ShownClassTable>): Flow<ShownPenPalAssignments> =
        combine(shown, assignments) { table, held -> ShownPenPalAssignments.of(table, held) }.distinctUntilChanged()

    /** What the user's own class table is called ([ownName]), again at each of [changes], with [studentId] as it reads then. */
    fun ownName(studentId: () -> String?, changes: Flow<*>): Flow<String?> =
        combine(ownNickname, changes) { nickname, _ -> ownName(nickname, studentId()) }

    companion object {
        /**
         * What the user's own class table is called where it is named, in the switcher, on the
         * page and in its exported image: the own [nickname], else the [studentId]; null with no
         * student ID (iOS PenPalPreferences.tableName).
         */
        fun ownName(nickname: String, studentId: String?): String? =
            studentId?.takeIf { it.isNotBlank() }?.let { nickname.ifEmpty { it } }
    }
}
