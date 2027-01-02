package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What one player leaves the next: the phone's to libVLC's, or the same one's on a screen made again. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaResumeTest {
    private val decoder = SoftwarePlayerTest.FakeDecoder()
    private val resume = Resume(0, true).apply { wasShown = true }

    private fun player(vararg events: SoftwareDecoder.Event) =
        SoftwarePlayer(Looper.getMainLooper(), decoder, 4_000, true, HeardAlone(RuntimeEnvironment.getApplication())).apply {
            prepare()
            listOf(SoftwareDecoder.Event.Length(10_000), SoftwareDecoder.Event.Ready, *events).forEach(decoder.tell)
            shadowOf(Looper.getMainLooper()).idle()
        }

    @Test
    fun `one that plays is played on from where it stood`() {
        resume.keep(player())
        assertTrue(resume.playing)
        assertEquals(4_000, resume.at)
    }

    @Test
    fun `one at its end waits at the start, where its Play button would take it`() {
        resume.keep(player(SoftwareDecoder.Event.Ended))
        assertFalse(resume.playing)
        assertEquals(0, resume.at)
    }
}
