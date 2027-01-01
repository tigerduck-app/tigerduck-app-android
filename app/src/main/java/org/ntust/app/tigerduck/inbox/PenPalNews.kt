package org.ntust.app.tigerduck.inbox

import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import javax.inject.Inject

/**
 * The pen pals' part of the notifications page (iOS InboxStore.swift). A push told of each already,
 * so none of it is for the page's own notification.
 */
class PenPalNews @Inject constructor(private val store: InboxStore) {
    /** Lists the requests of [received] that wait for an answer, and drops the others. */
    fun noteRequests(received: List<PenPalRequestLists.Received>, signIn: SignIn) {
        val waiting = received.filterNot { it.withdrawn }
        val ids = waiting.mapTo(HashSet()) { it.id }
        store.update(signIn) { document ->
            document.withoutRequestsBut(ids).taking(waiting, InboxSource.PEN_PAL_REQUESTS, AppClock.nowMillis(), { it.id }, firstIsNews = true) { request, _ -> item(request) }
                .copy(untold = document.untold)
        }
    }

    /**
     * Drops the requests that wait no more, as the pen pal list names those in [ids]: for when the
     * requests could not be read after it. One newer than the list is listed again by the next read.
     */
    fun keepRequests(ids: List<String>, signIn: SignIn) = store.update(signIn) { document ->
        document.withoutRequestsBut(ids.toSet()).forgetting(InboxSource.PEN_PAL_REQUESTS) { it !in ids }
    }

    private fun InboxDocument.withoutRequestsBut(ids: Set<String>) =
        without { item -> (item.content as? InboxContent.PenPalRequest)?.let { it.id !in ids } == true }

    /** Lists the pairings another student's step made, and drops those of pen pals no longer among [people]. */
    fun notePenPals(people: List<ImportedPerson>, signIn: SignIn) {
        val penPals = people.filter { it.penPal != null }
        val ids = penPals.mapTo(HashSet()) { it.id }
        store.update(signIn) { document ->
            document.without { item -> (item.content as? InboxContent.PenPalPaired)?.let { it.id !in ids } == true }
                .taking(penPals, InboxSource.PEN_PALS, AppClock.nowMillis(), { it.id }) { person, _ -> item(person) }
                .copy(untold = document.untold)
        }
    }

    companion object {
        fun item(request: PenPalRequestLists.Received) = InboxItem(
            InboxContent.PenPalRequest(request.id), request.student.name ?: request.student.studentId,
            detail = request.student.studentId, atMs = request.receivedAt.toEpochMilli(),
        )

        /** Null unless another student's step made the pairing. */
        fun item(person: ImportedPerson): InboxItem? {
            val penPal = person.penPal?.takeIf { it.pairedByMe == false } ?: return null
            return InboxItem(
                InboxContent.PenPalPaired(person.id), penPal.name ?: person.nickname,
                detail = person.studentId, atMs = penPal.pairedAt.toEpochMilli(),
            )
        }
    }
}
