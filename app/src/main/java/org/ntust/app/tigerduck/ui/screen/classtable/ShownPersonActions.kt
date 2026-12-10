package org.ntust.app.tigerduck.ui.screen.classtable

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.shared.Course
import javax.inject.Inject

/**
 * What the class table page does with someone else's class table it shows, beside the page's own
 * state ([ClassTableViewModel]): a rename or a deletion from its menu, and a pull to refresh,
 * which looks the term on screen up again. A step that does not go through is told to the page
 * ([problems]).
 */
class ShownPersonActions internal constructor(
    private val store: ImportedClassTableStore,
    /** [ImportedCourseLookup.refreshed]: a term's courses looked up again, null when no lookup went through. */
    private val lookUpTerm: suspend (semester: String, courseNos: List<String>, current: List<Course>) -> List<Course>?,
) {
    @Inject constructor(store: ImportedClassTableStore, lookup: ImportedCourseLookup) : this(store, lookup::refreshed)

    private val _isRefreshing = MutableStateFlow(false)

    /** A pull to refresh on someone else's class table, which looks their term up again. */
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _problems = MutableSharedFlow<ImportedTableProblem>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** A lookup or a save for someone else's class table that did not go through. */
    val problems: SharedFlow<ImportedTableProblem> = _problems.asSharedFlow()

    suspend fun rename(personId: String, nickname: String) {
        val change = store.rename(personId, nickname)
        if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
    }

    /** Deleting the shown person shows the user's own class table again, as any switch does. */
    suspend fun delete(personId: String) {
        val change = store.delete(personId)
        if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
    }

    /** Pull to refresh on someone else's class table, [shown]: looks the term on screen up again. */
    suspend fun refresh(shown: ShownClassTable) {
        if (_isRefreshing.value) return
        val person = shown.person ?: return
        val term = person.terms.firstOrNull { it.semester == shown.semester } ?: return
        _isRefreshing.value = true
        try {
            val refreshed = lookUpTerm(term.semester, term.courseNos, term.courses)
            if (refreshed == null) {
                _problems.tryEmit(ImportedTableProblem.LOOKUP_FAILED)
                return
            }
            val change = store.updateCourses(person.id, term.semester, term.courseNos, refreshed, person.importedAt)
            if (change == ImportedClassTableChange.FAILED) _problems.tryEmit(ImportedTableProblem.SAVE_FAILED)
        } finally {
            _isRefreshing.value = false
        }
    }
}
