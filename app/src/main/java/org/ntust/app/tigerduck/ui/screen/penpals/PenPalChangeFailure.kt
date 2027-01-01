package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog

/**
 * Why a change of a pen pal did not go through, which names the dialog (iOS PenPalSwitchesModel.Failure,
 * tigerduck-app#1230): the network only when the backend was never reached ([of]).
 */
enum class PenPalChangeFailure(@param:StringRes val title: Int) {
    /** The backend could not be reached. */
    OFFLINE(R.string.error_network_unavailable),

    /** A switch the backend answered but did not take, or the list could not keep. */
    CHANGE(R.string.pen_pal_change_failed),

    /** An end the backend answered but did not take, or the list could not drop. */
    END(R.string.pen_pal_end_failed),

    /** A nickname the list could not keep. */
    SAVE(R.string.bulletin_save_failed_title),
    ;

    companion object {
        /**
         * What [error] is told as: [OFFLINE] when the device never reached the backend, else
         * [failed]. That is a transport failure ([isOffline]), the one that kept the session's
         * renewal from an answer included, which the [NotSignedInException] of a request with no
         * header carries; or a request with no session at all while the device has no network.
         */
        fun of(error: Exception, failed: PenPalChangeFailure, hasNetwork: () -> Boolean): PenPalChangeFailure =
            if (isOffline(error) || (error is NotSignedInException && !hasNetwork())) OFFLINE else failed
    }
}

/** Tells a change that did not go through. */
@Composable
internal fun PenPalChangeFailedDialog(failure: PenPalChangeFailure, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(failure.title),
        confirmText = stringResource(R.string.action_got_it),
    )
}
