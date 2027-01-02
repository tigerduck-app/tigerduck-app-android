package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.moodle.MoodleOpenedPicture
import org.ntust.app.tigerduck.data.moodle.PenPalPictures
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/** The picture on a pen pal's page: the one they uploaded to Moodle, and its large size to open full screen. */
@HiltViewModel
class PenPalPictureViewModel internal constructor(
    /** The pen pal's pairing id. */
    private val id: String,
    private val tables: StateFlow<ImportedClassTables>,
    private val pictures: PenPalPictures,
    /** The sign-in a picture is asked for under, read as it is. */
    private val signIn: () -> SignIn,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(savedState: SavedStateHandle, store: ImportedClassTableStore, pictures: PenPalPictures, sessions: AccountSessions) :
        this(savedState.get<String>(PenPalRoutes.ARG_ID).orEmpty(), store.tables, pictures, { sessions.school.current })

    /** The pen pal's own picture; null for one without, whose initials the page shows. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val picture: StateFlow<ImageBitmap?> = tables.map(::studentIn).distinctUntilChanged()
        .transformLatest { student ->
            emit(null)
            if (student != null) emitAll(pictures.of(student, signIn()))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _isOpening = MutableStateFlow(false)

    /** Whether the picture is getting ready to open. */
    val isOpening: StateFlow<Boolean> = _isOpening.asStateFlow()

    /** The picture to open full screen, titled with the pen pal's school name; null when there is none, or while one is getting ready. */
    suspend fun open(): MoodleOpenedPicture? {
        val student = studentIn(tables.value) ?: return null
        if (!_isOpening.compareAndSet(expect = false, update = true)) return null
        return try {
            pictures.open(student, personIn(tables.value)?.penPal?.name ?: student.studentId, signIn())
        } finally {
            _isOpening.value = false
        }
    }

    private fun personIn(tables: ImportedClassTables) = tables.people.firstOrNull { it.id == id }

    private fun studentIn(tables: ImportedClassTables): PenPalPictures.Student? {
        val person = personIn(tables) ?: return null
        val penPal = person.penPal ?: return null
        return PenPalPictures.Student(person.studentId ?: return null, penPal.moodleUserId)
    }
}
