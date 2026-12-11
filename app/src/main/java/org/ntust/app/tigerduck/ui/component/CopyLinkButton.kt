package org.ntust.app.tigerduck.ui.component

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R

/** A sheet header's icon buttons, a whole touch target each. */
private val BUTTON_SIZE = 48.dp

/** The clip's sensitive mark, which Android 13 reads, and earlier versions under this name. */
private val SENSITIVE: String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"

/**
 * Copies [link], the code shown as a link to paste, and turns into a checkmark for 1.5 s; TalkBack
 * hears it copied once, as the course code's copy says it. Off while no code can be written. The
 * share sheet's and the pairing code's, as iOS's `CopyLinkButton` serves both. A [secret] link, a
 * pairing code's, is marked sensitive, so the system's clipboard preview does not show it.
 */
@Composable
internal fun CopyLinkButton(link: String?, secret: Boolean = false) {
    val context = LocalContext.current
    val view = LocalView.current
    val copiedMessage = stringResource(R.string.class_table_share_link_copied)
    var copies by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    // Keyed on the count, so a second copy inside the window restarts the timer.
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        copied = true
        delay(1_500)
        copied = false
    }
    // Another term or the TAT switch shows another code: the checkmark was for the one before.
    LaunchedEffect(link) { copied = false }
    IconButton(
        onClick = {
            if (link == null) return@IconButton
            val clip = ClipData.newPlainText("class_table_share_link", link)
            if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            // The checkmark is invisible to TalkBack.
            @Suppress("DEPRECATION")
            view.announceForAccessibility(copiedMessage)
            copies++
        },
        enabled = link != null,
        modifier = Modifier
            .size(BUTTON_SIZE)
            .semantics { if (copied) stateDescription = copiedMessage },
    ) {
        Icon(
            if (copied) Icons.Filled.Check else Icons.Filled.Link,
            contentDescription = stringResource(R.string.class_table_share_copy_link),
        )
    }
}
