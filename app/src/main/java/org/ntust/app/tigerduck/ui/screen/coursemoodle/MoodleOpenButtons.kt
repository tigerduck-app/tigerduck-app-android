package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.navigation.tabLongPress

/**
 * "Open in Moodle" in a pushed Moodle screen's bar, for [moodlePath] when the screen has a page on
 * the site.
 */
@Composable
internal fun OpenInMoodleAction(
    moodlePath: String?,
    willOpenPage: () -> Unit = {},
    hasMoodleApp: Boolean = rememberMoodleAppInstalled(),
) {
    if (moodlePath == null) return
    MoodleOpenChoice(moodlePath, hasMoodleApp, willOpenPage) { modifier, open ->
        IconButton(onClick = open, modifier = modifier) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.action_open_in_moodle))
        }
    }
}

/** "Open in Moodle" floating over a page of text, for [moodlePath]. */
@Composable
internal fun OpenInMoodleFab(
    moodlePath: String,
    willOpenPage: () -> Unit = {},
    hasMoodleApp: Boolean = rememberMoodleAppInstalled(),
) {
    MoodleOpenChoice(moodlePath, hasMoodleApp, willOpenPage) { modifier, open ->
        val label = stringResource(R.string.action_open_in_moodle)
        ExtendedFloatingActionButton(
            onClick = open,
            modifier = modifier,
            // Named on the icon: Material leaves the text out of what TalkBack reads.
            icon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = label) },
            text = { Text(label) },
        )
    }
}

/**
 * A [button] that opens [path] where the Open Moodle in setting says, and held, this once in the
 * Moodle app or the TigerDuck browser, the setting's own checked. As iOS's `MoodleOpenButton`:
 * without the Moodle app there is no choice, and no menu. [willOpen] is told before one opens, and
 * as the choice is offered, which a file that ends downloading would otherwise open over.
 */
@Composable
private fun MoodleOpenChoice(
    path: String,
    hasMoodleApp: Boolean,
    willOpen: () -> Unit,
    button: @Composable (Modifier, open: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var offers by remember { mutableStateOf(false) }
    val open = {
        willOpen()
        openMoodlePage(context, path)
    }
    if (!hasMoodleApp) return button(Modifier, open)
    Box {
        button(Modifier.tabLongPress(stringResource(R.string.action_more_actions)) {
            willOpen()
            offers = true
        }, open)
        DropdownMenu(expanded = offers, onDismissRequest = { offers = false }, shape = PageDefaults.MenuShape) {
            MoodleOpenItem(stringResource(R.string.action_open_in_moodle_app), inApp = true, context) {
                offers = false
                willOpen()
                openMoodlePage(context, path, inMoodleApp = { true })
            }
            MoodleOpenItem(stringResource(R.string.action_open_in_app_browser), inApp = false, context) {
                offers = false
                willOpen()
                openMoodlePage(context, path, inMoodleApp = { false })
            }
        }
    }
}

@Composable
private fun MoodleOpenItem(label: String, inApp: Boolean, context: Context, onClick: () -> Unit) {
    val isSetting = remember { opensInMoodleApp(context) == inApp }
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (isSetting) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
        onClick = onClick,
        modifier = Modifier.semantics { selected = isSetting },
    )
}
