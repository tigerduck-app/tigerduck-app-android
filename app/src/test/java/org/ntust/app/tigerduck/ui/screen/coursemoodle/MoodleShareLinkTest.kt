package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import androidx.core.content.IntentCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The share sheet's text for a Moodle link never carries a token, whatever the caller handed it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleShareLinkTest {

    private val started = mutableListOf<Intent>()
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun startActivity(intent: Intent) {
            started += intent
        }
    }

    private fun sharedText(url: String): String? {
        shareMoodleLink(context, "a.pdf", url)
        val send = IntentCompat.getParcelableExtra(started.single(), Intent.EXTRA_INTENT, Intent::class.java)
        return send?.getStringExtra(Intent.EXTRA_TEXT)
    }

    @Test
    fun `a token-bearing Moodle address is shared without its token`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            sharedText("https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/a.pdf?token=secret"),
        )
    }

    @Test
    fun `another site's link is shared as it is`() {
        assertEquals("https://example.com/notes", sharedText("https://example.com/notes"))
    }
}
