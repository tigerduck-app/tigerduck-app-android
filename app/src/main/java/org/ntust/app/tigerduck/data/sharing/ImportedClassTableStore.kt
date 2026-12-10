package org.ntust.app.tigerduck.data.sharing

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableFile.Loaded
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The class tables imported from share codes, kept on this device only: never in TigerSync, the
 * backend or the watch's data, and in the no-backup folder, away from backups. The user's sign-out
 * empties it, and so does another student ID signing in; a renewed session and TigerSync turned
 * off leave it alone. See [ClassTableShareCode] for the format. Pen pals share the list and the
 * file: [update] writes them, and only ending the pairing removes one.
 */
@Singleton
class ImportedClassTableStore internal constructor(
    locateFile: () -> File,
    private val signedInStudentId: () -> String?,
    private val ioDispatcher: CoroutineDispatcher,
    /** Whether the device's own sync pauses its pen pals, so no class table draws them; the switches read it live. */
    private val pausesPenPals: () -> Boolean = { false },
) : org.ntust.app.tigerduck.auth.session.LateAccountScoped {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        credentials: CredentialManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ) : this(
        locateFile = { fileIn(context) },
        signedInStudentId = { credentials.ntustStudentId },
        ioDispatcher = ioDispatcher,
    )

    private val file = ImportedClassTableFile(locateFile)
    private val mutex = Mutex()

    private val _tables = MutableStateFlow(ImportedClassTables())

    /**
     * Empty until [load] has read the file. The shown person is kept in memory only, so every
     * launch opens on the user's own class table.
     */
    val tables: StateFlow<ImportedClassTables> = _tables.asStateFlow()

    private val _drawnTables = MutableStateFlow(ImportedClassTables())

    /** [tables] as a class table, the switcher and the widgets draw them: [ImportedClassTables.drawn]. */
    val drawnTables: StateFlow<ImportedClassTables> = _drawnTables.asStateFlow()

    /** What [update] does to the pen pal list's ETag. */
    sealed interface ETagChange {
        data object Keep : ETagChange
        data object Clear : ETagChange
        data class Set(val etag: String?) : ETagChange
    }

    /** A class table that was shown: [id] is a person's, or null for the user's own. */
    private class Shown(val id: String?)

    // Guards the switches between class tables, which callers make from the main thread while a
    // deletion running in [locked] may move the class table back to the user's own.
    private val shownLock = Any()

    /** The class table shown before the current one; null before the first switch. */
    private var previousShown: Shown? = null

    // The fields below are read and written only inside [locked].
    private var loaded = false

    /** The student ID signed in when the people were imported. */
    private var owner: String? = null

    /**
     * Off after the file was there but could not be read or decoded, so no write replaces what
     * it holds, such as people a newer version of the app wrote.
     */
    private var mayWrite = true

    /** Reads the file the first time; every other call reads it first too. */
    suspend fun load(): ImportedClassTables = locked {
        loadIfNeeded()
        _tables.value
    }

    /**
     * Adds the person [code] is from, each term with its course details from [courses], keyed by
     * semester. A student ID already here keeps its entry, place and nickname, and takes the code's
     * terms, its share time and [importedAt]; a pen pal's is returned unchanged, as the backend
     * serves theirs. Null, with nothing changed, for a blank new nickname, a file not written, or
     * once [stillCurrent], asked under [clearForSignOut]'s lock, says no.
     */
    suspend fun add(
        code: ClassTableShareCode,
        nickname: String,
        courses: Map<String, List<Course>>,
        importedAt: Instant = AppClock.instant(),
        stillCurrent: () -> Boolean = { true },
    ): ImportedPerson? = locked {
        if (!stillCurrent()) return@locked null
        loadIfNeeded()
        val account = signedInStudentId()
        if (account != null) accountDidSignInLocked(account)
        // Copies, so a caller reusing its lists cannot change what the store holds and wrote.
        val terms = code.terms.map {
            ImportedPerson.Term(it.semester, it.courseNos.toList(), courses[it.semester].orEmpty().toList())
        }
        // The file keeps milliseconds, so the person read back equals this one.
        val at = importedAt.truncatedTo(ChronoUnit.MILLIS)

        val people = _tables.value.people
        people.firstOrNull { it.penPal != null && it.studentId != null && it.studentId == code.studentId }
            ?.let { return@locked it }
        val index = code.studentId?.let { studentId -> people.indexOfFirst { it.studentId == studentId } } ?: -1
        val person: ImportedPerson
        val updated: List<ImportedPerson>
        if (index >= 0) {
            person = people[index].copy(importedAt = at, sharedAt = code.sharedAt, terms = terms)
            updated = people.mapIndexed { i, old -> if (i == index) person else old }
        } else {
            val name = nickname.trim()
            if (name.isEmpty()) return@locked null
            person = ImportedPerson(UUID.randomUUID().toString(), code.studentId, name, at, code.sharedAt, terms)
            updated = people + person
        }
        val newOwner = account ?: owner
        if (!save(updated, newOwner)) return@locked null
        owner = newOwner
        publish { it.copy(people = updated) }
        person
    }

    suspend fun rename(id: String, nickname: String): ImportedClassTableChange = locked {
        loadIfNeeded()
        val name = nickname.trim()
        val people = _tables.value.people
        if (name.isEmpty() || people.none { it.id == id }) return@locked ImportedClassTableChange.SKIPPED
        val updated = people.map { if (it.id == id) it.copy(nickname = name) else it }
        if (!save(updated, owner)) return@locked ImportedClassTableChange.FAILED
        publish { it.copy(people = updated) }
        ImportedClassTableChange.SAVED
    }

    /**
     * Swaps in a new lookup of [courseNos], one term's course codes, for that term of [id] as
     * imported at [importedAt]. A person imported again while the lookup ran, with the same codes
     * or others, keeps the new import's courses.
     */
    suspend fun updateCourses(
        id: String,
        semester: String,
        courseNos: List<String>,
        courses: List<Course>,
        importedAt: Instant,
    ): ImportedClassTableChange = locked {
        loadIfNeeded()
        val people = _tables.value.people
        val old = people.firstOrNull { it.id == id }
        if (old == null || old.importedAt != importedAt ||
            old.terms.none { it.semester == semester && it.courseNos == courseNos }
        ) {
            return@locked ImportedClassTableChange.SKIPPED
        }
        val terms = old.terms.map {
            if (it.semester == semester) ImportedPerson.Term(semester, courseNos.toList(), courses.toList()) else it
        }
        val updated = people.map { if (it.id == id) old.copy(terms = terms) else it }
        if (!save(updated, owner)) return@locked ImportedClassTableChange.FAILED
        publish { it.copy(people = updated) }
        ImportedClassTableChange.SAVED
    }

    /**
     * Removes [id]; the class table goes back to the user's own if [id]'s was shown. A pen pal is
     * [ImportedClassTableChange.SKIPPED]: only ending the pairing removes one.
     */
    suspend fun delete(id: String): ImportedClassTableChange = locked {
        loadIfNeeded()
        val people = _tables.value.people
        if (people.none { it.id == id && it.penPal == null }) return@locked ImportedClassTableChange.SKIPPED
        val updated = people.filter { it.id != id }
        // The pen pal list's ETag stays the account's with no one left.
        val newOwner = if (updated.isEmpty() && _tables.value.penPalsETag == null) null else owner
        if (!save(updated, newOwner)) return@locked ImportedClassTableChange.FAILED
        owner = newOwner
        publishPeople(updated)
        ImportedClassTableChange.SAVED
    }

    /**
     * Saves the people [edit] leaves, with the pen pal list's ETag as [etag] says, while [signIn]
     * is current; once it has ended, nothing is written and the change is SKIPPED. A shown person
     * the edit removed gives way to the user's own class table. An ETag kept with no one in the
     * list is still the signed-in account's.
     */
    suspend fun update(
        signIn: SignIn,
        etag: ETagChange = ETagChange.Keep,
        edit: (List<ImportedPerson>) -> List<ImportedPerson>,
    ): ImportedClassTableChange = locked {
        if (!signIn.isCurrent) return@locked ImportedClassTableChange.SKIPPED
        loadIfNeeded()
        val updated = edit(_tables.value.people).toList()
        val newETag = when (etag) {
            ETagChange.Keep -> _tables.value.penPalsETag
            ETagChange.Clear -> null
            is ETagChange.Set -> etag.etag
        }
        val newOwner = if (updated.isEmpty() && newETag == null) null else owner ?: signedInStudentId()
        // Atomic with the sign-out's end of the sign-in, which clears the store under this lock after.
        val saved = signIn.ifCurrent { save(updated, newOwner, newETag) } ?: return@locked ImportedClassTableChange.SKIPPED
        if (!saved) return@locked ImportedClassTableChange.FAILED
        owner = newOwner
        publishPeople(updated, newETag)
        ImportedClassTableChange.SAVED
    }

    /**
     * Moves [id] into [placement], right before [before] when that person is there, else after
     * everyone there; skipped for someone no longer here, or before themselves. The order within a
     * placement is the people's order in the store.
     */
    suspend fun move(id: String, placement: ImportedPerson.Placement, before: String?): ImportedClassTableChange = locked {
        loadIfNeeded()
        val people = _tables.value.people
        val moving = people.firstOrNull { it.id == id }
        if (moving == null || before == id) return@locked ImportedClassTableChange.SKIPPED
        val rest = people.filter { it.id != id }.toMutableList()
        val index = rest.indexOfFirst { it.id == before && it.placement == placement }.takeIf { it >= 0 } ?: rest.size
        rest.add(index, moving.copy(placement = placement))
        if (!save(rest, owner)) return@locked ImportedClassTableChange.FAILED
        publish { it.copy(people = rest) }
        ImportedClassTableChange.SAVED
    }

    /** Shows [id]'s class table, or the user's own for null; an id not drawn is ignored. */
    fun show(id: String?) {
        synchronized(shownLock) {
            if (id == null || _tables.value.drawn(pausesPenPals()).people.any { it.id == id }) setShownLocked(id)
        }
    }

    /**
     * Shows the class table shown before the current one, or the next one when there is none to
     * go back to: before the first switch, or once that person is deleted.
     */
    fun showPrevious() {
        synchronized(shownLock) {
            val previous = previousShown
            if (previous != null && (previous.id == null || _tables.value.drawn(pausesPenPals()).people.any { it.id == previous.id })) {
                setShownLocked(previous.id)
            } else {
                showNextLocked()
            }
        }
    }

    /**
     * Shows the class table after the shown one: the user's own, then each person drawn in the
     * rotation in order, then the user's own again. From someone outside it, the rotation's first.
     */
    fun showNext() {
        synchronized(shownLock) { showNextLocked() }
    }

    private fun showNextLocked() {
        val rotation = _tables.value.drawn(pausesPenPals()).people.filter { it.placement == ImportedPerson.Placement.ROTATION }
        val order = listOf<String?>(null) + rotation.map { it.id }
        val index = order.indexOf(_tables.value.shownPersonId).coerceAtLeast(0)
        setShownLocked(order[(index + 1) % order.size])
    }

    /** Called holding [shownLock]; remembers the class table on screen until now, as drawn, for [showPrevious]. */
    private fun setShownLocked(id: String?) {
        if (_tables.value.shownPersonId == id) return
        previousShown = Shown(_tables.value.drawn(pausesPenPals()).shownPersonId)
        publish { it.copy(shownPersonId = id) }
    }

    /**
     * Sets the saved [people] in one update, so no one reads the class table of someone gone: a
     * shown person no longer here gives way to the user's own, and [showPrevious] finds them gone.
     */
    private fun publishPeople(people: List<ImportedPerson>, penPalsETag: String? = _tables.value.penPalsETag) {
        synchronized(shownLock) {
            val shown = _tables.value.shownPersonId
            val stays = shown == null || people.any { it.id == shown }
            if (!stays) previousShown = Shown(shown)
            publish { it.copy(people = people, shownPersonId = shown.takeIf { stays }, penPalsETag = penPalsETag) }
        }
    }

    /** Changes [tables], and [drawnTables] with it, under [shownLock] so the two never part. */
    private fun publish(change: (ImportedClassTables) -> ImportedClassTables) {
        synchronized(shownLock) {
            val tables = change(_tables.value)
            _tables.value = tables
            // A collector run inline by that write may have published again: the newer one stands.
            if (_tables.value == tables) _drawnTables.value = tables.drawn(pausesPenPals())
        }
    }

    override suspend fun forgetAccount() = clearForSignOut()

    /** For the user's own sign-out: a renewed session or a relogin in the background must not call it. */
    suspend fun clearForSignOut() = locked { clear() }

    /**
     * Another student ID than the one the people were imported under empties the store; a store
     * filled while no one was signed in becomes this account's.
     */
    suspend fun accountDidSignIn(studentId: String) {
        locked {
            loadIfNeeded()
            accountDidSignInLocked(studentId)
        }
    }

    // A block runs on the I/O dispatcher and never suspends, so a caller cancelled once it has
    // started still finds what it changed in memory and on disk alike.
    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(ioDispatcher) { block() } }

    private fun accountDidSignInLocked(studentId: String) {
        if (_tables.value.people.isEmpty() && _tables.value.penPalsETag == null) return
        val current = owner
        if (current == null) {
            owner = studentId
            save(_tables.value.people, studentId)
        } else if (current != studentId) {
            clear()
        }
    }

    private fun clear() {
        loaded = true
        owner = null
        mayWrite = true
        synchronized(shownLock) {
            previousShown = null
            publish { ImportedClassTables() }
        }
        file.remove()
    }

    private fun loadIfNeeded() {
        if (loaded) return
        loaded = true
        val stored = when (val read = file.load()) {
            Loaded.Missing -> return
            Loaded.Unreadable -> {
                mayWrite = false
                return
            }
            is Loaded.Contents -> read
        }
        // The app may have stopped before a sign-out, or another account's sign-in, emptied the
        // store. Imports made while no one was signed in have no owner and stay.
        if (stored.owner != null && stored.owner != signedInStudentId()) {
            clear()
            return
        }
        owner = stored.owner
        publish { it.copy(people = stored.people, penPalsETag = stored.penPalsETag) }
    }

    /**
     * Writes [people] under [owner] with [penPalsETag] and says whether the file now holds them.
     * A caller publishes a change only after this, so the people on screen are always the ones a
     * relaunch reads back.
     */
    private fun save(
        people: List<ImportedPerson>,
        owner: String?,
        penPalsETag: String? = _tables.value.penPalsETag,
    ): Boolean = mayWrite && file.save(owner, people, penPalsETag)

    internal companion object {
        /** In the no-backup folder, so neither a backup nor a restore carries other people's class tables. */
        internal fun fileIn(context: Context) = File(context.noBackupFilesDir, "imported_class_tables.json")
    }
}
