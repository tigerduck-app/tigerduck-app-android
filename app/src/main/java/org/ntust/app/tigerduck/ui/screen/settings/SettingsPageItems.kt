// What the pages Settings opens hold, for search: the titles of each page's items and section
// headers, which search finds under the row that opens the page (`Part › … › Row › Item`) and a tap
// on opens that page at. The catalog (SettingsCatalog.kt) lists the rows; this lists what is behind
// them. A new item on one of these pages goes on its page's list here, and SettingsPageItemsTest
// fails for a listed item a page it can lay out does not show.

package org.ntust.app.tigerduck.ui.screen.settings

import android.os.Build
import androidx.annotation.StringRes
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.storage.AppStorage.Kind
import org.ntust.app.tigerduck.mail.notify.MailMutePreset
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.AssignmentReminderOffset
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.title
import org.ntust.app.tigerduck.ui.screen.mail.labelRes

/**
 * An item on a page Settings opens: its [title], and the [section] of the page it is in where the
 * page shows that title in more than one, as display size's in-app and widget sliders. Search reads
 * the section in the item's path, and the item flashes only in that part of the page
 * ([org.ntust.app.tigerduck.ui.component.FlashScope]).
 */
internal data class SettingsItem(@StringRes val title: Int, @StringRes val section: Int? = null)

/** A page a search result opens: one Settings links to, or a page's own settings. */
internal sealed interface SettingsDestination {
    data class Link(val link: SettingsLink) : SettingsDestination

    data class Page(val page: PageSettings) : SettingsDestination
}

/**
 * Where the row's items are: the page the row opens, or, for a page's storage, that page, where its
 * storage is listed. Null for a row with none: one that does its work in place, or opens a page
 * whose rows are the catalog's own.
 */
