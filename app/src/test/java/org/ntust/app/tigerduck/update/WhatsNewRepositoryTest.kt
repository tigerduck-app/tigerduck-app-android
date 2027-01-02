package org.ntust.app.tigerduck.update

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.WhatsNewContent
import org.ntust.app.tigerduck.data.model.WhatsNewSummaryItem
import org.ntust.app.tigerduck.ui.screen.whatsnew.WhatsNewIcons
import java.io.File

class WhatsNewRepositoryTest {

    private val json = """
        {
          "21": {
            "zh-Hant": { "title": "1.5.0 新功能", "highlights": ["一", "二"] },
            "en":    { "title": "What's new in 1.5.0", "highlights": ["One", "Two"] }
          }
        }
    """.trimIndent()

    private fun bodies(json: String, versionCode: Int, languageTag: String) =
        WhatsNewRepository.parse(json, versionCode, languageTag)?.items?.map { it.body }

    @Test
    fun `returns the english entry for an english language tag`() {
        val summary = WhatsNewRepository.parse(json, versionCode = 21, languageTag = "en-US")
        assertEquals("What's new in 1.5.0", summary?.title)
        assertEquals(21, summary?.versionCode)
        assertEquals(listOf("One", "Two"), bodies(json, 21, "en-US"))
    }

    @Test
    fun `returns the zh-Hant entry for a chinese language tag`() {
        assertEquals(listOf("一", "二"), bodies(json, 21, "zh-Hant-TW"))
    }

    @Test
    fun `returns the zh-Hant entry for cantonese`() {
        // `yue-HK` ships as a selectable UI language; a `zh` string prefix
        // test missed it and handed Cantonese users the English release notes.
        assertEquals(listOf("一", "二"), bodies(json, 21, "yue-HK"))
    }

    @Test
    fun `every shipped chinese locale gets the zh-Hant entry`() {
        listOf("zh-TW", "zh-CN", "zh-HK", "zh-MO", "zh-SG", "yue-HK").forEach { tag ->
            val summary = WhatsNewRepository.parse(json, versionCode = 21, languageTag = tag)
            assertEquals(tag, "1.5.0 新功能", summary?.title)
        }
    }

    @Test
    fun `falls back to english for a non-chinese non-english language tag`() {
        val summary = WhatsNewRepository.parse(json, versionCode = 21, languageTag = "ja-JP")
        assertEquals("What's new in 1.5.0", summary?.title)
    }

    @Test
    fun `a row that needs the watch shows only where the build ships the watch app`() {
        val watchJson = """
            {
              "31": {
                "en": {
                  "title": "What's new in 4.1.0",
                  "items": [
                    { "icon": "widget", "title": "Widgets", "body": "Redesigned." },
                    { "icon": "watch", "title": "Wear OS", "body": "Countdowns.", "needs": "watch" }
                  ]
                }
              }
            }
        """.trimIndent()
        assertEquals(
            listOf("Widgets", "Wear OS"),
            WhatsNewRepository.parse(watchJson, 31, "en-US", hasWatch = true)?.items?.map { it.title },
        )
        assertEquals(
            listOf("Widgets"),
            WhatsNewRepository.parse(watchJson, 31, "en-US", hasWatch = false)?.items?.map { it.title },
        )
        assertEquals(
            listOf("Widgets"),
            WhatsNewRepository.parseAll(watchJson, "en-US", hasWatch = false)[31]?.items?.map { it.title },
        )
    }

    @Test
    fun `a row that needs Google Play shows only on the Google Play build`() {
        val playJson = """
            {
              "32": {
                "en": {
                  "title": "What's new in 4.1.1",
                  "items": [
                    { "icon": "notification", "title": "Moodle", "body": "In the app." },
                    { "icon": "bug", "title": "Crash reports", "body": "Sent to us.", "needs": "google_play" }
                  ]
                }
              }
            }
        """.trimIndent()
        assertEquals(
            listOf("Moodle", "Crash reports"),
            WhatsNewRepository.parse(playJson, 32, "en-US", onGooglePlay = true)?.items?.map { it.title },
        )
        assertEquals(
            listOf("Moodle"),
            WhatsNewRepository.parse(playJson, 32, "en-US", onGooglePlay = false)?.items?.map { it.title },
        )
        assertEquals(
            listOf("Moodle"),
            WhatsNewRepository.parseAll(playJson, "en-US", onGooglePlay = false)[32]?.items?.map { it.title },
        )
    }

    @Test
    fun `the shipped 4_1_1 summary keeps bulletin push and crash reports to Google Play`() {
        val shipped = File("src/main/assets/whatsnew.json").readText()
        for (tag in listOf("en-US", "zh-Hant-TW")) {
            assertEquals(
                listOf("mail", "classtable", "home", "notification", "grades", "announcement", "bug", "sync", "sparkles"),
                WhatsNewRepository.parse(shipped, 32, tag, onGooglePlay = true)?.items?.map { it.icon },
            )
            val fdroid = WhatsNewRepository.parse(shipped, 32, tag, onGooglePlay = false)?.items.orEmpty()
            assertEquals(listOf("mail", "classtable", "home", "notification", "grades", "sync", "sparkles"), fdroid.map { it.icon })
            for (row in fdroid) {
                val text = "${row.title} ${row.body}"
                assertFalse(text, listOf("push", "crash", "推播", "當機").any { text.contains(it, ignoreCase = true) })
            }
        }
    }

