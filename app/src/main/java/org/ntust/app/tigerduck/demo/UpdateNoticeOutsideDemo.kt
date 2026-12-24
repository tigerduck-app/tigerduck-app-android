package org.ntust.app.tigerduck.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.network.ApiVersionGate

/**
 * Whether the backend no longer serves this version: it is below the minimum the maintainers set
 * ([belowMinimum], #611), or a request was answered with a 410. Never while [school] is the demo:
 * its requests are refused, but an answer to one sent before it began still lands on either, and
 * must not cover the demo. Leaving the demo shows again what still holds.
 */
@Composable
internal fun tooOldOutsideDemo(school: AccountSession, belowMinimum: StateFlow<Boolean>): Boolean {
    val retired by ApiVersionGate.isRetired.collectAsStateWithLifecycle()
    val below by belowMinimum.collectAsStateWithLifecycle()
    val demo by school.demoNow.collectAsStateWithLifecycle()
    return !demo && (retired || below)
}
