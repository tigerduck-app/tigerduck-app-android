package org.ntust.app.tigerduck.penpal

/**
 * Why pairing cannot go on, as a pairing screen tells the student (iOS `PenPalPairingFailure`,
 * PenPalPairing.swift:44-59). [PenPalGate.blocked] gives the ones known before any request, and
 * [of] the ones a request is refused with.
 */
enum class PenPalPairingFailure {
    /** The other student refused the request. */
    REFUSED,

    /** The code was taken back, expired or answered, or its request withdrawn. */
    CODE_GONE,

    /** This student's TigerSync and course sync are not both on (`sync_off`). */
    NEEDS_SYNC,

    /** The other student's are not (`pen_pal_unavailable`). */
    OTHER_SYNC_OFF,

    /** The two are pen pals already. */
    ALREADY,

    /** Either student has as many pen pals as the backend allows. */
    LIMIT,

    /** The demo account, whose pen pal lives on this device alone. */
    DEMO,

    /** A build without TigerSync, which can never read a pen pal. */
    FDROID,

    /** No one is signed in to the school account. */
    SIGNED_OUT,

    /** The student's own code. */
    OWN_CODE,

    /** Too many codes asked for or tried in a while, which the backend refuses for the rest of it. */
    TOO_MANY_TRIES,

    /** No answer, or one this build cannot tell apart. */
    UNREACHABLE,
    ;

    /** Whether trying again later may do: the code sheet says so in the code's place and goes on polling. */
    val mayPassByItself: Boolean get() = this == TOO_MANY_TRIES || this == UNREACHABLE

    companion object {
        /**
         * What [error] means for pairing (iOS PenPalPairingFailure.init, PenPalPairing.swift:48-58):
         * a refusal the backend names, else [UNREACHABLE]. `sync_off` is this student's, and
         * `pen_pal_unavailable` the other student's. A code no longer there, or a request that left,
         * is [CODE_GONE].
         */
        fun of(error: Throwable): PenPalPairingFailure = when ((error as? PenPalRefusedException)?.refusal) {
            PenPalRefusal.CODE_NOT_FOUND, PenPalRefusal.REQUEST_GONE -> CODE_GONE
            PenPalRefusal.SYNC_OFF -> NEEDS_SYNC
            PenPalRefusal.PEN_PAL_UNAVAILABLE -> OTHER_SYNC_OFF
            PenPalRefusal.ALREADY_PEN_PALS -> ALREADY
            PenPalRefusal.PEN_PAL_LIMIT -> LIMIT
            PenPalRefusal.OWN_CODE -> OWN_CODE
            PenPalRefusal.TOO_MANY_CODES -> TOO_MANY_TRIES
            else -> UNREACHABLE
        }
    }
}

/** A pairing just made: the pairing's [id], the same for both students, and the other student. */
data class PairedPenPal(val id: String, val student: PenPalStudent) {
    companion object {
        fun of(penPal: ListedPenPal): PairedPenPal = PairedPenPal(penPal.id, PenPalStudent(penPal.studentId, penPal.name))
    }
}
