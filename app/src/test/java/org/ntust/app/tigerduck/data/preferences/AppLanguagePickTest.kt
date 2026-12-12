package org.ntust.app.tigerduck.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The language picked for the app in the phone's own Settings, as the app's setting takes it
 * (#843, [AppLanguageManager.settingForPick]): the row the app's own picker would select for it,
 * "Follow system" for none, and no change while the setting already stands for the pick, which
 * is how an in-app pick, read back, is not written again.
 */
class AppLanguagePickTest {

    /** The tags `locales_config` lists today, which the app's picker offers. */
    private val offered = listOf(
        "bg", "bn", "ca", "cs", "da", "de", "el", "en", "en-AU", "en-CA", "en-GB", "en-IN", "es", "es-MX",
        "et", "fi", "fil", "fr", "fr-CA", "gu", "hi", "hr", "hu", "in", "is", "it", "ja", "kk", "kn", "ko",
        "lt", "lv", "ml", "mr", "ms", "nb", "nl", "no", "pa", "pl", "pt", "pt-BR", "pt-PT", "ro", "ru",
        "sk", "sl", "sr", "sv", "ta", "te", "th", "tr", "uk", "vi", "yue-HK", "zh-CN", "zh-HK", "zh-MO",
        "zh-SG", "zh-TW",
    )
    private var offeredReads = 0

    private fun pick(picked: String, setting: String = AppLanguageManager.SYSTEM): String? =
        AppLanguageManager.settingForPick(picked, setting) {
            offeredReads++
            offered
        }

    // --- a pick in the phone's Settings becomes the setting ---------------------

    @Test
    fun `a pick of a language the picker offers is that row`() {
        assertEquals("ja", pick("ja"))
        assertEquals("zh-TW", pick("zh-TW", setting = "en"))
        assertEquals("pt-BR", pick("pt-BR"))
        assertEquals("en-GB", pick("en-GB", setting = "en"))
    }

    @Test
    fun `the phone's own tags, with a script, a region or extensions, find the picker's row`() {
        // Android's Settings hands over its own locale, as zh-Hant-TW for 中文（台灣）.
        assertEquals("zh-TW", pick("zh-Hant-TW", setting = "en"))
        assertEquals("zh-HK", pick("zh-Hant-HK"))
        assertEquals("zh-CN", pick("zh-Hans-CN"))
        assertEquals("zh-SG", pick("zh-Hans-SG"))
        assertEquals("yue-HK", pick("yue-Hant-HK"))
        assertEquals("de", pick("de-DE"))
        assertEquals("en", pick("en-US"))
        assertEquals("fr", pick("fr-FR-u-mu-celsius"))
        assertEquals("es", pick("es-419"))
        assertEquals("pt", pick("pt-AO"))
        assertEquals("nb", pick("nb-NO"))
        // Indonesian: the picker's row is the old code.
        assertEquals("in", pick("id-ID"))
        assertEquals("in", pick("in"))
    }

    @Test
    fun `Chinese by script alone takes the row apply() reads that script as`() {
        assertEquals("zh-TW", pick("zh-Hant"))
        assertEquals("zh-CN", pick("zh-Hans"))
        assertEquals("zh-CN", pick("zh"))
        assertEquals("zh-TW", pick("zh-Hant-US"))
        // Simplified in Hong Kong is not the Traditional zh-HK row.
        assertEquals("zh-CN", pick("zh-Hans-HK"))
    }

    @Test
    fun `the first of several picked languages is the one`() {
        assertEquals("fr-CA", pick("fr-CA,fr"))
    }

    @Test
    fun `a pick of none is follow system`() {
        assertEquals(AppLanguageManager.SYSTEM, pick("", setting = "ja"))
        assertEquals(AppLanguageManager.SYSTEM, pick("", setting = "zh-Hant"))
    }

    @Test
    fun `a pick the picker has no row for is follow system, as a language no longer shipped reads`() {
        assertEquals(AppLanguageManager.SYSTEM, pick("sw-KE", setting = "en"))
        assertEquals(AppLanguageManager.SYSTEM, pick("ar-EG", setting = "en"))
        assertNull(pick("sw-KE"))
    }

    // --- no write while the setting already stands for the pick ----------------

    @Test
    fun `the setting's own pick, read back, changes nothing, and reads no locale list`() {
        // What apply() sets for each setting, which the in-app picker makes.
        assertNull(pick("", setting = AppLanguageManager.SYSTEM))
        assertNull(pick("ja", setting = "ja"))
        assertNull(pick("zh-TW", setting = "zh-TW"))
        assertNull(pick("zh-Hant-TW", setting = "zh-Hant"))
        assertNull(pick("zh-Hans-CN", setting = "zh-Hans"))
        assertNull(pick("yue-HK", setting = "yue-HK"))
        assertEquals(0, offeredReads)
    }

    @Test
    fun `a pick the picker shows as the setting's row changes nothing`() {
        assertNull(pick("zh-Hant-TW", setting = "zh-TW"))
        assertNull(pick("de-DE", setting = "de"))
        // A region the picker has no row of its own for is its language's row.
        assertNull(pick("en-US", setting = "en"))
    }

    @Test
    fun `a stored language no longer shipped reads as follow system, so none picked changes nothing`() {
        assertNull(pick("", setting = "ar-EG"))
    }

    @Test
    fun `with no list of rows to read, a pick changes nothing`() {
        assertNull(AppLanguageManager.settingForPick("ja", "en") { emptyList() })
    }
}
