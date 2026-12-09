package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.PasswordSentFailure
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A failure after the stored password went out is final for the retry ([PasswordSentFailure]),
 * and the reader is told what failed, never the wrapper's name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class MoodlePasswordSentErrorTextTest {

    private val resources = RuntimeEnvironment.getApplication().resources

    @Test
    fun `a 5xx after the password went out reads as the 5xx`() {
        val text = moodleErrorText(resources, PasswordSentFailure(MoodleWebserviceError.HttpStatus(503)))
        assertEquals(resources.getString(R.string.error_moodle_http_status_format, 503), text)
        assertFalse(text, "PasswordSentFailure" in text)
    }

    @Test
    fun `maintenance after the password went out reads as maintenance`() {
        assertEquals(
            resources.getString(R.string.error_moodle_site_maintenance),
            moodleErrorText(resources, PasswordSentFailure(MoodleWebserviceError.SiteMaintenance())),
        )
    }
}
