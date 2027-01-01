package org.ntust.app.tigerduck.ui.screen.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.browser.CertificateInfo
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.component.spokenAs
import java.util.Date

/** The page certificate's details, and a copy of them as text. */
@Composable
internal fun BrowserCertificatePage(state: BrowserPageState, actions: BrowserActions, onBack: (() -> Unit)?) {
    val info = state.shownCertificate
    val locale = LocalConfiguration.current.locales[0]
    fun day(d: Date) = d.toInstant().atZone(TaipeiClock.zone).toLocalDate()
    fun date(d: Date?) = d?.let { DateText.fullDate(day(it)) } ?: "—"
    fun spokenDate(d: Date?) = d?.let { SpokenDates.date(day(it), locale) }
    val issuedTo = stringResource(R.string.browser_certificate_issued_to)
    val issuedBy = stringResource(R.string.browser_certificate_issued_by)
    val commonName = stringResource(R.string.browser_certificate_common_name)
    val organization = stringResource(R.string.browser_certificate_organization)
    val validity = stringResource(R.string.browser_certificate_validity)
    val notBefore = stringResource(R.string.browser_certificate_not_before)
    val notAfter = stringResource(R.string.browser_certificate_not_after)
    val fingerprint = stringResource(R.string.browser_certificate_fingerprint)
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PageTitle(stringResource(R.string.browser_certificate_title), onBack)
            if (info == null) {
                Text(stringResource(R.string.browser_certificate_none), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            if (state.certificateRefused) {
                InfoRow(Icons.Filled.GppBad, state.host.orEmpty(), stringResource(R.string.browser_certificate_invalid))
            } else if (!state.atRisk) {
                InfoRow(Icons.Filled.VerifiedUser, state.host.orEmpty(), stringResource(R.string.browser_certificate_valid))
            }
            CertificateGroup(issuedTo, listOf(commonName to info.issuedToName, organization to info.issuedToOrganization))
            CertificateGroup(issuedBy, listOf(commonName to info.issuedByName, organization to info.issuedByOrganization))
            CertificateGroup(
                validity,
                listOf(notBefore to date(info.validFrom), notAfter to date(info.validUntil)),
                spoken = listOf(spokenDate(info.validFrom), spokenDate(info.validUntil)),
            )
            info.sha256?.let { CertificateGroup(fingerprint, listOf("SHA-256" to it), monospace = true) }
            OutlinedButton(
                onClick = {
                    actions.copyCertificate(
                        certificateText(info, state.host, issuedTo, issuedBy, commonName, organization, validity, notBefore, notAfter, fingerprint, ::date),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.browser_certificate_copy)) }
        }
    }
}

/** The certificate as lines of text, under the same labels as the page shows. */
internal fun certificateText(
    info: CertificateInfo,
    host: String?,
    issuedTo: String,
    issuedBy: String,
    commonName: String,
    organization: String,
    validity: String,
    notBefore: String,
    notAfter: String,
    fingerprint: String,
    date: (Date?) -> String,
): String = buildString {
    host?.let { appendLine(it) }
    appendLine(issuedTo)
    appendLine("  $commonName: ${info.issuedToName ?: "—"}")
    appendLine("  $organization: ${info.issuedToOrganization ?: "—"}")
    appendLine(issuedBy)
    appendLine("  $commonName: ${info.issuedByName ?: "—"}")
    appendLine("  $organization: ${info.issuedByOrganization ?: "—"}")
    appendLine(validity)
    appendLine("  $notBefore: ${date(info.validFrom)}")
    appendLine("  $notAfter: ${date(info.validUntil)}")
    info.sha256?.let {
        appendLine(fingerprint)
        append("  SHA-256: $it")
    }
}.trimEnd()

/** [rows]' labels and values; [spoken] has what TalkBack reads for the values that are not read as drawn. */
@Composable
private fun CertificateGroup(title: String, rows: List<Pair<String, String?>>, monospace: Boolean = false, spoken: List<String?> = emptyList()) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                rows.forEachIndexed { i, (label, value) ->
                    if (i > 0) HorizontalDivider()
                    if (monospace) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SelectionContainer { Text(value ?: "—", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SelectionContainer(Modifier.weight(1f)) {
                                Text(
                                    value ?: "—",
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.fillMaxWidth().then(spoken.getOrNull(i)?.let(Modifier::spokenAs) ?: Modifier),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
