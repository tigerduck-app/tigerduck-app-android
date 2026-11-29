package org.ntust.app.tigerduck.ui.screen.weblogin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.weblogin.WebPairing
import org.ntust.app.tigerduck.weblogin.map.WebLoginMapArea
import java.util.Date

/**
 * The sign-in's page, in the app's theme, light or dark: what is asking and the student's decision,
 * as the class table import's confirm step asks before it saves; then how it ended, each outcome
 * with its own message and the one way on it offers.
 */
@Composable
internal fun WebLoginDecisionPage(model: WebLoginModel, state: WebLoginState, onClose: () -> Unit, onOpenTigerSync: () -> Unit) {
    PageScaffold(
        // The question is the page's own heading while it is asked.
        title = if (state.step is WebLoginStep.Asking) "" else WebLoginCopy.SCANNER_TITLE,
        actions = {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = WebLoginCopy.CLOSE) }
        },
        // A full-screen dialog, so no host has padded the page.
        barWindowInsets = PageDefaults.systemBarWindowInsets,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.newerWaiting) NewerRequestWaiting()
            Box(Modifier.weight(1f)) { Step(model, state, onClose, onOpenTigerSync) }
        }
    }
}

/** Another request came while this page was shown: it waits, and the student is told so. */
@Composable
private fun NewerRequestWaiting() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(
            WebLoginCopy.NEWER_REQUEST_WAITING,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun Step(model: WebLoginModel, state: WebLoginState, onClose: () -> Unit, onOpenTigerSync: () -> Unit) {
    when (val step = state.step) {
        WebLoginStep.Scanning -> Unit
        WebLoginStep.Loading -> Loading()
        is WebLoginStep.Asking -> Asking(step, onApprove = model::approve, onDeny = model::deny)
        WebLoginStep.Approved -> Outcome(Icons.Filled.CheckCircle, WebLoginCopy.APPROVED, WebLoginCopy.DONE to onClose)
        WebLoginStep.Denied -> Outcome(Icons.Filled.Block, WebLoginCopy.DENIED, WebLoginCopy.DONE to onClose)
        is WebLoginStep.Ended -> Outcome(
            Icons.Filled.Info, endMessage(step.end), WebLoginCopy.DONE to onClose,
            (WebLoginCopy.SCAN_AGAIN to model::scanAgain).takeIf { state.fromScanner },
        )
        is WebLoginStep.Failed -> Outcome(
            Icons.Filled.WarningAmber, failureMessage(step.failure), WebLoginCopy.TRY_AGAIN to model::retry,
            WebLoginCopy.CLOSE to onClose,
        )
        WebLoginStep.NotSignedIn -> Outcome(
            Icons.Filled.Info, WebLoginCopy.NOT_SIGNED_IN, WebLoginCopy.TIGERSYNC_SETTINGS to onOpenTigerSync,
            WebLoginCopy.CLOSE to onClose,
        )
        WebLoginStep.Demo -> Outcome(Icons.Filled.Info, WebLoginCopy.DEMO, WebLoginCopy.DONE to onClose)
    }
}

internal fun endMessage(end: WebLoginEnd): String = when (end) {
    WebLoginEnd.EXPIRED -> WebLoginCopy.EXPIRED
    WebLoginEnd.USED -> WebLoginCopy.USED
    WebLoginEnd.CANCELLED -> WebLoginCopy.CANCELLED
    WebLoginEnd.DENIED -> WebLoginCopy.ALREADY_DENIED
    WebLoginEnd.NOT_FOUND -> WebLoginCopy.NOT_FOUND
    WebLoginEnd.INVALID_CODE -> WebLoginCopy.INVALID_CODE
}

internal fun failureMessage(failure: WebLoginFailure): String = when (failure) {
    WebLoginFailure.RATE_LIMITED -> WebLoginCopy.RATE_LIMITED
    WebLoginFailure.NO_NETWORK -> WebLoginCopy.NO_NETWORK
    WebLoginFailure.OTHER -> WebLoginCopy.FAILED
}

@Composable
private fun Loading() {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        CircularProgressIndicator()
        Text(WebLoginCopy.LOADING, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

/** How it ended: [message] under [icon], then [primary] and, when there is one, [secondary]. */
@Composable
private fun Outcome(icon: ImageVector, message: String, primary: Pair<String, () -> Unit>, secondary: Pair<String, () -> Unit>? = null) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Text(message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.size(8.dp))
        Button(onClick = primary.second, modifier = Modifier.fillMaxWidth()) { Text(primary.first) }
        secondary?.let { (label, onClick) ->
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label) }
        }
    }
}

