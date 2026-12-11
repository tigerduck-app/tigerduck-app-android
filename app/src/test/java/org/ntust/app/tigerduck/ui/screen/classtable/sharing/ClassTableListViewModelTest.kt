package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.penpal.quietListEdits
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/** The Class tables list's own row starts its rename from the own nickname as stored, never before it is read. */
class ClassTableListViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val store = ImportedClassTableStore({ ImportedClassTableStore.fileIn(JvmContext()) }, { "B11300000" }, Dispatchers.Unconfined)
    private val nickname = MutableSharedFlow<String>(replay = 1)
    private val signIn = SignInSeries().current

    private val viewModel by lazy {
        ClassTableListViewModel(store, quietListEdits(store), MutableStateFlow(false), nickname, { signIn })
    }

    @Test
    fun `the own nickname is unknown until read, so no rename starts from a blank one`() {
        assertNull(viewModel.ownNickname.value)

        nickname.tryEmit("小我")

        assertEquals("小我", viewModel.ownNickname.value)
    }
}
