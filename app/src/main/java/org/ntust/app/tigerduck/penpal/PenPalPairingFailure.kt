package org.ntust.app.tigerduck.penpal

/**
 * Why pairing cannot go on, as a pairing screen tells the student (iOS `PenPalPairingFailure`,
 * PenPalPairing.swift:44-59). [PenPalGate.blocked] gives the ones known before any request.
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

    /** No answer, or one this build cannot tell apart. */
    UNREACHABLE,
}
