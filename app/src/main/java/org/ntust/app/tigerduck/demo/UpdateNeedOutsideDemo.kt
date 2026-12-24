package org.ntust.app.tigerduck.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.update.UpdateNeed

/**
 * What the student is told of this version ([UpdateNeed]), and nothing while [school] is the demo:
 * its requests are refused, but an answer to one sent before it began still lands in [belowMinimum],
 * or on the gate, and must not close the demo. Leaving the demo shows again what still holds.
 */
@Composable
internal fun updateNeedOutsideDemo(school: AccountSession, belowMinimum: StateFlow<Boolean>): UpdateNeed {
    val retired by ApiVersionGate.isRetired.collectAsStateWithLifecycle()
    val below by belowMinimum.collectAsStateWithLifecycle()
    val demo by school.demoNow.collectAsStateWithLifecycle()
    return if (demo) UpdateNeed.NONE else UpdateNeed.of(retired, below)
}
