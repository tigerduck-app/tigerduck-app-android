package org.ntust.app.tigerduck.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.network.ApiVersionGate

/**
 * Whether the closable notice of a version no longer served is due: a request was answered with a
 * 410 that does not say so for the official backend ([ApiVersionGate.isRetired]). Never while
 * [school] is the demo: its requests are refused, but an answer to one sent before it began still
 * lands, and must not cover the demo. Leaving the demo shows again what still holds.
 */
@Composable
internal fun tooOldOutsideDemo(school: AccountSession): Boolean {
    val retired by ApiVersionGate.isRetired.collectAsStateWithLifecycle()
    val demo by school.demoNow.collectAsStateWithLifecycle()
    return !demo && retired
}

/** Whether this account's demo shows, for the required update ([org.ntust.app.tigerduck.update.RequiredUpdate]), which never covers it. */
internal val AccountSession.demoShowing: StateFlow<Boolean> get() = demoNow
