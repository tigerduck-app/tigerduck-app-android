package org.ntust.app.tigerduck.files.rar

import java.io.InputStream

/**
 * A process that reads one RAR archive, once: [answer] is what it says ([RarFrames]), which ends
 * early when the process does, whatever ended it.
 */
interface RarProcess {
    val answer: InputStream

    /** How far into the archive it has read: while that moves, it is getting somewhere. */
    fun position(): Long

    /** Ends it, in the middle of whatever it does. Once is enough, and more does no harm. */
    fun end()
}

/** Starts a [RarProcess] for each pass over one archive. */
fun interface RarProcesses {
    /** One that lists the archive's entries, or with [entry] gives that entry, counted from 0, and its bytes. */
    fun start(entry: Int?): RarProcess
}
