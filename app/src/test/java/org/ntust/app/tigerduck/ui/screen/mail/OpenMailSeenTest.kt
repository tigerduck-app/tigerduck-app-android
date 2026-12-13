package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.MailChange
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.openSignIn

/** The open mail's read state as marks on it overlap (#840). */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenMailSeenTest {
    private val signIn = openSignIn()
    private val feed = MutableSharedFlow<MailChange>(extraBufferCapacity = 64)
    private val repository = object : SchoolMailRepository by FakeSchoolMailRepository() {
        override val changes: SharedFlow<MailChange> get() = feed
    }

    /**
     * The read made as the mail opened is told, then held; the student marks it unread, which ends
     * first; the read then ends too, and must not turn the screen back to read.
     */
    @Test
    fun `an older mark that ends after a newer one does not put its state back`() = runTest(UnconfinedTestDispatcher()) {
        val shown = mutableListOf<Boolean>()
        val open = OpenMailSeen(backgroundScope, repository, "INBOX", 5, { signIn }) { _, on -> shown += on }
        val readHeld = CompletableDeferred<Unit>()

        val read = launch {
            open.mark(true) {
                feed.emit(MailChange.Seen("INBOX", 5, true, signIn))
                readHeld.await()
            }
        }
        open.mark(false) { feed.emit(MailChange.Seen("INBOX", 5, false, signIn)) }
        readHeld.complete(Unit)
        read.join()

        assertEquals(false, shown.last())
    }
}
