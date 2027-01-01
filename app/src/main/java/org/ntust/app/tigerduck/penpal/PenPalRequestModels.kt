// The backend's answers about a student's own link, their pen pal requests, their blocks and their
// reports, as values (iOS PenPalAPI.swift). PenPalWire turns JSON into these, as PenPalModels's.

package org.ntust.app.tigerduck.penpal

import java.time.Instant

/** The student's own pairing link, which stays the same until they reset it, and who the school says they are. */
data class OwnPenPalLink(val link: String, val student: PenPalStudent) {
    // Whoever has the link may ask to pair: never in a log line or a crash report.
    override fun toString(): String = "OwnPenPalLink()"
}

/** `GET pen-pals/requests`: the requests that wait on either side. */
data class PenPalRequestLists(val received: List<Received>, val sent: List<Sent>) {
    /** One from another student. A [withdrawn] one stays until it is cleared or runs out. */
    data class Received(val id: String, val student: PenPalStudent, val receivedAt: Instant, val withdrawn: Boolean)

    /** One to another student; sent by student ID, it tells nothing of them but the ID. */
    data class Sent(val student: PenPalStudent, val sentAt: Instant)

    /** The received ones that wait for an answer. */
    val waiting: List<Received> get() = received.filterNot { it.withdrawn }
}

/** A student this one has blocked. */
data class PenPalBlock(val studentId: String, val name: String?)

enum class PenPalReportReason(val wire: String) {
    HARASSMENT("harassment"),
    IMPERSONATION("impersonation"),
    OTHER("other"),
}

/** A report of a student to TigerDuck, which blocks them too when [block] says so. */
data class PenPalReport(val studentId: String, val reason: PenPalReportReason, val details: String, val block: Boolean) {
    companion object {
        /** The most the backend takes, in code points, of which one emoji can hold several. */
        const val DETAILS_LIMIT = 500

        /** As much of [details] as the backend takes, cut between code points. */
        fun limited(details: String): String =
            if (details.codePointCount(0, details.length) <= DETAILS_LIMIT) details
            else details.substring(0, details.offsetByCodePoints(0, DETAILS_LIMIT))
    }
}
