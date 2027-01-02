package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.moodle.PenPalPictures
import org.ntust.app.tigerduck.data.moodle.PenPalPictures.Student
import org.ntust.app.tigerduck.shared.account.SignIn
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import javax.inject.Inject

/**
 * The pictures in the rows of a list: the pen pals, the requests or the blocked students (iOS
 * `PenPalPictures`, which each of those pages shows through `PenPalAvatar`). A row asks as it comes on
 * screen ([rowAppeared]), not as it is built; Moodle is asked for each student once while the page is
 * open, however often their row comes back, and not again for one it has no picture of or could not be
 * reached for. What a hung request holds up is bounded by the app's client, 10 s to connect and 20 s
 * between two reads.
 */
@HiltViewModel
class PenPalListPicturesViewModel internal constructor(
    private val pictures: PenPalPictures,
    /** The sign-in a picture is asked for under, read as it is. */
    private val signIn: () -> SignIn,
    /** The school account's sign-ins and sign-outs ([org.ntust.app.tigerduck.auth.session.AccountSession.changes]). */
    schoolChanges: Flow<Boolean>,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(pictures: PenPalPictures, sessions: AccountSessions) : this(pictures, { sessions.school.current }, sessions.school.changes)

    /** Who was asked for under one sign-in. */
    private class Asked(val signIn: SignIn) {
        val students = mutableSetOf<Student>()
        val visit = PenPalPictures.Visit()
    }

    private var asked = Asked(signIn())

    /** How many rows on screen are each student's; read as a picture's turn comes too, off the main thread. */
    private val onScreen: ConcurrentMap<Student, Int> = ConcurrentHashMap()

    private val _shown = MutableStateFlow<Map<Student, ImageBitmap>>(emptyMap())

    /** The students' own pictures, as they come; nobody without one is in it. */
    val shown: StateFlow<Map<Student, ImageBitmap>> = _shown.asStateFlow()

    init {
        // A sign-out and a sign-in landing together leave the rows on screen, which then ask for the one signed in.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { schoolChanges.collect { followSignIn() } }
    }

    private fun followSignIn() {
        if (!asked.signIn.isCurrent) _shown.value = emptyMap()
        val signIn = signIn()
        if (asked.signIn === signIn) return
        asked = Asked(signIn)
        onScreen.keys.forEach(::ask)
    }

    /** A row of [student]'s came on screen; from the main thread, as [rowLeft] is. */
    fun rowAppeared(student: Student) {
        onScreen.merge(student, 1, Int::plus)
        followSignIn()
        ask(student)
    }

    /** A row of [student]'s left the screen: a picture that waits for its turn gives its place up, and one under way still comes. */
    fun rowLeft(student: Student) {
        onScreen.computeIfPresent(student) { _, rows -> (rows - 1).takeIf { it > 0 } }
    }

    private fun ask(student: Student) {
        val asked = asked
        if (!asked.students.add(student)) return
        viewModelScope.launch {
            var gaveUp = false
            pictures.of(student, asked.signIn, asked.visit, isWanted = { (student in onScreen).also { gaveUp = !it } }).collect { picture ->
                if (asked.signIn.isCurrent) _shown.update { if (picture == null) it - student else it + (student to picture) }
            }
            if (!gaveUp) return@launch
            asked.students -= student
            // Back before this was told.
            if (student in onScreen) ask(student)
        }
    }
}