    @Test
    fun `the shipped 4_2_0 summary keeps pen pals, sync and the watch to Google Play`() {
        val shipped = File("src/main/assets/whatsnew.json").readText()
        for (tag in listOf("en-US", "zh-Hant-TW")) {
            val play = WhatsNewRepository.parse(shipped, 33, tag, onGooglePlay = true)?.items.orEmpty()
            val everyBuild = listOf("layout", "grades", "home", "search", "privacy", "settings", "classtable", "mail", "notification")
            assertEquals(listOf("qr", "privacy", "share", "announcement") + everyBuild + listOf("sync", "sparkles"), play.map { it.icon })
            for (row in play) {
                val text = "${row.title} ${row.body}"
                assertFalse(text, text.contains("friend", ignoreCase = true) || text.contains("朋友") || text.contains("好友"))
            }
            val fdroid = WhatsNewRepository.parse(shipped, 33, tag, onGooglePlay = false)?.items.orEmpty()
            assertEquals(everyBuild + "sparkles", fdroid.map { it.icon })
            for (row in fdroid) {
                val text = "${row.title} ${row.body}"
                assertFalse(text, listOf("pen pal", "筆友", "TigerSync", "QR", "同步", "watch", "手錶", "push", "推播").any { text.contains(it, ignoreCase = true) })
            }
        }
    }

    @Test
    fun `the shipped 4_3_0 summary keeps pen pals, the scan, sync and the watch to Google Play`() {
        val shipped = File("src/main/assets/whatsnew.json").readText()
        for (tag in listOf("en-US", "zh-Hant-TW")) {
            val play = WhatsNewRepository.parse(shipped, 34, tag, hasWatch = true, onGooglePlay = true)?.items.orEmpty()
            assertEquals(
                listOf("notification", "people", "qr", "home", "grades", "classtable", "classroom", "search", "mail", "scan", "files") +
                    listOf("sync", "swipe", "theme", "language", "watch", "sparkles"),
                play.map { it.icon },
            )
            assertTrue(play.all { WhatsNewIcons.knows(it.icon.orEmpty()) })
            for (row in play) {
                val text = "${row.title} ${row.body}"
                assertFalse(text, text.contains("friend", ignoreCase = true) || text.contains("朋友") || text.contains("好友"))
            }
            val fdroid = WhatsNewRepository.parse(shipped, 34, tag, hasWatch = false, onGooglePlay = false)?.items.orEmpty()
            assertEquals(play.map { it.icon } - setOf("people", "qr", "scan", "sync", "watch"), fdroid.map { it.icon })
            for (row in fdroid) {
                val text = "${row.title} ${row.body}"
                assertFalse(
                    text,
                    listOf("pen pal", "筆友", "TigerSync", "QR", "同步", "watch", "手錶", "push", "推播", "scan", "掃描")
                        .any { text.contains(it, ignoreCase = true) },
                )
            }
        }
    }

    @Test
    fun `the shipped 4_1_0 summary names the watch only in rows that need it`() {
        val shipped = File("src/main/assets/whatsnew.json").readText()
        for (tag in listOf("en-US", "zh-Hant-TW")) {
            val rows = WhatsNewRepository.parse(shipped, 31, tag, hasWatch = false)?.items.orEmpty()
            assertTrue(rows.isNotEmpty())
            for (row in rows) {
                val text = "${row.title} ${row.body}"
                assertFalse(text, text.contains("watch", ignoreCase = true) || text.contains("Wear OS") || text.contains("手錶"))
            }
        }
    }

    @Test
    fun `returns null when no entry exists for the version`() {
        assertNull(WhatsNewRepository.parse(json, versionCode = 99, languageTag = "en-US"))
    }

    @Test
    fun `returns null for malformed json`() {
        assertNull(WhatsNewRepository.parse("{ not json", versionCode = 21, languageTag = "en-US"))
        assertTrue(WhatsNewRepository.parseAll("{ not json", languageTag = "en-US").isEmpty())
    }

    @Test
    fun `a malformed version entry drops only that version`() {
        val mixed = """
            {
              "27": { "en": { "title": "Good", "highlights": ["One"] } },
              "28": { "en": { "title": "Broken", "items": { "title": "not a list" } } }
            }
        """.trimIndent()
        val summaries = WhatsNewRepository.parseAll(mixed, languageTag = "en-US")
        assertEquals(setOf(27), summaries.keys)
        assertEquals("Good", summaries[27]?.title)
    }

    @Test
    fun `a json root that is not an object is empty`() {
        assertTrue(WhatsNewRepository.parseAll("[1, 2]", languageTag = "en-US").isEmpty())
    }

