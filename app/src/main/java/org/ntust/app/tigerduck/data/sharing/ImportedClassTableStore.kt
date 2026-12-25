package org.ntust.app.tigerduck.data.sharing

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableFile.Loaded
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalShared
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
 * The class tables imported from share codes, kept on this device: never in TigerSync or the
 * watch's data, and in the no-backup folder, away from backups. Their course numbers do leave it:
 * the school's course query looks up their details ([ImportedCourseLookup]), and the Play build
 * lists them with the student's session when it asks the backend for course changes, TigerSync on
 * or off, as the iPhone does ([org.ntust.app.tigerduck.coursechanges.CourseChangeList]); F-Droid's
 * asks for the whole term and sends none. The user's sign-out empties it, and so does another
 * student ID signing in; a renewed session and TigerSync turned off leave it alone. See
 * [ClassTableShareCode] for the format. Pen pals share the list and the file: [update] writes them,
 * and only ending the pairing removes one.
 */
@Singleton
class ImportedClassTableStore internal constructor(
    locateFile: () -> File,
    private val signedInStudentId: () -> String?,
    private val ioDispatcher: CoroutineDispatcher,
    /** This build's versionCode: pen pals another build read are read again ([ImportedClassTableFile]). */
    appVersion: Int = BuildConfig.VERSION_CODE,
    /** Whether the device's own sync pauses its pen pals, so no class table draws them; read live, and see [redraw]. */
    private val pausesPenPals: () -> Boolean = { false },
) : org.ntust.app.tigerduck.auth.session.LateAccountScoped {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        credentials: CredentialManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
        gate: PenPalGate,
    ) : this(
        locateFile = { fileIn(context) },
        signedInStudentId = { credentials.ntustStudentId },
        ioDispatcher = ioDispatcher,
        pausesPenPals = gate::ownSyncPausesPenPalsNow,
    )

    private val file = ImportedClassTableFile(appVersion, locateFile)
    private val mutex = Mutex()

    private val shown = ShownClassTables(pausesPenPals)

    /**
     * Empty until [load] has read the file. The shown person is kept in memory only, so every
     * launch opens on the user's own class table.
     */
    val tables: StateFlow<ImportedClassTables> = shown.tables

    /** [tables] as a class table, the switcher and the widgets draw them: [ImportedClassTables.drawn]. */
    val drawnTables: StateFlow<ImportedClassTables> = shown.drawnTables

    /** [load], as drawn with the device's own sync as it is now, which [drawnTables] may not have followed yet. */
    suspend fun loadDrawn(): ImportedClassTables {
        load()
        return shown.drawnNow()
    }

    /**
     * Draws the class tables again once the device's own sync starts or stops pausing pen pals: a pen
     * pal shown as it starts gives way to the user's own (iOS ImportedClassTableStore.swift:102-106).
     */
    fun redraw() = shown.redraw()

    /** What [update] does to the pen pal list's ETag. */
    sealed interface ETagChange {
        data object Keep : ETagChange
        data object Clear : ETagChange
        data class Set(val etag: String?) : ETagChange
    }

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
        tables.value
    }

    /**
     * Adds the person [code] is from, each term with its course details from [courses], keyed by
     * semester. A student ID already here keeps its entry, place and nickname, and takes the code's
     * terms, its share time and [importedAt]. A pen pal who does not take one ([takesShareCode]) is
     * returned unchanged; one who does is read again once their class table is live. Null, with
     * nothing changed, for a blank new nickname, a file not written, or once [stillCurrent], asked
     * under [clearForSignOut]'s lock, says no.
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

        val people = tables.value.people
        val index = code.studentId?.let { studentId -> people.indexOfFirst { it.studentId == studentId } } ?: -1
        val person: ImportedPerson
        val updated: List<ImportedPerson>
        if (index >= 0) {
            val old = people[index]
            if (!takesShareCode(old)) return@locked old
            val penPal = old.penPal?.let { it.copy(applied = it.applied.copy(classTable = null), tableFromCode = true) }
            person = old.copy(importedAt = at, sharedAt = code.sharedAt, terms = terms, penPal = penPal)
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
        shown.publish { it.copy(people = updated) }
        person
    }

    /**
     * Whether a share code's class table takes the place of [person]'s: not a pen pal's that the
     * backend serves live, nor one no class table draws now (iOS ImportedClassTableStore.takesShareCode).
     */
    fun takesShareCode(person: ImportedPerson): Boolean =
        person.penPal == null || (!pausesPenPals() && !person.penPal.mayRead(PenPalShared.CLASS_TABLE))

    /** Names [id] [nickname], trimmed; a blank one is SKIPPED, as is any write once [signIn] has ended. */
    suspend fun rename(id: String, nickname: String, signIn: SignIn): ImportedClassTableChange = locked {
        loadIfNeeded()
        val name = nickname.trim()
        val people = tables.value.people
        if (name.isEmpty() || people.none { it.id == id }) return@locked ImportedClassTableChange.SKIPPED
        val updated = people.map { if (it.id == id) it.copy(nickname = name) else it }
        val change = written(signIn) { save(updated, owner) }
        if (change == ImportedClassTableChange.SAVED) shown.publish { it.copy(people = updated) }
        change
    }

    /**
     * Swaps in a new lookup of [courseNos], one term's course codes, for that term of [id] as
     * imported at [importedAt]. A person imported again while the lookup ran, with the same codes
     * or others, keeps the new import's courses. [language] is the one they were looked up in, when known. Under a [signIn] that has ended, nothing is written.
     */
    suspend fun updateCourses(
        id: String,
        semester: String,
        courseNos: List<String>,
        courses: List<Course>,
        importedAt: Instant,
        signIn: SignIn? = null,
        language: String? = null,
    ): ImportedClassTableChange = locked {
        if (signIn?.isCurrent == false) return@locked ImportedClassTableChange.SKIPPED
        loadIfNeeded()
        val people = tables.value.people
        val old = people.firstOrNull { it.id == id }
        if (old == null || old.importedAt != importedAt ||
            old.terms.none { it.semester == semester && it.courseNos == courseNos }
        ) {
            return@locked ImportedClassTableChange.SKIPPED
        }
        val terms = old.terms.map {
            if (it.semester == semester) ImportedPerson.Term(semester, courseNos.toList(), courses.toList(), language) else it
        }
        val updated = people.map { if (it.id == id) old.copy(terms = terms) else it }
        // Atomic with a sign-out's end of [signIn], as [update]'s write is.
        val saved = if (signIn == null) save(updated, owner) else signIn.ifCurrent { save(updated, owner) }
        if (saved == null) return@locked ImportedClassTableChange.SKIPPED
        if (!saved) return@locked ImportedClassTableChange.FAILED
        shown.publish { it.copy(people = updated) }
        ImportedClassTableChange.SAVED
    }

    /**
     * Removes [id]; the class table goes back to the user's own if [id]'s was shown. A pen pal is
     * [ImportedClassTableChange.SKIPPED]: only ending the pairing removes one. So is any write once [signIn] has ended.
     */
    suspend fun delete(id: String, signIn: SignIn): ImportedClassTableChange = locked {
        loadIfNeeded()
        val people = tables.value.people
        if (people.none { it.id == id && it.penPal == null }) return@locked ImportedClassTableChange.SKIPPED
        val updated = people.filter { it.id != id }
        // The pen pal list's ETag stays the account's with no one left.
        val newOwner = if (updated.isEmpty() && tables.value.penPalsETag == null) null else owner
        val change = written(signIn) { save(updated, newOwner) }
        if (change == ImportedClassTableChange.SAVED) {
            owner = newOwner
            shown.publishPeople(updated)
        }
        change
    }

    /**
     * Saves the people [edit] leaves, with the pen pal list's ETag as [etag] says, while [signIn]
     * is current; once it has ended, nothing is written and the change is SKIPPED. A shown person
     * the edit removed gives way to the user's own class table, unless [renamed], read after the
     * edit, gives its id of another the edit put in its place: then that one shows. An ETag kept
     * with no one in the list is still the signed-in account's. [allowed] is asked under the lock,
     * before the edit: a no, such as TigerSync gone off while the write waited, is SKIPPED too.
     */
    suspend fun update(
        signIn: SignIn,
        etag: ETagChange = ETagChange.Keep,
        renamed: () -> Map<String, String> = { emptyMap() },
        allowed: () -> Boolean = { true },
        edit: (List<ImportedPerson>) -> List<ImportedPerson>,
    ): ImportedClassTableChange = locked {
        if (!signIn.isCurrent || !allowed()) return@locked ImportedClassTableChange.SKIPPED
        loadIfNeeded()
        val updated = edit(tables.value.people).toList()
        val newETag = when (etag) {
            ETagChange.Keep -> tables.value.penPalsETag
            ETagChange.Clear -> null
            is ETagChange.Set -> etag.etag
        }
        val newOwner = if (updated.isEmpty() && newETag == null) null else owner ?: signedInStudentId()
        // Atomic with the sign-out's end of the sign-in, which clears the store under this lock after.
        val saved = signIn.ifCurrent { save(updated, newOwner, newETag) } ?: return@locked ImportedClassTableChange.SKIPPED
        if (!saved) return@locked ImportedClassTableChange.FAILED
        owner = newOwner
        shown.publishPeople(updated, newETag, renamed())
        ImportedClassTableChange.SAVED
    }

    /**
     * Moves [id] into [placement], right before [before] when that person is there, else after
     * everyone there; skipped for someone no longer here, or before themselves, and once [signIn]
     * has ended. The order within a placement is the people's order in the store.
     */
    suspend fun move(id: String, placement: ImportedPerson.Placement, before: String?, signIn: SignIn): ImportedClassTableChange = locked {
        loadIfNeeded()
        val people = tables.value.people
        val moving = people.firstOrNull { it.id == id }
        if (moving == null || before == id) return@locked ImportedClassTableChange.SKIPPED
        val rest = people.filter { it.id != id }.toMutableList()
        val index = rest.indexOfFirst { it.id == before && it.placement == placement }.takeIf { it >= 0 } ?: rest.size
        rest.add(index, moving.copy(placement = placement))
        val change = written(signIn) { save(rest, owner) }
        if (change == ImportedClassTableChange.SAVED) shown.publish { it.copy(people = rest) }
        change
    }

    /** Shows [id]'s class table, or the user's own for null; an id not drawn is ignored. */
    fun show(id: String?) = shown.show(id)

    /** The class table shown before the current one, or the next one with none to go back to. */
    fun showPrevious() = shown.showPrevious()

    /** The class table after the shown one: the user's own, then the rotation's drawn people in order. */
    fun showNext() = shown.showNext()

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
        if (tables.value.people.isEmpty() && tables.value.penPalsETag == null) return
        val current = owner
        if (current == null) {
            owner = studentId
            save(tables.value.people, studentId)
        } else if (current != studentId) {
            clear()
        }
    }

    private fun clear() {
        loaded = true
        owner = null
        mayWrite = true
        shown.clear()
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
        shown.publish { it.copy(people = stored.people, penPalsETag = stored.penPalsETag) }
    }

    /** [save] while [signIn] stands, atomic with a sign-out's end of it, which then clears the store under the lock after. */
    private fun written(signIn: SignIn, save: () -> Boolean): ImportedClassTableChange = when (signIn.ifCurrent(save)) {
        null -> ImportedClassTableChange.SKIPPED
        true -> ImportedClassTableChange.SAVED
        false -> ImportedClassTableChange.FAILED
    }

    /**
     * Writes [people] under [owner] with [penPalsETag] and says whether the file now holds them.
     * A caller publishes a change only after this, so the people on screen are always the ones a
     * relaunch reads back.
     */
    private fun save(
        people: List<ImportedPerson>,
        owner: String?,
        penPalsETag: String? = tables.value.penPalsETag,
    ): Boolean = mayWrite && file.save(owner, people, penPalsETag)

    internal companion object {
        /** In the no-backup folder, so neither a backup nor a restore carries other people's class tables. */
        internal fun fileIn(context: Context) = File(context.noBackupFilesDir, "imported_class_tables.json")
    }
}
