package org.ntust.app.tigerduck.ui.screen.whatsnew

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Release420PagesTest {

    @Test
    fun `4_2_0's pages are pairing, a pen pal's switches, then Share and Export`() {
        assertEquals(
            listOf("pen-pals", "pen-pal-sharing", "share-and-export"),
            release420Pages(hasPenPals = true).map { it.id },
        )
    }

    @Test
    fun `a build without pen pals has no 4_2_0 pages`() {
        assertTrue(release420Pages(hasPenPals = false).isEmpty())
    }

    @Test
    fun `every page has copy in both languages`() {
        for (page in release420Pages(hasPenPals = true)) {
            val feature = page as WhatsNewPage.Feature
            for (lang in WhatsNewLanguage.entries) {
                assertTrue(page.id, feature.title.resolve(lang).isNotBlank())
                assertTrue(page.id, feature.body.resolve(lang).isNotBlank())
            }
        }
    }

    @Test
    fun `the pages say pen pals, never friends`() {
        for (page in release420Pages(hasPenPals = true)) {
            val feature = page as WhatsNewPage.Feature
            for (lang in WhatsNewLanguage.entries) {
                val text = feature.title.resolve(lang) + feature.body.resolve(lang)
                assertFalse(text, text.contains("friend", ignoreCase = true) || text.contains("朋友") || text.contains("好友"))
            }
        }
    }

    @Test
    fun `a pen pal's switches are behind the info button, and a rename is a tap on the name`() {
        val page = penPalSharingPage()
        assertTrue(page.body.zhHant, page.body.zhHant.contains("資訊按鈕") && page.body.zhHant.contains("點筆友的名字可以改暱稱"))
        assertTrue(page.body.en, page.body.en.contains("info button") && page.body.en.contains("Tap their name to rename them"))
        // The switches are what the pen pal may see of the student's own, not theirs.
        assertFalse(page.body.en, page.body.en.contains("turn their"))
    }

    @Test
    fun `the Share and export page names both menu items as the app does`() {
        val page = shareAndExportPage()
        assertTrue(page.body.zhHant, page.body.zhHant.contains("「分享課表」") && page.body.zhHant.contains("「匯出課表」"))
        assertTrue(page.body.en, page.body.en.contains("Share class table") && page.body.en.contains("Export class table"))
    }
}
