package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R

/**
 * The [avatar] at the top of a person's page, as iOS's `PersonPictureButton`: a button that opens
 * their own picture full screen ([onOpen]), labeled for TalkBack, with a spinner while it is [busy],
 * which takes no second tap. With [onOpen] null, as for initials, it is the avatar alone.
 */
@Composable
internal fun PersonPictureButton(onOpen: (() -> Unit)?, busy: Boolean, avatar: @Composable () -> Unit) {
    val label = stringResource(R.string.course_member_profile_picture)
    val button = if (onOpen == null) {
        Modifier
    } else {
        Modifier
            .clip(CircleShape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = label }
    }
    Box(button, contentAlignment = Alignment.Center) {
        avatar()
        if (busy) CircularProgressIndicator(Modifier.size(32.dp))
    }
}