internal val SettingsRow.itemsOn: SettingsDestination?
    get() = when (this) {
        SettingsRow.ACCENT_COLOR -> SettingsDestination.Link(SettingsLink.ACCENT_COLOR)
        SettingsRow.DISPLAY_SIZE -> SettingsDestination.Link(SettingsLink.DISPLAY_SIZE)
        SettingsRow.TAB_BAR -> SettingsDestination.Link(SettingsLink.TAB_EDITOR)
        SettingsRow.NOTIFICATION_PERMISSIONS -> SettingsDestination.Link(SettingsLink.NOTIFICATION_PERMISSIONS)
        SettingsRow.NOTIFICATION_LIVE_ACTIVITY, SettingsRow.LIVE_ACTIVITY -> SettingsDestination.Link(SettingsLink.LIVE_ACTIVITY)
        SettingsRow.NOTIFICATION_ASSIGNMENT_REMINDERS, SettingsRow.ASSIGNMENT_REMINDERS ->
            SettingsDestination.Link(SettingsLink.ASSIGNMENT_REMINDERS)
        SettingsRow.NOTIFICATION_MAIL, SettingsRow.MAIL_NOTIFICATIONS -> SettingsDestination.Link(SettingsLink.MAIL_NOTIFICATIONS)
        SettingsRow.TIGERSYNC -> SettingsDestination.Link(SettingsLink.CLOUD_SYNC)
        SettingsRow.LANGUAGE -> SettingsDestination.Link(SettingsLink.LANGUAGE)
        SettingsRow.APP_ICON -> SettingsDestination.Link(SettingsLink.APP_ICON)
        SettingsRow.STORAGE -> SettingsDestination.Link(SettingsLink.STORAGE)
        SettingsRow.API_ENDPOINT -> SettingsDestination.Link(SettingsLink.API_ENDPOINT)
        SettingsRow.VIBRATION -> SettingsDestination.Link(SettingsLink.VIBRATION)
        SettingsRow.ABOUT_OTHERS -> SettingsDestination.Link(SettingsLink.ABOUT_OTHERS)
        SettingsRow.CLASS_TABLE_LIST -> SettingsDestination.Link(SettingsLink.CLASS_TABLE_LIST)
        SettingsRow.PEN_PAL_LIST -> SettingsDestination.Link(SettingsLink.PEN_PAL_LIST)
        SettingsRow.COURSE_NAME_SIZE -> SettingsDestination.Link(SettingsLink.COURSE_NAME_SIZE)
        SettingsRow.CLASS_TABLE_STORAGE, SettingsRow.MAIL_STORAGE, SettingsRow.WEBSITE_DATA, SettingsRow.MOODLE_STORAGE ->
            SettingsDestination.Page((place as SettingsPlace.Page).page)
        // Signed in where they are; switches and pickers; links out of the app; and the sub-pages,
        // whose rows are the catalog's. The bulletins' page is their push rules, the user's own.
        SettingsRow.SCHOOL_ACCOUNT, SettingsRow.LIBRARY_ACCOUNT, SettingsRow.MAIL_ACCOUNT, SettingsRow.GRADIENT_USAGE,
        SettingsRow.ACCENT_GRADIENT_ON_WIDGETS, SettingsRow.ACCENT_GRADIENT_ON_WATCH, SettingsRow.ACCENT_GRADIENT_ON_LIVE_ACTIVITIES,
        SettingsRow.VISUAL_PRESET, SettingsRow.COLOR_THEME, SettingsRow.NOTIFICATION_SWITCHES, SettingsRow.NOTIFICATION_BULLETINS,
        SettingsRow.NOTIFICATION_COURSES, SettingsRow.OTHER_SETTINGS, SettingsRow.SCREEN_ROTATION, SettingsRow.ANALYTICS, SettingsRow.VERSION,
        SettingsRow.CHECK_FOR_UPDATES, SettingsRow.WHATS_NEW, SettingsRow.WEBSITE, SettingsRow.USER_GUIDE, SettingsRow.SERVER_STATUS,
        SettingsRow.INVERT_SLIDER, SettingsRow.PIN_TODAY_COURSES, SettingsRow.SHOW_CLASSROOM,
        SettingsRow.OUTLINE_REQUIRED_COURSES, SettingsRow.SHOW_ALL_PERIODS, SettingsRow.SHOW_WITHDRAWN_COURSES, SettingsRow.ENGLISH_COURSE_NAMES,
        SettingsRow.ENGLISH_CLASSROOM_NAMES, SettingsRow.MANDARIN_CLASSROOM_NAMES, SettingsRow.REASSIGN_COURSE_COLORS,
        SettingsRow.BULLETIN_PUSH, SettingsRow.MAIL_DISPLAY_NAME, SettingsRow.FLIP_TO_LIBRARY, SettingsRow.LINK_OPENING_METHOD,
        SettingsRow.MOODLE_OPEN_IN, SettingsRow.PIN_MYSELF, SettingsRow.GUESS_DEPARTMENTS -> null
        // The share sheet, no page.
        SettingsRow.CLASS_TABLE_EXPORT -> null
        // Moodle's notifications: every name on the page is the server's, which search cannot know.
        SettingsRow.NOTIFICATION_MOODLE, SettingsRow.MOODLE_NOTIFICATIONS -> null
    }

/** What the page holds beyond the catalog's rows, in its order: its items and section headers. */
internal fun SettingsDestination.items(state: SettingsState): List<SettingsItem> = when (this) {
    is SettingsDestination.Link -> link.items(state)
    is SettingsDestination.Page -> page.storageKinds.map { SettingsItem(it.label) }
}

private fun SettingsLink.items(state: SettingsState): List<SettingsItem> = when (this) {
    SettingsLink.DISPLAY_SIZE -> displaySizeItems
    SettingsLink.LIVE_ACTIVITY -> liveUpdateItems
    SettingsLink.MAIL_NOTIFICATIONS -> mailNotificationItems(state)
    SettingsLink.VIBRATION -> vibrationItems
    else -> titles(state).map(::SettingsItem)
}

