package org.ntust.app.tigerduck.ui.screen.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.AppUrls
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.analytics.AnalyticsLogger
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * The privacy page: the wizard's second, and shown again on its own ([PrivacyPageAgain]). Both
 * boxes open [onContinue]. [onLater], when given, is a second button under it, and [whatChanged] a
 * line above the boxes. The analytics switch is left out where there are none.
 */
@Composable
internal fun PrivacyPage(
    policyAccepted: Boolean,
    onPolicyAccepted: (Boolean) -> Unit,
    deleteAccountAccepted: Boolean,
    onDeleteAccountAccepted: (Boolean) -> Unit,
    analyticsEnabled: Boolean,
    onAnalyticsEnabled: (Boolean) -> Unit,
    continueLabel: String,
    onContinue: () -> Unit,
    whatChanged: String? = null,
    onLater: (() -> Unit)? = null,
) {
    val bothAccepted = policyAccepted && deleteAccountAccepted
    OnboardingPageScaffold(
        iconContent = { FlashingShieldLockIcon(tint = onboardingBlue()) },
        title = stringResource(R.string.onboarding_privacy_title),
        subtitle = stringResource(R.string.onboarding_privacy_subtitle),
        actions = {
            if (!bothAccepted) {
                Text(
                    text = stringResource(R.string.onboarding_privacy_continue_hint),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = ContentAlpha.SECONDARY),
                )
            }
            Button(
                onClick = onContinue,
                enabled = bothAccepted,
                modifier = Modifier.fillMaxWidth(0.6f)
            ) { Text(continueLabel) }
            if (onLater != null) {
                TextButton(onClick = onLater) { Text(stringResource(R.string.update_action_later)) }
            }
        },
    ) {
        if (whatChanged != null) {
            Text(
                text = whatChanged,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Start,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.fillMaxWidth(0.9f),
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(0.9f)
        ) {
            PrivacyCheckRow(
                label = stringResource(R.string.onboarding_privacy_policy_label),
                url = AppUrls.PRIVACY_POLICY,
                checked = policyAccepted,
                onCheckedChange = onPolicyAccepted,
            )
            PrivacyCheckRow(
                label = stringResource(R.string.onboarding_privacy_delete_account_label),
                url = AppUrls.DELETE_ACCOUNT,
                checked = deleteAccountAccepted,
                onCheckedChange = onDeleteAccountAccepted,
            )
        }
        // Analytics opt-in: hidden on fdroid, where the logger is a no-op stub.
        if (PrivacyPageBuild.OFFERS_ANALYTICS) {
            Spacer(Modifier.height(12.dp))
            AnalyticsOptInCard(checked = analyticsEnabled, onCheckedChange = onAnalyticsEnabled)
        }
    }
}

/** The page that owns the screen while [AppState.showsSetupPage]: the wizard, or the privacy page again. */
@Composable
internal fun SetupPage(appState: AppState, analyticsLogger: AnalyticsLogger) {
    if (appState.showOnboarding) {
        OnboardingScreen()
        return
    }
    PrivacyPageAgain(appState.privacyPage, initialAnalytics = appState.prefs.analyticsEnabled) {
        appState.prefs.analyticsEnabled = it
        analyticsLogger.setEnabled(it)
    }
}

/**
 * The privacy page over the whole screen for a student who agreed to an older one ([PrivacyPageState]),
 * before anything else the start would show. Later, and back, close it until the next start; the
 * analytics switch shows and moves the student's own.
 */
@Composable
internal fun PrivacyPageAgain(
    state: PrivacyPageState,
    initialAnalytics: Boolean,
    onAnalyticsEnabled: (Boolean) -> Unit,
) {
    var policyAccepted by rememberSaveable { mutableStateOf(false) }
    var deleteAccountAccepted by rememberSaveable { mutableStateOf(false) }
    var analytics by rememberSaveable { mutableStateOf(initialAnalytics) }
    BackHandler(onBack = state::postpone)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PrivacyPage(
            policyAccepted = policyAccepted,
            onPolicyAccepted = { policyAccepted = it },
            deleteAccountAccepted = deleteAccountAccepted,
            onDeleteAccountAccepted = { deleteAccountAccepted = it },
            analyticsEnabled = analytics,
            onAnalyticsEnabled = {
                analytics = it
                onAnalyticsEnabled(it)
            },
            continueLabel = stringResource(R.string.action_continue),
            onContinue = state::agree,
            whatChanged = PrivacyPageBuild.whatChanged?.let { stringResource(it) },
            onLater = state::postpone,
        )
    }
}

/**
 * The launch's notification prompt for a run that opened with the privacy page: [ask], once, after
 * the page has closed and nothing else is asking ([othersAsking]: What's New, which opens as the
 * page closes, comes first). Among what waits for the update notice, so never over one.
 */
@Composable
internal fun NotificationAskAfterPrivacyPage(state: PrivacyPageState, othersAsking: Boolean, ask: () -> Unit) {
    if (!state.owesNotificationAsk || othersAsking) return
    LaunchedEffect(state) {
        state.notificationAskDone()
        ask()
    }
}