    /**
     * The runtime parse forgives a malformed entry by dropping it, which
     * would let a broken release note ship silently. This decodes the shipped
     * asset strictly instead, so the mistake fails the build.
     */
    @Test
    fun `the shipped whatsnew json decodes strictly and every version has a summary in both languages`() {
        val json = File("src/main/assets/whatsnew.json").readText()
        val type = object : TypeToken<Map<String, Map<String, WhatsNewContent>>>() {}.type
        val strict: Map<String, Map<String, WhatsNewContent>> = Gson().fromJson(json, type)
        assertNotNull(strict)
        val versions = strict.keys.map { key ->
            key.toIntOrNull() ?: throw AssertionError("version key \"$key\" is not a versionCode")
        }.toSet()
        assertEquals(versions, WhatsNewRepository.parseAll(json, languageTag = "en").keys)
        assertEquals(versions, WhatsNewRepository.parseAll(json, languageTag = "zh-Hant-TW").keys)
    }

    @Test
    fun `every icon the shipped whatsnew json names has a glyph of its own`() {
        val json = File("src/main/assets/whatsnew.json").readText()
        val unknown = listOf("en", "zh-Hant-TW").flatMap { tag ->
            WhatsNewRepository.parseAll(json, languageTag = tag).values.flatMap { summary ->
                summary.items.mapNotNull { it.icon }.filterNot(WhatsNewIcons::knows)
            }
        }.distinct()
        assertEquals(emptyList<String>(), unknown)
    }

    @Test
    fun `returns null when an entry has blank title or empty highlights`() {
        val blank = """
            { "21": { "en": { "title": "", "highlights": [] } } }
        """.trimIndent()
        assertNull(WhatsNewRepository.parse(blank, versionCode = 21, languageTag = "en-US"))
    }

    @Test
    fun `legacy highlights become body-only rows`() {
        val summary = WhatsNewRepository.parse(json, versionCode = 21, languageTag = "en-US")
        assertEquals(
            listOf(
                WhatsNewSummaryItem(title = null, body = "One", icon = null),
                WhatsNewSummaryItem(title = null, body = "Two", icon = null),
            ),
            summary?.items,
        )
    }

    @Test
    fun `decodes items with title body and icon`() {
        val itemsJson = """
            {
              "28": {
                "en": {
                  "title": "What's new in 2.3.0",
                  "items": [
                    { "icon": "mail", "title": "School Mail", "body": "Send and receive." },
                    { "title": "Headline only" },
                    { "body": "Body only" }
                  ]
                }
              }
            }
        """.trimIndent()
        val summary = WhatsNewRepository.parse(itemsJson, versionCode = 28, languageTag = "en-US")
        assertEquals(
            listOf(
                WhatsNewSummaryItem(title = "School Mail", body = "Send and receive.", icon = "mail"),
                WhatsNewSummaryItem(title = "Headline only", body = null, icon = null),
                WhatsNewSummaryItem(title = null, body = "Body only", icon = null),
            ),
            summary?.items,
        )
    }

    @Test
    fun `items win over highlights when both are present`() {
        val both = """
            { "28": { "en": { "title": "T", "items": [ { "title": "Item" } ], "highlights": ["Old"] } } }
        """.trimIndent()
        assertEquals(
            listOf("Item"),
            WhatsNewRepository.parse(both, 28, "en-US")?.items?.map { it.title },
        )
    }

    @Test
    fun `blank items fall back to highlights`() {
        val blankItems = """
            { "28": { "en": { "title": "T", "items": [ { "title": " ", "body": "" }, null ], "highlights": ["Old"] } } }
        """.trimIndent()
        assertEquals(listOf("Old"), bodies(blankItems, 28, "en-US"))
    }

    @Test
    fun `an entry with only blank items and no highlights is absent`() {
        val blankItems = """
            { "28": { "en": { "title": "T", "items": [ { "title": "" } ] } } }
        """.trimIndent()
        assertNull(WhatsNewRepository.parse(blankItems, 28, "en-US"))
    }

    @Test
    fun `parseAll keys usable summaries by numeric version and drops the rest`() {
        val multi = """
            {
              "9":  { "en": { "title": "Old", "highlights": ["a"] } },
              "10": { "en": { "title": "New", "highlights": ["b"] } },
              "11": { "en": { "title": "", "highlights": ["c"] } },
              "draft": { "en": { "title": "Draft", "highlights": ["d"] } }
            }
        """.trimIndent()
        val all = WhatsNewRepository.parseAll(multi, languageTag = "en-US")
        assertEquals(setOf(9, 10), all.keys)
        assertEquals("New", all[10]?.title)
    }

    @Test
    fun `parseAll respects locale selection`() {
        val all = WhatsNewRepository.parseAll(json, languageTag = "zh-Hant-TW")
        assertEquals("1.5.0 新功能", all[21]?.title)
    }

    @Test
    fun `parseAll is empty when no version entry exists`() {
        assertTrue(WhatsNewRepository.parseAll("{}", languageTag = "en-US").isEmpty())
    }
}