/** Vibration's: each scenario's card, its strength, its length and its reset, read as in that scenario. */
private val vibrationItems: List<SettingsItem>
    get() = HapticScenario.tunable.flatMap { scenario ->
        listOf(
            scenario.labelRes, R.string.vibration_settings_section_strength_pct, R.string.vibration_settings_section_length_ms,
            R.string.vibration_settings_revert,
        ).map { SettingsItem(it, scenario.labelRes) }
    }

/** The display size's: each section's two sliders, read as in their section. */
private val displaySizeItems: List<SettingsItem>
    get() {
        val app = R.string.settings_display_size_app_section
        val widgets = R.string.settings_display_size_widget_section
        return listOf(
            SettingsItem(R.string.settings_font_size_preview_section), SettingsItem(app),
            SettingsItem(R.string.settings_display_size_ui, app), SettingsItem(R.string.settings_display_size_text, app),
            SettingsItem(widgets),
            SettingsItem(R.string.settings_display_size_ui, widgets), SettingsItem(R.string.settings_display_size_text, widgets),
            SettingsItem(R.string.feature_class_table), SettingsItem(R.string.settings_font_size_title),
            SettingsItem(R.string.settings_font_size_reset_button),
        )
    }

/** The titles of a page whose items each show a title of their own. */
@StringRes
private fun SettingsLink.titles(state: SettingsState): List<Int> = when (this) {
    SettingsLink.ACCENT_COLOR -> accentColorItems
    SettingsLink.DISPLAY_SIZE, SettingsLink.LIVE_ACTIVITY, SettingsLink.MAIL_NOTIFICATIONS, SettingsLink.VIBRATION -> emptyList()
    // Each tab the bar can hold is in one of the two lists, the bar's or the ones to add.
    SettingsLink.TAB_EDITOR -> listOf(
        R.string.tab_editor_reset_default, R.string.tab_editor_section_current_tabs, R.string.tab_editor_section_available_tabs,
    ) + AppFeature.pinnableFeatures.map { it.displayNameRes }
    SettingsLink.NOTIFICATION_PERMISSIONS ->
        listOf(R.string.live_activity_settings_section_system_permissions) + AppPermission.entries.map(SystemPermissions::displayNameResId)
    SettingsLink.ASSIGNMENT_REMINDERS ->
        listOf(R.string.live_activity_settings_assignment_notification_header) + AssignmentReminderOffset.entries.map { it.labelRes }
    SettingsLink.CLOUD_SYNC -> tigerSyncItems(state)
    SettingsLink.LANGUAGE -> listOf(R.string.settings_language_follow_system)
    SettingsLink.APP_ICON -> AppIcon.entries.map { it.title }
    SettingsLink.STORAGE -> storageItems
    SettingsLink.API_ENDPOINT -> listOf(
        R.string.settings_api_endpoint_effective_title, R.string.settings_api_endpoint_change_title,
        R.string.settings_api_endpoint_reset_action,
    )
    SettingsLink.ABOUT_OTHERS -> listOf(
        R.string.settings_feedback_bug_report, R.string.settings_privacy_policy, R.string.settings_delete_account,
        R.string.settings_open_source_licenses, R.string.settings_view_source_code,
    )
    SettingsLink.CLASS_TABLE_LIST -> ImportedPerson.Placement.entries.map { it.title }
    SettingsLink.COURSE_NAME_SIZE -> listOf(
        R.string.settings_font_size_preview_section, R.string.settings_font_size_picker_section,
        R.string.settings_font_size_reset_button,
    )
    // The student's own pen pals alone.
    SettingsLink.PEN_PAL_LIST,
    SettingsLink.GRADIENT_USAGE, SettingsLink.NOTIFICATION_SWITCHES, SettingsLink.OTHER_SETTINGS, SettingsLink.LICENSES,
    SettingsLink.MOODLE_NOTIFICATIONS,
    SettingsLink.SOURCE_CODE, SettingsLink.DEBUG_TIME, SettingsLink.DEBUG_NOTIFICATION, SettingsLink.DEBUG_TRIGGERS,
    SettingsLink.DEBUG_SERVER_FAILURE, SettingsLink.DEBUG_OUTSIDE_APPS, SettingsLink.DEBUG_MAIL_SERVER,
    SettingsLink.DEBUG_BROWSER_ALLOWLIST, SettingsLink.DEBUG_VIEWER_SAMPLES, SettingsLink.DEBUG_MOODLE_BACKEND -> emptyList()
}

