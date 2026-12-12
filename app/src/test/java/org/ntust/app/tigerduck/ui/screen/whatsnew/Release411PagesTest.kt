package org.ntust.app.tigerduck.ui.screen.whatsnew

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Release411PagesTest {

    @Test
    fun `4_1_1's pages are mail flags, the class table's long presses, then notification settings`() {
        assertEquals(
            listOf("mail-flag", "class-table-long-press", "notification-settings"),
            release411Pages(hasPush = true).map { it.id },
        )
    }

    @Test
    fun `without push the same pages show, the last telling only of Moodle's notifications`() {
        assertEquals(release411Pages(hasPush = true).map { it.id }, release411Pages(hasPush = false).map { it.id })
        val withoutPush = notificationSettingsPage(hasPush = false)
        for (lang in WhatsNewLanguage.entries) {
            val text = withoutPush.title.resolve(lang) + withoutPush.body.resolve(lang)
            assertFalse(text, text.contains("push", ignoreCase = true) || text.contains("推播") || text.contains("公告"))
            assertTrue(text, text.contains("Moodle"))
        }
    }

    @Test
    fun `every page has copy in both languages`() {
        for (hasPush in listOf(true, false)) for (page in release411Pages(hasPush)) {
            val feature = page as WhatsNewPage.Feature
            for (lang in WhatsNewLanguage.entries) {
                assertTrue(page.id, feature.title.resolve(lang).isNotBlank())
                assertTrue(page.id, feature.body.resolve(lang).isNotBlank())
            }
        }
    }

    @Test
    fun `the mail page says flag the way the app does, never 插旗`() {
        val page = mailFlagPage()
        val zh = page.title.zhHant + page.body.zhHant
        assertTrue(zh, zh.contains("加上旗標"))
        assertFalse(zh, zh.contains("插旗"))
    }
}
