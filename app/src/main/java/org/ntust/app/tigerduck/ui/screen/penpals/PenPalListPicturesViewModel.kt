package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.moodle.PenPalPictures
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * The pictures in the rows of a list: the pen pals, the requests or the blocked students (iOS
 * `PenPalPictures`, which each of those pages shows through `PenPalAvatar`). A row asks as it comes on
 * screen; Moodle is asked for each student once while the page is open, however often their row
 * comes back, and not again for one it has no picture of or could not be reached for.
 */
@HiltViewModel
class PenPalListPicturesViewModel internal constructor(
    private val pictures: PenPalPictures,
    /** The sign-in a picture is asked for under, read as it is. */
    private val signIn: () -> SignIn,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(pictures: PenPalPictures, sessions: AccountSessions) : this(pictures, { sessions.school.current })

    /** Who was asked for under one sign-in. */
    private class Asked(val signIn: SignIn) {
        val students = mutableSetOf<PenPalPictures.Student>()
        val visit = PenPalPictures.Visit()
    }

    private var asked: Asked? = null

    private val _shown = MutableStateFlow<Map<PenPalPictures.Student, ImageBitmap>>(emptyMap())

    /** The students' own pictures, as they come; nobody without one is in it. */
    val shown: StateFlow<Map<PenPalPictures.Student, ImageBitmap>> = _shown.asStateFlow()

    /** Asks for [student]'s picture unless it was asked for; from the main thread, as a row comes on screen. */
    fun load(student: PenPalPictures.Student) {
        val signIn = signIn()
        val asked = asked?.takeIf { it.signIn === signIn } ?: Asked(signIn).also {
            asked = it
            _shown.value = emptyMap()
        }
        if (!asked.students.add(student)) return
        viewModelScope.launch {
            pictures.of(student, signIn, asked.visit).collect { picture ->
                if (signIn.isCurrent) _shown.update { if (picture == null) it - student else it + (student to picture) }
            }
        }
    }
}
