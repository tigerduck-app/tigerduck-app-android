package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.PageScope
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.PageSettingsItem

/**
 * The shell of one of a course's Moodle lists, as iOS's `moodleListChrome`: its title on one line,
 * the way back, "Open in Moodle" for [moodlePath] ([OpenInMoodleAction]) and a ⋮ with the list's
 * own [menuItems], then Settings, where the Moodle rows sit.
 *
 * A list with a [refresh] pulls to refresh, and its status dot sits after the title, where the pull
 * fills its ring ([MoodlePull]) and [load], the list's own feed, spins and fails. The pull takes the
 * bar's padding, so [content] is handed none.
 */
@Composable
internal fun MoodleListScaffold(
    title: String,
    onBack: () -> Unit,
    moodlePath: String?,
    willOpenPage: () -> Unit = {},
    menuItems: @Composable ColumnScope.(close: () -> Unit) -> Unit = {},
    load: MoodleLoad = MoodleLoad(),
    refresh: (suspend () -> Unit)? = null,
    content: @Composable PageScope.(PaddingValues) -> Unit,
) {
    val pull = rememberMoodlePull()
    PageScaffold(
        title = title,
        onBack = onBack,
        oneLineTitle = true,
        syncDot = { if (refresh != null) MoodlePullDot(pull, load) },
        actions = { OpenInMoodleAction(moodlePath, willOpenPage) },
        menu = PageMenu(label = stringResource(R.string.action_more_actions)) { close ->
            menuItems(close)
            PageSettingsItem(PageSettings.MOODLE, close)
        },
    ) { padding ->
        if (refresh == null) {
            content(padding)
        } else {
            val page = this
            MoodlePullToRefresh(pull, refresh, Modifier.fillMaxSize().padding(padding), load) {
                page.content(PaddingValues())
            }
        }
    }
}
