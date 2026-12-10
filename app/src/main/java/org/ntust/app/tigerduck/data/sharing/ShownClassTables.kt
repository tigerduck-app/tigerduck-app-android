package org.ntust.app.tigerduck.data.sharing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What [ImportedClassTableStore] holds as the screens read it, and whose class table is shown:
 * [tables], everyone, and [drawnTables], the people a class table draws
 * ([ImportedClassTables.drawn]), set together so the two never part. The switches move among the
 * people drawn. The store publishes each change here once it is saved.
 */
internal class ShownClassTables(
    /** Whether the device's own sync pauses its pen pals, so no class table draws them; read live. */
    private val pausesPenPals: () -> Boolean,
) {
    private val _tables = MutableStateFlow(ImportedClassTables())

    /** Everyone, pen pals among them, and the class table shown. */
    val tables: StateFlow<ImportedClassTables> = _tables.asStateFlow()

    private val _drawnTables = MutableStateFlow(ImportedClassTables())

    /** [tables] as a class table, the switcher and the widgets draw them: [ImportedClassTables.drawn]. */
    val drawnTables: StateFlow<ImportedClassTables> = _drawnTables.asStateFlow()

    /** A class table that was shown: [id] is a person's, or null for the user's own. */
    private class Shown(val id: String?)

    // Guards the switches between class tables, which callers make from the main thread while a
    // deletion running under the store's lock may move the class table back to the user's own.
    private val lock = Any()

    /** The class table shown before the current one; null before the first switch. */
    private var previousShown: Shown? = null

    /** Shows [id]'s class table, or the user's own for null; an id not drawn is ignored. */
    fun show(id: String?) {
        synchronized(lock) {
            if (id == null || drawnNow().people.any { it.id == id }) setShownLocked(id)
        }
    }

    /**
     * Shows the class table shown before the current one, or the next one when there is none to
     * go back to: before the first switch, or once that person is deleted.
     */
    fun showPrevious() {
        synchronized(lock) {
            val previous = previousShown
            if (previous != null && (previous.id == null || drawnNow().people.any { it.id == previous.id })) {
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
        synchronized(lock) { showNextLocked() }
    }

    private fun showNextLocked() {
        val rotation = drawnNow().people.filter { it.placement == ImportedPerson.Placement.ROTATION }
        val order = listOf<String?>(null) + rotation.map { it.id }
        val index = order.indexOf(_tables.value.shownPersonId).coerceAtLeast(0)
        setShownLocked(order[(index + 1) % order.size])
    }

    /** Called holding [lock]; remembers the class table on screen until now, as drawn, for [showPrevious]. */
    private fun setShownLocked(id: String?) {
        if (_tables.value.shownPersonId == id) return
        previousShown = Shown(drawnNow().shownPersonId)
        publish { it.copy(shownPersonId = id) }
    }

    /**
     * Sets the saved [people] in one update, so no one reads the class table of someone gone: a
     * shown person no longer here gives way to the user's own, and [showPrevious] finds them gone.
     * The one [renamed] puts in a shown person's place shows instead, in one step a switch cannot
     * come between, while a class table draws them, as [show] would; the user's own is then the class
     * table to go back to, as iOS's update gives the one gone way to it first.
     */
    fun publishPeople(
        people: List<ImportedPerson>,
        penPalsETag: String? = _tables.value.penPalsETag,
        renamed: Map<String, String> = emptyMap(),
    ) {
        synchronized(lock) {
            val current = _tables.value.shownPersonId
            val carried = current?.let(renamed::get)?.let { ImportedClassTables(people, it).drawn(pausesPenPals()).shownPersonId }
            if (carried != null) previousShown = Shown(null)
            val shown = carried ?: current
            val stays = shown == null || people.any { it.id == shown }
            if (!stays) previousShown = Shown(shown)
            publish { it.copy(people = people, shownPersonId = shown.takeIf { stays }, penPalsETag = penPalsETag) }
        }
    }

    /** Changes [tables], and [drawnTables] with it, under [lock] so the two never part. */
    fun publish(change: (ImportedClassTables) -> ImportedClassTables) {
        synchronized(lock) {
            val tables = change(_tables.value)
            _tables.value = tables
            // A collector run inline by that write may have published again: the newer one stands.
            if (_tables.value == tables) _drawnTables.value = tables.drawn(pausesPenPals())
        }
    }

    /**
     * Draws [tables] again as [pausesPenPals] reads now. A pen pal shown while it pauses them gives
     * way to the user's own, and is the class table to go back to, though not drawn.
     */
    fun redraw() {
        synchronized(lock) {
            val shown = _tables.value.shownPerson
            if (shown?.penPal != null && pausesPenPals()) {
                previousShown = Shown(shown.id)
                publish { it.copy(shownPersonId = null) }
            } else {
                publish { it }
            }
        }
    }

    /** Empties both, and forgets the class table to go back to: the store's clearing. */
    fun clear() {
        synchronized(lock) {
            previousShown = null
            publish { ImportedClassTables() }
        }
    }

    /** [tables] drawn as [pausesPenPals] reads now, which [drawnTables] follows from the next [publish] or [redraw]. */
    fun drawnNow(): ImportedClassTables = _tables.value.drawn(pausesPenPals())
}
