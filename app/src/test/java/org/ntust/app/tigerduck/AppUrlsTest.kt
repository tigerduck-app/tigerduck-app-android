package org.ntust.app.tigerduck

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The user guide opens in the app's language, on this build's steps (#981). */
class AppUrlsTest {

    private fun guide(tag: String, platform: String = "android") = AppUrls.userGuide(Locale.forLanguageTag(tag), platform)

    @Test
    fun `Traditional Chinese gets the guide's own language`() {
        listOf("zh-Hant-TW", "zh-TW", "zh-HK", "zh-Hant").forEach {
            assertEquals(it, "https://wiki.tigerduck.app/?platform=android", guide(it))
        }
    }

    @Test
    fun `Simplified Chinese gets its page`() {
        listOf("zh-Hans-CN", "zh-CN", "zh-Hans").forEach {
            assertEquals(it, "https://wiki.tigerduck.app/zh-Hans/?platform=android", guide(it))
        }
    }

    @Test
    fun `any other language gets the English one`() {
        listOf("en", "ja", "id", "de-AT").forEach {
            assertEquals(it, "https://wiki.tigerduck.app/en/?platform=android", guide(it))
        }
    }

    @Test
    fun `the F-Droid build asks for its own steps`() {
        assertEquals("https://wiki.tigerduck.app/?platform=fdroid", guide("zh-TW", platform = "fdroid"))
    }
}