/**
 * The pairing for the student to judge: the number to compare first, what is asking and from
 * where, the warning, and the two buttons last, so they are read before they are reached.
 */
@Composable
private fun Asking(step: WebLoginStep.Asking, onApprove: () -> Unit, onDeny: () -> Unit) {
    val pairing = step.pairing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            WebLoginCopy.TITLE,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        ConfirmationNumber(pairing.confirmationNumber)
        Details(pairing, step.secondsLeft)
        PairingMap(pairing)
        Warning()
        step.failure?.let {
            Text(failureMessage(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Decisions(step.sending, onApprove, onDeny)
    }
}

@Composable
private fun ConfirmationNumber(number: String) {
    ContentCard(applyOuterPadding = false) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                number,
                style = MaterialTheme.typography.displayMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 8.sp,
                // Read digit by digit, as it is compared.
                modifier = Modifier.semantics { contentDescription = number.toList().joinToString(" ") },
            )
            Text(WebLoginCopy.NUMBER_HINT, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Details(pairing: WebPairing, secondsLeft: Long?) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val requested = remember(pairing.createdAt) {
        pairing.createdAt?.let { android.text.format.DateFormat.getTimeFormat(context).format(Date.from(it)) }
    }
    ContentCard(applyOuterPadding = false) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DetailRow(WebLoginCopy.DEVICE, WebLoginFormat.device(pairing.client))
            DetailRow(WebLoginCopy.IP_ADDRESS, WebLoginFormat.network(pairing.client.network))
            DetailRow(WebLoginCopy.PLACE, WebLoginFormat.place(pairing.client, locale))
            requested?.let { DetailRow(WebLoginCopy.REQUESTED, it) }
            secondsLeft?.let { DetailRow(WebLoginCopy.EXPIRES_IN, WebLoginFormat.countdown(it)) }
        }
    }
}

@Composable
private fun DetailRow(title: String, value: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        )
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** The map, only with a point: without one the page draws none. */
@Composable
private fun PairingMap(pairing: WebPairing) {
    val point = WebLoginMapArea.pointOf(pairing.client) ?: return
    val locale = LocalConfiguration.current.locales[0]
    val label = WebLoginFormat.mapLabel(pairing.client, locale)
    WebLoginMap(
        point,
        label,
        WebLoginCopy.mapOf(WebLoginFormat.place(pairing.client, locale)),
        fromTaiwan = WebLoginMapArea.isFromTaiwan(pairing.client.country),
    )
}

@Composable
private fun Warning() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
        Text(WebLoginCopy.WARNING, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

/** Approve and Deny, both off while a decision is out, so a second tap sends nothing. */
@Composable
private fun Decisions(sending: WebLoginDecision?, onApprove: () -> Unit, onDeny: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onApprove, enabled = sending == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Label(WebLoginCopy.APPROVE, sending == WebLoginDecision.APPROVE)
        }
        OutlinedButton(onClick = onDeny, enabled = sending == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Label(WebLoginCopy.DENY, sending == WebLoginDecision.DENY)
        }
    }
}

/** A button's [text], with a spinner before it while its call is out. */
@Composable
private fun Label(text: String, sending: Boolean) {
    if (sending) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
    }
    Text(text)
}
