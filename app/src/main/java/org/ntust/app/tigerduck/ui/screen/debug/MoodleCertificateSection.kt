package org.ntust.app.tigerduck.ui.screen.debug

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * The Moodle backend page's certificate step: checks the site's certificate ([MoodleCertificateProbe])
 * and shows what the device makes of it ([CertificateLines]). A certificate the device does not
 * trust, such as the one a Moodle on an IP address made itself, may be pinned for this site, to be
 * kept with it at Save: trusted for this origin and this leaf alone, in this debug build. A pinned
 * site shows its pin, and a way to forget it.
 */
@Composable
internal fun MoodleCertificateSection(draft: MoodleBackendDraft, probe: MoodleCertificateProbe) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    Text("Check the certificate", style = MaterialTheme.typography.titleSmall)
    Text(
        "Connects to the site once, sending nothing but the TLS handshake and a HEAD of its front page, and shows its " +
            "certificate. One the device does not trust, such as a certificate a Moodle on an IP address made itself, " +
            "can be pinned: trusted for this site and this certificate alone, in this debug build.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = {
            val origin = draft.origin ?: return@OutlinedButton run { draft.badSite() }
            val site = MoodleSite.originOf(origin)
            checking = true
            scope.launch {
                val found = probe.check(origin)
                // A site edited meanwhile has a check of its own to come.
                if (draft.origin?.let(MoodleSite::originOf) == site) draft.check = found
                checking = false
            }
        },
        enabled = !checking && !draft.busy,
    ) { Text(if (checking) "Checking…" else "Check the certificate") }
    draft.check?.let { check ->
        val lines = CertificateLines.of(check, draft.pin)
        Text(lines.text, style = MaterialTheme.typography.bodySmall)
        if (lines.offersTrust && check is CertificateCheck.Untrusted) {
            Button(onClick = { draft.trust(check.leaf.sha256) }, enabled = !draft.busy) { Text("Trust this certificate") }
        }
    }
    draft.pin?.let { pin ->
        Text("Pinned: ${LeafInfo.grouped(pin)}", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = draft::forgetPin, enabled = !draft.busy) { Text("Forget the pin") }
    }
}
