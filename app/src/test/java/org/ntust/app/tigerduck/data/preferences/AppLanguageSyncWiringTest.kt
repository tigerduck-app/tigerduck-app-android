package org.ntust.app.tigerduck.data.preferences

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where [AppLanguageSync] is called, which the classes that cannot be built in a JVM test (the
 * Application, AppState) must keep doing: at launch before anything reads the setting, at every
 * configuration change before the language's listeners hear of it, and AppState's row following
 * the setting. Read from the source, as `SyncWiringTest` does.
 */
class AppLanguageSyncWiringTest {

    private fun source(rel: String): String {
        val path = "src/main/java/org/ntust/app/tigerduck/$rel"
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).let { if (it.isFile) return it.readText() }
            File(dir, "app/$path").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $path from ${File("").absolutePath}")
    }

    /** The body of [name] in [text], up to the next member at its indent. */
    private fun body(text: String, name: String): String {
        val start = text.indexOf(name)
        assertTrue("no $name", start >= 0)
        return text.substring(start, text.indexOf("\n    }\n", start))
    }

    private fun assertInOrder(body: String, vararg calls: String) {
        val at = calls.map { call -> body.indexOf(call).also { assertTrue("no $call in\n$body", it >= 0) } }
        assertTrue("out of order: ${calls.toList()}", at == at.sorted())
    }

    @Test
    fun `the setting takes the pick at launch, before the channels and the language's listeners read it`() {
        val onCreate = body(source("TigerDuckApp.kt"), "override fun onCreate()")
        assertInOrder(onCreate, "appLanguageSync.atLaunch()", "notificationChannels.register()", "uiLanguage.onLocales(")
        assertTrue("the launch applies the setting over the pick again", "AppLanguageManager.apply(" !in onCreate)
    }

    @Test
    fun `a configuration change takes the pick before the language's listeners hear of it`() {
        val changed = body(source("TigerDuckApp.kt"), "override fun onConfigurationChanged(")
        assertInOrder(changed, "appLanguageSync.onConfigurationChanged()", "uiLanguage.onLocales(")
    }

    /** AppCompat's own call needs an Activity's delegate on API 33+, and there is none at launch. */
    @Test
    fun `the system is told of a setting it never got through the framework, with no Activity`() {
        val sync = source("data/preferences/AppLanguageSync.kt")
        assertTrue("AppLanguageSync no longer tells the framework", "manager.setApplicationLocales(LocaleList.forLanguageTags(tags))" in sync)
    }

    @Test
    fun `the language row follows the setting, whoever changed it`() {
        assertTrue(
            "AppState no longer follows the setting",
            "prefs.appLanguageChanged.collect { appLanguageState = prefs.appLanguage }" in source("ui/AppState.kt"),
        )
    }
}
