package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Settings' search (tigerduck-app#939): every word must be in the row's title or its section or
 * page name, case and width aside, and a hidden row is never found.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SettingsSearchTest {
    private val context = RuntimeEnvironment.getApplication()
    private val label: (Int) -> String = context::getString

    private val everyRowShown = SettingsState(
        schoolSignedIn = true, librarySignedIn = true, coursesInEnglish = true, usesEnglishClassroomNames = true, hasFlipToLibrary = true,
        hasWatch = true, hasLiveUpdateGradient = true, hasUpdateCheck = true, hasWhatsNew = true, hasMoodleApp = true,
        hasImportedClassTables = true, pairsPenPals = true, hasMoodleNotifications = true,
    )

    private fun search(query: String, state: SettingsState = everyRowShown) = SettingsSearch.results(query, state, label)

    private fun found(row: SettingsRow, query: String, state: SettingsState = everyRowShown) = search(query, state).any { it.row == row }

    @Test
    fun `with every row shown, a row is found by its own title`() {
        SettingsRow.entries.forEach { assertTrue("$it", found(it, label(it.title))) }
    }

    @Test
    fun `class reminders are found nowhere, by their name or their lead time`() {
        // The Live Update is the one class notice now, as on iOS (tigerduck-app-android#854).
        val name = label(R.string.settings_class_reminder)
        for (query in listOf(name, label(R.string.settings_class_reminder_lead_time))) {
            val shown = search(query).map { it.text }
            assertTrue("$query: $shown", shown.none { name in it })
        }
    }

    @Test
    fun `a hidden row is not found, a closed one is`() {
        val bare = SettingsState()
        listOf(SettingsRow.FLIP_TO_LIBRARY, SettingsRow.ACCENT_GRADIENT_ON_WATCH, SettingsRow.WHATS_NEW, SettingsRow.MOODLE_OPEN_IN)
            .forEach { assertFalse("$it", found(it, label(it.title), bare)) }
        assertTrue(found(SettingsRow.MAIL_NOTIFICATIONS, label(SettingsRow.MAIL_NOTIFICATIONS.title), bare))
        assertTrue(found(SettingsRow.BULLETIN_PUSH, label(SettingsRow.BULLETIN_PUSH.title), bare))
    }

    @Test
    fun `matching ignores case and character width`() {
        val title = label(SettingsRow.SHOW_CLASSROOM.title)
        assertTrue(found(SettingsRow.SHOW_CLASSROOM, title.uppercase()))
        assertTrue(found(SettingsRow.SHOW_CLASSROOM, title.lowercase()))
        // What a Chinese keyboard types in full-width mode.
        assertTrue(found(SettingsRow.TIGERSYNC, "ＴＩＧＥＲｓｙｎｃ"))
        assertTrue(found(SettingsRow.API_ENDPOINT, "ａｐｉ"))
    }

    @Test
    fun `every word must match, from the page name or the title`() {
        val page = label(PageSettings.CLASS_TABLE.title)
        val byPage = search(page).map { it.row }
        assertTrue(byPage.containsAll(PageSettings.CLASS_TABLE.rows))
        assertTrue(found(SettingsRow.SHOW_CLASSROOM, "$page ${label(SettingsRow.SHOW_CLASSROOM.title)}"))
        // A full-width space between the words, as a Chinese keyboard puts one.
        assertTrue(found(SettingsRow.SHOW_CLASSROOM, "${page}　${label(SettingsRow.SHOW_CLASSROOM.title)}"))
        assertTrue(search("$page zzzz-no-such-setting").isEmpty())
        assertTrue(search("   ").isEmpty())
        assertTrue(search("").isEmpty())
    }

    @Test
    fun `a result reads its page or section, then its title`() {
        val result = search(label(SettingsRow.SHOW_CLASSROOM.title)).first { it.row == SettingsRow.SHOW_CLASSROOM }
        assertEquals(
            "${label(R.string.settings_section_pages)} › ${label(PageSettings.CLASS_TABLE.title)} › ${label(SettingsRow.SHOW_CLASSROOM.title)}",
            result.text,
        )
        assertEquals(
            listOf(label(SettingsSection.OTHER.title), label(SettingsRow.APP_ICON.title)),
            SettingsSearch.path(SettingsRow.APP_ICON, label),
        )
        // A section named as its one row gives the title alone.
        assertEquals(listOf(label(SettingsRow.TIGERSYNC.title)), SettingsSearch.path(SettingsRow.TIGERSYNC, label))
        assertEquals(
            listOf(label(SettingsSection.NOTIFICATIONS.title), label(SettingsRow.NOTIFICATION_PERMISSIONS.title)),
            SettingsSearch.path(SettingsRow.NOTIFICATION_PERMISSIONS, label),
        )
    }

    @Test
    fun `a row on a sub-page reads its section, the sub-page, then its title`() {
        assertEquals(
            listOf(
                label(SettingsSection.APPEARANCE.title), label(R.string.settings_accent_gradient_usage),
                label(SettingsRow.ACCENT_GRADIENT_ON_WIDGETS.title),
            ),
            SettingsSearch.path(SettingsRow.ACCENT_GRADIENT_ON_WIDGETS, label),
        )
        assertEquals(
            listOf(
                label(SettingsSection.NOTIFICATIONS.title), label(R.string.settings_notification_switches),
                label(SettingsRow.NOTIFICATION_MAIL.title),
            ),
            SettingsSearch.path(SettingsRow.NOTIFICATION_MAIL, label),
        )
        assertEquals(
            listOf(label(SettingsSection.ABOUT.title), label(R.string.settings_about_others), label(SettingsRow.SERVER_STATUS.title)),
            SettingsSearch.path(SettingsRow.SERVER_STATUS, label),
        )
        // Other settings › Other settings is said once.
        assertEquals(
            listOf(label(SettingsSection.OTHER.title), label(SettingsRow.API_ENDPOINT.title)),
            SettingsSearch.path(SettingsRow.API_ENDPOINT, label),
        )
        // Found by the sub-page's name too.
        assertTrue(found(SettingsRow.ACCENT_GRADIENT_ON_LIVE_ACTIVITIES, label(R.string.settings_accent_gradient_usage)))
    }

    @Test
    fun `every result starts with the root's part it is under`() {
        val parts = SettingsSection.entries.map { label(it.title) } + label(R.string.settings_section_pages)
        SettingsRow.entries.forEach { row ->
            assertTrue("$row", SettingsSearch.path(row, label).first() in parts)
        }
        // The app's pages are under Pages, the browser's and Moodle's under Other settings.
        assertEquals(
            listOf(label(R.string.settings_section_pages), label(PageSettings.CLASS_TABLE.title), label(SettingsRow.COURSE_NAME_SIZE.title)),
            SettingsSearch.path(SettingsRow.COURSE_NAME_SIZE, label),
        )
        assertEquals(
            listOf(label(SettingsSection.OTHER.title), label(PageSettings.MOODLE.title), label(SettingsRow.PIN_MYSELF.title)),
            SettingsSearch.path(SettingsRow.PIN_MYSELF, label),
        )
    }

    @Test
    fun `a part's name finds its rows`() {
        val pages = search(label(R.string.settings_section_pages)).map { it.row }
        PageSettings.entries.filter { it.linkedFrom == RootPart.PAGES }.forEach { page ->
            assertTrue("$page", pages.containsAll(page.rows.filter { it.isShown(everyRowShown) }))
        }
        assertTrue(pages.none { it.place == SettingsPlace.Page(PageSettings.MOODLE) })
        val other = search(label(SettingsSection.OTHER.title)).map { it.row }
        assertTrue(other.containsAll(PageSettings.MOODLE.rows))
        assertTrue(other.containsAll(listOf(SettingsRow.APP_ICON, SettingsRow.API_ENDPOINT)))
    }

    @Test
    fun `an item on a page a row opens is found under the row, and opens that page`() {
        val permission = label(R.string.permission_notifications_name)
        val result = search(permission).single { it.item?.title == R.string.permission_notifications_name }
        assertEquals(SettingsRow.NOTIFICATION_PERMISSIONS, result.row)
        assertEquals(
            listOf(label(SettingsSection.NOTIFICATIONS.title), label(SettingsRow.NOTIFICATION_PERMISSIONS.title), permission),
            result.path,
        )
        assertEquals(SettingsDestination.Link(SettingsLink.NOTIFICATION_PERMISSIONS), result.opens)
        // The row itself still goes back to the root, at it.
        assertEquals(null, SettingsSearchResult(SettingsRow.NOTIFICATION_PERMISSIONS, emptyList()).opens)
    }

    @Test
    fun `with every row shown and open, every item is found by its own title, under each row that opens its page`() {
        val open = everyRowShown.copy(schoolSignedIn = true, mailSignedIn = true, tigerSyncOn = true)
        SettingsRow.entries.forEach { row ->
            val items = row.itemsOn?.items(open).orEmpty()
            items.forEach { item ->
                // An item in a section is found by its section's name and its own.
                val query = listOfNotNull(item.section, item.title).distinct().joinToString(" ") { label(it) }
                assertTrue("$row $query", search(query, open).any { it.row == row && it.item == item })
                assertFalse("$row lists its own title", label(item.title) == label(row.title))
            }
            assertEquals("$row lists an item twice", items.distinct(), items)
        }
        // Live Updates' items, on Home's page and on the notification switches alike.
        val lockScreen = R.string.live_activity_settings_show_on_lock_screen
        assertEquals(
            listOf(SettingsRow.NOTIFICATION_LIVE_ACTIVITY, SettingsRow.LIVE_ACTIVITY),
            search(label(lockScreen)).filter { it.item?.title == lockScreen }.map { it.row },
        )
    }

    @Test
    fun `an item is found only by a word of its own, not by its row's or part's names alone`() {
        assertTrue(search(label(R.string.settings_section_pages)).none { it.item != null })
        val byRow = search(label(SettingsRow.TIGERSYNC.title))
        assertEquals(listOf(SettingsRow.TIGERSYNC), byRow.filter { it.item == null }.map { it.row })
        // A word of the item's and one of its row's narrow to the item.
        val narrowed = search("${label(SettingsSection.NOTIFICATIONS.title)} ${label(R.string.permission_exact_alarm_name)}")
        assertEquals(listOf(R.string.permission_exact_alarm_name), narrowed.map { it.item?.title })
        // "Text size" is the row's and two items' whole title, one in each section of the page;
        // Display size and Course name size, which share only a word the row has, are not what it
        // asks for.
        val textSize = search(label(R.string.settings_display_size_text)).filter { it.row == SettingsRow.DISPLAY_SIZE }
        assertEquals(
            listOf(
                null, SettingsItem(R.string.settings_display_size_text, R.string.settings_display_size_app_section),
                SettingsItem(R.string.settings_display_size_text, R.string.settings_display_size_widget_section),
            ),
            textSize.map { it.item },
        )
        // A section's name and the title narrow to the one.
        val widgets = search("${label(R.string.settings_display_size_widget_section)} ${label(R.string.settings_display_size_text)}")
        assertEquals(
            listOf(
                listOf(
                    label(SettingsSection.APPEARANCE.title), label(R.string.settings_display_size_title),
                    label(R.string.settings_display_size_widget_section), label(R.string.settings_display_size_text),
                ),
            ),
            widgets.filter { it.item?.title == R.string.settings_display_size_text }.map { it.path },
        )
    }

    @Test
    fun `a row's items come right after it, and a page's storage lists what it keeps`() {
        val results = search(label(R.string.settings_downloaded_files_moodle))
        val moodle = results.single { it.row == SettingsRow.MOODLE_STORAGE }
        assertEquals(
            listOf(
                label(SettingsSection.OTHER.title), label(PageSettings.MOODLE.title), label(SettingsRow.MOODLE_STORAGE.title),
                label(R.string.settings_downloaded_files_moodle),
            ),
            moodle.path,
        )
        assertEquals(SettingsDestination.Page(PageSettings.MOODLE), moodle.opens)
        // The Storage page's own list of it too, under Other settings › Storage.
        assertTrue(results.any { it.row == SettingsRow.STORAGE && it.item?.title == R.string.settings_downloaded_files_moodle })

        val tigerSync = search(label(SettingsRow.TIGERSYNC.title)).map { it.row to it.item?.title }
        assertEquals(SettingsRow.TIGERSYNC to null, tigerSync.first())
    }

    @Test
    fun `an item shows with its row, and not while its row's gate is closed`() {
        val quietHours = label(R.string.school_mail_quiet_hours)
        fun mailItems(state: SettingsState) = search(quietHours, state).filter { it.item?.title == R.string.school_mail_quiet_hours }.map { it.row }
        assertTrue(mailItems(everyRowShown).isEmpty())
        assertEquals(
            listOf(SettingsRow.NOTIFICATION_MAIL, SettingsRow.MAIL_NOTIFICATIONS),
            mailItems(everyRowShown.copy(mailSignedIn = true)),
        )
        // Synced content is on TigerSync's page only while course sync is on.
        val synced = R.string.sync_content_nav_label
        assertTrue(search(label(synced)).none { it.item?.title == synced })
        assertTrue(search(label(synced), everyRowShown.copy(tigerSyncOn = true)).any { it.item?.title == synced })
    }

    @Test
    fun `each vibration scenario's strength, length and reset are found, read under the scenario`() {
        val strength = search("${label(SettingsRow.VIBRATION.title)} ${label(R.string.vibration_settings_section_strength_pct)}")
            .filter { it.item?.title == R.string.vibration_settings_section_strength_pct }
        assertEquals(HapticScenario.tunable.map { it.labelRes }, strength.map { it.item?.section })
        val first = HapticScenario.tunable.first().labelRes
        assertEquals(
            listOf(
                label(SettingsSection.OTHER.title), label(SettingsRow.VIBRATION.title), label(first),
                label(R.string.vibration_settings_section_strength_pct),
            ),
            strength.first().path,
        )
        for (control in listOf(R.string.vibration_settings_section_length_ms, R.string.vibration_settings_revert)) {
            assertTrue(search("${label(first)} ${label(control)}").any { it.item == SettingsItem(control, first) })
        }
    }

    @Test
    fun `quiet hours' start, end and repeat are found only while quiet hours are on, as their page shows them`() {
        val mail = everyRowShown.copy(mailSignedIn = true)
        val controls = listOf(
            R.string.school_mail_quiet_hours_start, R.string.school_mail_quiet_hours_end, R.string.school_mail_quiet_hours_days,
        )
        for (control in controls) {
            val query = "${label(R.string.school_mail_quiet_hours)} ${label(control)}"
            assertTrue("$control while off", search(query, mail).none { it.item?.title == control })
            assertEquals(
                "$control while on",
                listOf(SettingsRow.NOTIFICATION_MAIL, SettingsRow.MAIL_NOTIFICATIONS),
                search(query, mail.copy(mailQuietHoursOn = true))
                    .filter { it.item == SettingsItem(control, R.string.school_mail_quiet_hours) }.map { it.row },
            )
        }
    }

    @Test
    fun `the tabs the bottom bar can hold are found on its editor`() {
        AppFeature.pinnableFeatures.forEach { feature ->
            val found = search("${label(SettingsRow.TAB_BAR.title)} ${label(feature.displayNameRes)}")
            assertTrue("$feature", found.any { it.row == SettingsRow.TAB_BAR && it.item?.title == feature.displayNameRes })
        }
    }

    @Test
    fun `a notification is found on the notification switches and on its page, in the root's order`() {
        val title = label(SettingsRow.MAIL_NOTIFICATIONS.title)
        assertEquals(
            listOf(SettingsRow.NOTIFICATION_MAIL, SettingsRow.MAIL_NOTIFICATIONS),
            search(title).map { it.row }.filter { it == SettingsRow.MAIL_NOTIFICATIONS || it == SettingsRow.NOTIFICATION_MAIL },
        )
    }
}