/** The wallpaper's colors, before Android 12 not offered, the presets by name, and the custom gradient. */
private val accentColorItems: List<Int>
    get() = listOfNotNull(R.string.color_name_wallpaper.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }) +
        listOf(R.string.color_picker_presets_note) + accentColorNames + R.string.settings_accent_gradient_custom

/**
 * Live Updates': the timing's lead times read as in their section, since Class starting soon is
 * also a switch of the display scenarios.
 */
private val liveUpdateItems: List<SettingsItem>
    get() {
        val timing = R.string.live_activity_settings_section_timing
        return listOf(
            R.string.live_activity_settings_enable,
            R.string.live_activity_settings_section_display_scenarios,
            R.string.live_activity_status_in_class,
            R.string.live_activity_status_class_preparing,
            R.string.home_section_upcoming_assignments,
            R.string.live_activity_settings_section_sound,
            R.string.live_activity_settings_sound_in_class,
            R.string.live_activity_settings_sound_class_preparing,
            R.string.live_activity_settings_sound_assignment,
            R.string.live_activity_settings_section_lock_screen,
            R.string.live_activity_settings_show_on_lock_screen,
            timing,
        ).map(::SettingsItem) + listOf(
            SettingsItem(R.string.live_activity_settings_assignment_warning, timing),
            SettingsItem(R.string.live_activity_status_class_preparing, timing),
            SettingsItem(R.string.live_activity_settings_reset_defaults),
        )
    }

/**
 * The mail's notification settings': Quiet hours is the switch in its card, which its header
 * shares a name with, and while they are on their start, end and days, then the muted mail's
 * presets and the custom rules.
 */
private fun mailNotificationItems(state: SettingsState): List<SettingsItem> {
    val quietHours = R.string.school_mail_quiet_hours
    val quiet = listOf(quietHours) + if (state.mailQuietHoursOn) {
        listOf(R.string.school_mail_quiet_hours_start, R.string.school_mail_quiet_hours_end, R.string.school_mail_quiet_hours_days)
    } else {
        emptyList()
    }
    return quiet.map { SettingsItem(it, quietHours) } +
        (listOf(R.string.school_mail_filters) + MailMutePreset.entries.map { it.labelRes } +
            listOf(R.string.school_mail_filter_custom, R.string.school_mail_filter_add)).map(::SettingsItem)
}

/** TigerSync's: what it syncs, what is synced only while course sync is on, its status and its links. */
private fun tigerSyncItems(state: SettingsState): List<Int> = listOfNotNull(
    R.string.sync_essential_toggle,
    R.string.sync_courses_toggle,
    R.string.sync_content_nav_label.takeIf { state.tigerSyncOn },
    R.string.settings_server_push_label,
    R.string.sync_status_nav_label,
    R.string.cloud_sync_device_id,
    R.string.settings_learn_more_backend,
    R.string.onboarding_privacy_policy_label,
    R.string.onboarding_privacy_delete_account_label,
)

/** The Storage page's: the total, the downloaded files, then School Mail's and the in-app browser's, each under its header. */
private val storageItems: List<Int>
    get() = listOf(R.string.settings_storage_total, R.string.settings_downloaded_files_title) +
        Kind.entries.filter { it.downloaded }.map { it.label } +
        listOf(R.string.settings_downloaded_files_delete_all, R.string.feature_school_mail) +
        listOf(Kind.CACHED_MAIL, Kind.DOWNLOADED_MAIL).map { it.label } +
        listOf(R.string.settings_browser_in_app, Kind.WEBSITE_DATA.label)
