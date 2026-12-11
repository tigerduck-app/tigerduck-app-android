package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.later
import java.time.Instant

/**
 * The `pen_pals` settings document, which the Apple and Android apps write: the student's nickname
 * and list section for each pen pal, the pen pals' order and the student's own nickname, each with
 * the time it was set (iOS PenPalsDocument.swift). Keys are pairing IDs in lower case ([key]); the
 * entry of a pen pal this device does not know is kept as it came. A value another writer left
 * unreadable, or without its time, reads as absent ([PenPalsWire]).
 */
data class PenPalsDocument(
    val penPals: Map<String, Entry> = emptyMap(),
    val order: Stamped<List<String>>? = null,
    val ownNickname: Stamped<String>? = null,
) {
    /** [section] is an [ImportedPerson.Placement] by its stored name. */
    data class Entry(val nickname: Stamped<String>? = null, val section: Stamped<String>? = null)

    /**
     * The stamp of an edit made at [now]: [now], or 1 ms after the latest stamp the document holds
     * when that is later, so a value another device stamped ahead by a wrong clock cannot outlast
     * the edits made after it.
     */
    fun stamp(now: Instant): DocumentStamp = DocumentStamp.after(
        penPals.values.flatMap { listOfNotNull(it.nickname?.at, it.section?.at) } + listOfNotNull(order?.at, ownNickname?.at),
        now,
    )

    /** An empty nickname stands for none, which a pen pal never given one already has; unchanged, this document. */
    fun withNickname(nickname: String, id: String, at: DocumentStamp): PenPalsDocument {
        val entry = penPals[key(id)]
        if ((entry?.nickname?.value ?: "") == nickname) return this
        return copy(penPals = penPals + (key(id) to (entry ?: Entry()).copy(nickname = Stamped(nickname, at))))
    }

    /** A pen pal never moved is in the first section, which is how one without a section reads; unchanged, this document. */
    fun withSection(section: String, id: String, at: DocumentStamp): PenPalsDocument {
        val entry = penPals[key(id)]
        if ((entry?.section?.value ?: FIRST_SECTION) == section) return this
        return copy(penPals = penPals + (key(id) to (entry ?: Entry()).copy(section = Stamped(section, at))))
    }

    /** An empty nickname stands for none; unchanged, this document. */
    fun withOwnNickname(nickname: String, at: DocumentStamp): PenPalsDocument {
        if ((ownNickname?.value ?: "") == nickname) return this
        return copy(ownNickname = Stamped(nickname, at))
    }

    /** The document with only the entries of [ids], and its order and own nickname. */
    fun keepingEntries(ids: Set<String>): PenPalsDocument {
        val keys = ids.mapTo(HashSet(), ::key)
        return copy(penPals = penPals.filterKeys { it in keys })
    }

    /** [ids] in the document's order, each once; the ones it does not list after, as given. */
    fun ordered(ids: List<String>): List<String> {
        val given = ids.toSet()
        val listed = LinkedHashSet<String>()
        order?.value.orEmpty().forEach { if (it in given) listed += it }
        return listed.toList() + ids.filter { it !in listed }
    }

    /**
     * Each pen pal of [people] with its nickname, an empty one for the school's name
     * ([ImportedPerson.defaultNickname]), and section, stamped at [at] where it changed; then the
     * order ([withOrderOf]). An imported class table is not the document's.
     */
    fun recorded(people: List<ImportedPerson>, at: DocumentStamp): PenPalsDocument {
        var document = this
        people.filter { it.penPal != null }.forEach { person ->
            document = document
                .withNickname(if (person.nickname == person.defaultNickname) "" else person.nickname, person.id, at)
                .withSection(person.placement.stored, person.id, at)
        }
        return document.withOrderOf(people, at)
    }

    /**
     * The order of the pen pals of [people], unless the document already orders them so. A new
     * order keeps, after them, the pairings [people] lacks, which another device of the student
     * may hold.
     */
    fun withOrderOf(people: List<ImportedPerson>, at: DocumentStamp): PenPalsDocument {
        val penPals = people.filter { it.penPal != null }
        val ids = penPals.map { key(it.id) }
        if (ordered(byPairing(penPals)) == ids) return this
        return copy(order = Stamped(ids + order?.value.orEmpty().filter { it !in ids }, at))
    }

    /**
     * [people] with each pen pal's nickname, the school's name for none, and section, which an
     * unknown one leaves as it was, and the pen pals in the document's order among themselves.
     * An imported class table stays where it is.
     */
    fun appliedTo(people: List<ImportedPerson>): List<ImportedPerson> {
        val penPals = people.filter { it.penPal != null }.map { person ->
            val entry = this.penPals[key(person.id)]
            val placement = entry?.section?.value?.let { section -> ImportedPerson.Placement.entries.firstOrNull { it.stored == section } }
            person.copy(
                nickname = entry?.nickname?.value.orEmpty().ifEmpty { person.defaultNickname },
                placement = placement ?: person.placement,
            )
        }
        val byKey = LinkedHashMap<String, ImportedPerson>()
        penPals.forEach { byKey.putIfAbsent(key(it.id), it) }
        val inOrder = ordered(byPairing(penPals)).mapNotNull { byKey[it] }.iterator()
        return people.map { if (it.penPal == null || !inOrder.hasNext()) it else inOrder.next() }
    }

    companion object {
        const val NAMESPACE = "pen_pals"

        /** The section of a pen pal never moved: the double tap's rotation ([ImportedPerson.Placement.ROTATION]). */
        const val FIRST_SECTION = "rotation"

        /** A pairing ID as the document keys it, in lower case. */
        fun key(id: String): String = id.lowercase()

        /** Every value takes the side that set it later; a tie keeps the server's. */
        fun merged(local: PenPalsDocument, server: PenPalsDocument): PenPalsDocument {
            val penPals = server.penPals.toMutableMap()
            for ((id, mine) in local.penPals) {
                val theirs = server.penPals[id]
                penPals[id] = Entry(nickname = later(mine.nickname, theirs?.nickname), section = later(mine.section, theirs?.section))
            }
            return PenPalsDocument(penPals, later(local.order, server.order), later(local.ownNickname, server.ownNickname))
        }

        /** A document without an order lists pen pals by the time they paired, then by key, on every device. */
        fun byPairing(penPals: List<ImportedPerson>): List<String> = penPals
            .map { key(it.id) to (it.penPal?.pairedAt ?: Instant.MIN) }
            .sortedWith(compareBy({ it.second }, { it.first }))
            .map { it.first }
    }
}
