// The rows of the students that are no pen pals: those who asked, those asked, and those blocked.

package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.data.moodle.PenPalPictures
import org.ntust.app.tigerduck.ui.component.PersonAvatar
import org.ntust.app.tigerduck.ui.component.STACKED_ROW_FONT_SCALE
import org.ntust.app.tigerduck.ui.component.spokenAs
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** Whether a row's parts go under each other: the largest text sizes. */
@Composable
internal fun stacksRows(): Boolean = LocalDensity.current.fontScale >= STACKED_ROW_FONT_SCALE

/** A student's avatar in a list: their own picture once [pictures] has it, which it asks for as the row comes on screen, and their initials until then. */
@Composable
internal fun PenPalAvatar(name: String?, studentId: String?, moodleUserId: Int?, size: Dp, pictures: PenPalListPicturesViewModel) {
    val student = studentId?.let { PenPalPictures.Student(it, moodleUserId) }
    val shown by pictures.shown.collectAsStateWithLifecycle()
    // Not once built: the pen pals page builds every card, and a list the rows after the last one on screen.
    var isOnScreen by remember { mutableStateOf(false) }
    if (student != null && isOnScreen) {
        DisposableEffect(pictures, student) {
            pictures.rowAppeared(student)
            onDispose { pictures.rowLeft(student) }
        }
    }
    // Around the avatar, which is another one once the picture is there.
    Box(Modifier.onVisibilityChanged(minFractionVisible = 0f) { isOnScreen = it }) {
        PersonAvatar(name, studentId, size, student?.let(shown::get))
    }
}

/**
 * A student by [name], or by [studentId] with no name known, over [detail], read as one, with
 * [spokenDetail] said in its place, and with their own picture from [pictures] where a list has them;
 * [trailing] is at the row's end, or under it.
 */
@Composable
internal fun StudentRow(
    studentId: String,
    name: String?,
    detail: String?,
    modifier: Modifier = Modifier,
    spokenDetail: String? = detail,
    moodleUserId: Int? = null,
    pictures: PenPalListPicturesViewModel? = null,
    trailing: @Composable () -> Unit,
) {
    val student: @Composable (Modifier) -> Unit = { m ->
        Row(
            m.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pictures == null) PersonAvatar(name, studentId, 44.dp) else PenPalAvatar(name, studentId, moodleUserId, 44.dp, pictures)
            Column(Modifier.weight(1f)) {
                Text(name ?: studentId, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (detail != null) {
                    Text(
                        detail,
                        if (spokenDetail == null || spokenDetail == detail) Modifier else Modifier.spokenAs(spokenDetail),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    )
                }
            }
        }
    }
    if (stacksRows()) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            student(Modifier.fillMaxWidth())
            trailing()
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            student(Modifier.weight(1f))
            trailing()
        }
    }
}

/** The one thing a row does. */
@Composable
internal fun RowButton(label: Int, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Text(stringResource(label)) }
}

/** What a page shows in place of its rows, in its middle. */
@Composable
internal fun InPageMiddle(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().padding(bottom = 64.dp), contentAlignment = Alignment.Center) { content() }
}

/** Closes a page of the account's pen pals once the student signs out, as iOS closes it. */
@Composable
internal fun ClosesAtSignOut(signedIn: StateFlow<Boolean>, onBack: () -> Unit) {
    val isSignedIn by signedIn.collectAsStateWithLifecycle()
    LaunchedEffect(isSignedIn) { if (!isSignedIn) onBack() }
}
