package org.ntust.app.tigerduck.ui

import android.app.Application
import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LaunchOrSayTest {

    private class Launcher(private val answered: Boolean) : ActivityResultLauncher<String>() {
        var launched: String? = null
        override val contract: ActivityResultContract<String, *> = ActivityResultContracts.GetContent()
        override fun launch(input: String, options: ActivityOptionsCompat?) {
            if (!answered) throw ActivityNotFoundException()
            launched = input
        }
        override fun unregister() = Unit
    }

    private val context: Application = RuntimeEnvironment.getApplication()

    @Test
    fun `a phone with no app to pick with is told so, and the app stays open`() {
        Launcher(answered = false).launchOrSay(context, "image/*", R.string.browser_download_no_app)
        assertEquals(context.getString(R.string.browser_download_no_app), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `any other phone opens the picker, and nothing is said`() {
        val launcher = Launcher(answered = true)
        launcher.launchOrSay(context, "image/*", R.string.browser_download_no_app)
        assertEquals("image/*", launcher.launched)
        assertEquals(0, ShadowToast.shownToastCount())
    }
}
