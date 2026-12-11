package org.ntust.app.tigerduck.appicon

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.core.content.pm.ShortcutManagerCompat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.library.LibraryQrShortcut
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The library QR shortcut labelled in the language the app's screens show when it is published,
 * by the publisher the app runs ([ShortcutRepublisher.publishing]): on Android 13+ the language
 * picked for the app, in the app or in the phone's Settings, which the app does not copy into its
 * own setting; below 13, the app's own setting.
 */
@RunWith(RobolectricTestRunner::class)
abstract class ShortcutLabelsCase {

    protected val context: Context = RuntimeEnvironment.getApplication()
    protected lateinit var prefs: AppPreferences

    @Before
    fun setUp() {
        context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = AppPreferences(context)
        ShortcutManagerCompat.removeAllDynamicShortcuts(context)
    }

    protected fun title(locale: Locale): String =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            .getString(R.string.library_virtual_pass_title)

    protected fun label(): String =
        ShortcutManagerCompat.getDynamicShortcuts(context).single { it.id == LibraryQrShortcut.ID }.shortLabel.toString()
}

@OptIn(ExperimentalCoroutinesApi::class)
@Config(sdk = [33], application = Application::class)
class ShortcutLabelsTest : ShortcutLabelsCase() {

    @Test
    fun `a language picked for the app in the phone's Settings relabels the shortcut while the process lives`() =
        runTest(UnconfinedTestDispatcher()) {
            val english = title(Locale.ENGLISH)
            val chinese = title(Locale.TAIWAN)
            assertNotEquals(english, chinese)
            val perApp = context.getSystemService(LocaleManager::class.java)
            prefs.appLanguage = "en"
            perApp.applicationLocales = LocaleList.forLanguageTags("en")
            val shortcut = ShortcutRepublisher(backgroundScope, ShortcutRepublisher.publishing(context, prefs))

            shortcut.request()
            runCurrent()
            assertEquals(english, label())

            // The phone's per-app language Settings, the app's own setting left as it was.
            perApp.applicationLocales = LocaleList.forLanguageTags("zh-Hant-TW")
            shortcut.request()
            runCurrent()
            assertEquals(chinese, label())
        }
}

/** Below Android 13 the app's own setting decides, as AppCompat applies it to the Activities alone. */
@OptIn(ExperimentalCoroutinesApi::class)
@Config(sdk = [30], application = Application::class)
class ShortcutLabelsBeforeApi33Test : ShortcutLabelsCase() {

    @Test
    fun `the app's own language labels the shortcut, whatever the phone's`() = runTest(UnconfinedTestDispatcher()) {
        prefs.appLanguage = "zh-Hant"
        val shortcut = ShortcutRepublisher(backgroundScope, ShortcutRepublisher.publishing(context, prefs))

        shortcut.request()
        runCurrent()

        assertEquals(title(Locale.forLanguageTag("zh-Hant-TW")), label())
    }
}
