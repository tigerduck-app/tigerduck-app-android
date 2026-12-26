package org.ntust.app.tigerduck.data.sharing

import org.ntust.app.tigerduck.penpal.PenPalShared

/**
 * What a change to a person did. One deleted, or imported again, since the change began is
 * [SKIPPED], which is not a failure; after [FAILED] the store holds what it held before.
 */
enum class ImportedClassTableChange { SAVED, SKIPPED, FAILED }

/** What [ImportedClassTableStore] holds at one moment. */
data class ImportedClassTables(
    /** In import order, pen pals among them. */
    val people: List<ImportedPerson> = emptyList(),
    /** Whose class table the class table shows, null for the user's own. */
    val shownPersonId: String? = null,
    /** The ETag of the pen pal list the pen pals were last read from, kept in the file with them. */
    val penPalsETag: String? = null,
) {
    val shownPerson: ImportedPerson? get() = people.firstOrNull { it.id == shownPersonId }

    /** Anyone at all, pen pals too: the class table list and the switcher. */
    val hasPeople: Boolean get() = people.isNotEmpty()

    /**
     * For the sign-out confirmation, which says the imported class tables go too. A pen pal is none,
     * as the backend lists them again, unless their class table is a share code's and not live:
     * that one is on this phone alone.
     */
    val hasImportedClassTables: Boolean
        get() = people.any { person ->
            person.penPal?.let { it.tableFromCode && !it.mayRead(PenPalShared.CLASS_TABLE) } ?: true
        }

    val hasPenPals: Boolean get() = people.any { it.penPal != null }

    /** Whether a pen pal here shares clubs, which a class table draws: on [drawn] people, the club feed's reason to be held. */
    val drawsPenPalClubs: Boolean get() = people.any { it.penPal?.clubs?.isNotEmpty() == true }

    /**
     * The people a class table draws. A device whose own sync pauses its pen pals draws none of
     * them, not even as last read, and only the list still names them (iOS
     * ImportedClassTableStore.swift:60-64); a pen pal shown then is no one shown.
     */
    fun drawn(ownSyncPausesPenPals: Boolean): ImportedClassTables {
        if (!ownSyncPausesPenPals || !hasPenPals) return this
        val drawn = people.filter { it.penPal == null }
        return copy(people = drawn, shownPersonId = shownPersonId?.takeIf { id -> drawn.any { it.id == id } })
    }

    /**
     * The NTUST account's sign-out deletes the imported class tables, so with any here it calls
     * [confirm] to ask first; otherwise it signs out at once with [signOut].
     */
    fun requestSignOut(confirm: () -> Unit, signOut: () -> Unit) {
        if (hasImportedClassTables) confirm() else signOut()
    }

    fun person(studentId: String): ImportedPerson? = people.firstOrNull { it.studentId == studentId }
}
