package org.ntust.app.tigerduck.data.preferences

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The app's language setting and the per-app locale kept one (#843): on API 33+ a language picked
 * in the phone's own Settings becomes the setting, at launch and at each configuration change, and
 * an in-app pick read back writes nothing, so the two never chase each other. Below API 33 there is
 * no per-app locale, and the setting is applied at launch as it always was.
 */
class AppLanguageSyncTest {

    private lateinit var prefs: AppPreferences

    /** The per-app locale's tags, as `LocaleManager.applicationLocales` gives them; null when unread. */
    private var picked: String? = ""
    private val applied = mutableListOf<String>()

    /** What the sync told the framework itself, with no Activity (`LocaleManager.setApplicationLocales`). */
    private val told = mutableListOf<String>()
    private var mayTell = true
    private var changes = 0
    private val listening = CoroutineScope(Dispatchers.Unconfined)

    private val offered = listOf("en", "en-GB", "ja", "zh-CN", "zh-HK", "zh-TW")

    private fun sync(sdkInt: Int) = AppLanguageSync(
        prefs = prefs,
        sdkInt = sdkInt,
        picked = { picked },
        offered = { offered },
        apply = { language ->
            applied += language
            // As the framework does: the in-app setting becomes the per-app locale.
            picked = AppLanguageManager.resolveExplicitLocale(language)?.toLanguageTag().orEmpty()
        },
        tell = { tags ->
            mayTell.also {
                if (it) {
                    told += tags
                    picked = tags
                }
            }
        },
    )

    @Before
    fun setUp() {
        val context = JvmContext()
        context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = AppPreferences(context)
        listening.launch { prefs.appLanguageChanged.collect { changes++ } }
    }

    @After
    fun tearDown() = listening.cancel()

    @Test
    fun `on API 33 and up, a language picked in the phone's Settings is the setting from launch`() {
        prefs.appLanguage = "en"
        changes = 0
        picked = "zh-Hant-TW"

        sync(sdkInt = 33).atLaunch()

        assertEquals("zh-TW", prefs.appLanguage)
        assertEquals("one change, for what follows the setting", 1, changes)
        assertEquals("nothing pushed back over the pick", emptyList<String>(), applied)
    }

    @Test
    fun `on API 33 and up, a pick made while the app runs arrives as a configuration change`() {
        val sync = sync(sdkInt = 34)
        sync.atLaunch()
        assertEquals(AppLanguageManager.SYSTEM, prefs.appLanguage)

        picked = "ja-JP"
        sync.onConfigurationChanged()
        assertEquals("ja", prefs.appLanguage)

        // "System default" in the phone's Settings.
        picked = ""
        sync.onConfigurationChanged()
        assertEquals(AppLanguageManager.SYSTEM, prefs.appLanguage)
        assertEquals(2, changes)
    }

    @Test
    fun `an in-app pick, read back at the configuration change it makes, writes nothing`() {
        val sync = sync(sdkInt = 33)
        // AppState's setter: the setting, then the per-app locale.
        prefs.appLanguage = "zh-Hant"
        picked = "zh-Hant-TW"
        changes = 0

        sync.onConfigurationChanged()
        // A rotation, a dark-mode switch: configuration changes too.
        sync.onConfigurationChanged()

        assertEquals("zh-Hant", prefs.appLanguage)
        assertEquals(0, changes)
    }

    /**
     * An explicit pick made below API 33 lived in the setting alone: AppCompat applied it to the
     * Activities, and the app keeps no AppCompat locale store. After an upgrade to 13 the per-app
     * locale starts empty, which must not read as "System default" picked in the phone's Settings.
     */
    @Test
    fun `the first launch on API 33 keeps an explicit setting the system never got, and tells the system`() {
        prefs.appLanguage = "zh-Hant"
        changes = 0
        val sync = sync(sdkInt = 33)

        sync.atLaunch()

        assertEquals("zh-Hant", prefs.appLanguage)
        assertEquals(listOf("zh-Hant-TW"), told)
        assertEquals(0, changes)
        assertEquals(true, prefs.perAppLocale.adopted)
        assertEquals("nothing through AppCompat, which needs an Activity", emptyList<String>(), applied)

        // The configuration change that telling makes, and a rotation after it: no loop.
        sync.onConfigurationChanged()
        sync.onConfigurationChanged()
        assertEquals(listOf("zh-Hant-TW"), told)
        assertEquals("zh-Hant", prefs.appLanguage)
        assertEquals(0, changes)
    }

    @Test
    fun `once the per-app locale is the source, none picked in the phone's Settings is follow system`() {
        prefs.appLanguage = "ja"
        val sync = sync(sdkInt = 33)
        sync.atLaunch()
        changes = 0

        // "System default" in the phone's Settings, while the app runs, and at a later launch.
        picked = ""
        sync.onConfigurationChanged()
        assertEquals(AppLanguageManager.SYSTEM, prefs.appLanguage)

        prefs.appLanguage = "ja"
        sync(sdkInt = 33).atLaunch()
        assertEquals(AppLanguageManager.SYSTEM, prefs.appLanguage)
        assertEquals(listOf("ja"), told)
    }

    @Test
    fun `a first launch on API 33 that cannot tell the system keeps the setting, and tries again`() {
        prefs.appLanguage = "ja"
        mayTell = false
        sync(sdkInt = 33).atLaunch()
        assertEquals("ja", prefs.appLanguage)
        assertEquals(false, prefs.perAppLocale.adopted)

        mayTell = true
        sync(sdkInt = 33).atLaunch()
        assertEquals("ja", prefs.appLanguage)
        assertEquals(listOf("ja"), told)
        assertEquals(true, prefs.perAppLocale.adopted)
    }

    @Test
    fun `a first launch with none to keep, or with a pick of the phone's, tells the system nothing`() {
        sync(sdkInt = 33).atLaunch()
        assertEquals(true, prefs.perAppLocale.adopted)

        prefs.perAppLocale.adopted = false
        prefs.appLanguage = "en"
        picked = "ja-JP"
        sync(sdkInt = 33).atLaunch()
        assertEquals("ja", prefs.appLanguage)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun `below API 33 nothing is marked, so the first launch on 33 still keeps the setting`() {
        prefs.appLanguage = "ja"
        sync(sdkInt = 32).atLaunch()
        assertEquals(false, prefs.perAppLocale.adopted)
    }

    @Test
    fun `an unread per-app locale changes nothing`() {
        prefs.appLanguage = "en"
        changes = 0
        picked = null

        sync(sdkInt = 33).run {
            atLaunch()
            onConfigurationChanged()
        }

        assertEquals("en", prefs.appLanguage)
        assertEquals(0, changes)
        assertEquals(emptyList<String>(), told)
        assertEquals(false, prefs.perAppLocale.adopted)
    }

    @Test
    fun `below API 33 the setting is applied at launch, and a configuration change reads nothing`() {
        prefs.appLanguage = "ja"
        picked = "zh-TW"
        val sync = sync(sdkInt = 32)

        sync.atLaunch()
        sync.onConfigurationChanged()

        assertEquals(listOf("ja"), applied)
        assertEquals("ja", prefs.appLanguage)
    }
}
