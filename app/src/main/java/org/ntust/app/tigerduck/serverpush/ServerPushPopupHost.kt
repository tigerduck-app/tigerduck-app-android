package org.ntust.app.tigerduck.serverpush

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog

/** The operator's popup [coordinator] holds, over whatever is on screen, until it is closed. */
@Composable
internal fun ServerPushPopupHost(coordinator: ServerPushPopupCoordinator) {
    val popup by coordinator.pending.collectAsStateWithLifecycle()
    popup?.let { req ->
        TigerDuckDialog(
            onDismissRequest = { coordinator.acknowledge() },
            title = req.title,
            message = req.body,
            confirmText = stringResource(android.R.string.ok),
            onConfirm = { coordinator.acknowledge() },
        )
    }
}
