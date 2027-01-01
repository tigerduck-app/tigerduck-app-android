package org.ntust.app.tigerduck.penpal

import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import javax.inject.Inject
import javax.inject.Singleton

/** The students the demo account blocked, held only while it is signed in and the app runs: no backend knows of them. */
@Singleton
class DemoPenPalBlocks @Inject constructor() {
    private val held = SignInBound<List<PenPalBlock>>(emptyList())

    /** Newest first, as the backend lists them. */
    val blocks: List<PenPalBlock> get() = held.value

    @Synchronized
    fun add(block: PenPalBlock, signIn: SignIn) = held.set(listOf(block) + blocks.filter { it.studentId != block.studentId }, signIn)

    @Synchronized
    fun remove(studentId: String, signIn: SignIn) = held.set(blocks.filter { it.studentId != studentId }, signIn)
}

/** The students this one has blocked (iOS PenPalBlocks.swift), read whenever their page opens and kept nowhere. */
class PenPalBlocks internal constructor(
    private val backend: PenPalBackend,
    private val demoBlocks: DemoPenPalBlocks,
    /** Whether a sign-in is the demo account's ([DemoPenPals.covers]). */
    private val covers: (SignIn) -> Boolean,
) {
    @Inject constructor(backend: PenPalBackend, demoBlocks: DemoPenPalBlocks, demo: DemoPenPals) : this(backend, demoBlocks, demo::covers)

    suspend fun read(signIn: SignIn): List<PenPalBlock> = if (covers(signIn)) demoBlocks.blocks else backend.blocks(signIn)

    /** Throws when the backend did not take it. */
    suspend fun unblock(studentId: String, signIn: SignIn) =
        if (covers(signIn)) demoBlocks.remove(studentId, signIn) else backend.unblock(studentId, signIn)
}
