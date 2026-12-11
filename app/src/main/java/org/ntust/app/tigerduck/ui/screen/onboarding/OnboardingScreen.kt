// The onboarding pager: page order, the permission and privacy gates,
// and what 'done' means. Page chrome is in OnboardingComponents.kt, the
// animated illustrations in OnboardingIcons.kt.

package org.ntust.app.tigerduck.ui.screen.onboarding

import android.app.Activity
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.AppUrls
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.TigerDuckSecureTextField
import org.ntust.app.tigerduck.ui.screen.debug.ApiEndpointDebugScreen
import org.ntust.app.tigerduck.ui.component.OutlinedAccountIdField
import org.ntust.app.tigerduck.ui.component.PasswordTrailingIcons
import org.ntust.app.tigerduck.ui.component.SecureScreen
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

private val isFdroidFlavor: Boolean
    get() = BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true)
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel = hiltViewModel()
) {
    // Pages (Play): 0 Welcome → 1 Privacy → 2 Sync → 3 Flavor info → 4 Login → 5 Permissions → 6 Ready.
    // Pages (fdroid): 0 Welcome → 1 Privacy → 2 Flavor info → 3 Login → 4 Permissions → 5 Ready.
    // The sync page is only shown on Play — fdroid doesn't have cloud sync.
    val showSyncPage = !isFdroidFlavor
    val pageCount = if (showSyncPage) 7 else 6
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()
    val isLoggingIn by viewModel.isLoggingIn.collectAsStateWithLifecycle()
    val loginError by viewModel.loginError.collectAsStateWithLifecycle()
    // Shown signed in once the page has moved on: until then the form keeps its spinner.
    val isSignedIn = viewModel.isSignedIn.collectAsStateWithLifecycle().value && !isLoggingIn

    var studentId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var privacyPolicyAccepted by remember { mutableStateOf(false) }
    var deleteAccountAccepted by remember { mutableStateOf(false) }
    var analyticsEnabled by rememberSaveable { mutableStateOf(viewModel.prefs.analyticsEnabled) }
    var syncEnabled by remember { mutableStateOf(viewModel.prefs.cloudSyncEnabled) }
    // Covers the pager with the API-endpoint editor. Someone running their
    // own backend has to point the app at it *before* signing in, because
    // the sign-in round-trip is one of the calls that goes there.
    // Saveable so an Activity recreation (a system dark-mode switch is not in
    // the manifest's configChanges) doesn't drop the user out of the editor.
    var showEndpointEditor by rememberSaveable { mutableStateOf(false) }

    // Track the furthest page the user has reached. The bottom-left forward
    // arrow is enabled only for pages already visited, so per-page gating
    // (privacy checkboxes, login) can't be bypassed on first traversal but
    // re-navigation between visited pages stays free.
    var maxVisitedPage by remember { mutableIntStateOf(0) }
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage > maxVisitedPage) {
            maxVisitedPage = pagerState.currentPage
        }
    }

    // Re-evaluated by the forward arrow on every recomposition so unchecking
    // the privacy boxes after visiting a later page can't re-cross the gate.
    val bothAccepted by remember {
        derivedStateOf { privacyPolicyAccepted && deleteAccountAccepted }
    }

    // The forward arrow may advance past a page only when (a) the page has
    // been visited before AND (b) any per-page gate on that page still holds.
    // Without (b), a user who reached the login page once could come back to
    // page 1, uncheck the privacy boxes, and forward-arrow past them again.
    fun canAdvanceFrom(page: Int): Boolean {
        if (page >= maxVisitedPage) return false
        if (page == 1 && !bothAccepted) return false
        return true
    }

    fun goToPage(page: Int): Job {
        // Mask any revealed password before the scroll animation starts.
        // animateScrollToPage flips pagerState.currentPage while the login
        // page (3) is still partly visible, so gating FLAG_SECURE on
        // currentPage alone would clear it mid-transition and expose the
        // plaintext to a screenshot (issue #88). Hiding the password first
        // means there is nothing sensitive on screen once the flag drops.
        passwordVisible = false
        return scope.launch { pagerState.animateScrollToPage(page) }
    }

    // System back on page 0, where OnboardingStepNavigation hands it over
    // (on the others it walks one page back): the same two-press-to-exit
    // pattern MainNavigation uses
    // (we're rendered before MainNavigation, so its BackHandler isn't live
    // yet — duplicate the logic here so the UX is consistent).
    val context = LocalContext.current
    val backPressExitHint = stringResource(R.string.app_exit_confirm_toast)
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    fun backOnFirstPage() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackPressMs < 2000L) {
            (context as? Activity)?.finish()
        } else {
            lastBackPressMs = now
            Toast.makeText(context, backPressExitHint, Toast.LENGTH_SHORT).show()
        }
    }

    // Block screenshots / screen-recording while the NTUST password is
    // revealed as plaintext on the login page (issue #88). FLAG_SECURE is
    // window-wide, so it is only raised while the eye toggle is on AND the
    // login page is the one on screen — which it is not while the endpoint
    // editor has replaced the pager.
    // Login page index shifts depending on whether the sync page is present.
    val loginPageIndex = if (showSyncPage) 4 else 3
    SecureScreen(
        secure = passwordVisible && pagerState.currentPage == loginPageIndex && !showEndpointEditor
    )

    if (showEndpointEditor) {
        // Replaces the pager rather than layering over it: the editor owns a
        // Scaffold with its own top bar and back affordance. In the main app
        // system back is the NavHost's pop, so the editor has no BackHandler
        // of its own; this one closes it, and the pager's own
        // (OnboardingStepNavigation) is not composed meanwhile, so back
        // doesn't page the hidden pager.
        BackHandler { showEndpointEditor = false }

        // The editor's top bar takes no window insets of its own, because in
        // the main app it is a NavHost destination the root Scaffold has
        // already padded by the system bars. Nothing does that up here, so
        // without this Box the back button and title sit under the status
        // bar and the camera cutout. The padding is the root Scaffold's own
        // insets (system bars plus display cutout) — top and sides, over the
        // page background — so the editor looks the same as when it is
        // opened from Settings.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(
                    ScaffoldDefaults.contentWindowInsets
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
        ) {
            ApiEndpointDebugScreen(onBack = { showEndpointEditor = false })
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Compute page indices that shift when the sync page is present (Play).
        val syncPageIndex = if (showSyncPage) 2 else -1
        val flavorPageIndex = if (showSyncPage) 3 else 2
        val permissionsPageIndex = if (showSyncPage) 5 else 4
        val readyPageIndex = if (showSyncPage) 6 else 5

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = false
        ) { page ->
            when (page) {
                0 -> OnboardingPageScaffold(
                    iconContent = { TigerDuckLogoIcon() },
                    title = stringResource(R.string.onboarding_welcome_title),
                    subtitle = stringResource(R.string.onboarding_welcome_subtitle),
                    actions = {
                        Button(
                            onClick = { goToPage(1) },
                            modifier = Modifier.fillMaxWidth(0.6f)
                        ) { Text(stringResource(R.string.action_next)) }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_welcome_description),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Start,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = ContentAlpha.SECONDARY),
                        modifier = Modifier.fillMaxWidth(0.9f),
                    )
                    Spacer(Modifier.height(4.dp))
                    LinkRow(
                        icon = Icons.Filled.Public,
                        label = stringResource(R.string.onboarding_welcome_website_label),
                        url = AppUrls.WEBSITE,
                    )
                    LinkRow(
                        icon = Icons.Filled.Code,
                        label = stringResource(R.string.onboarding_welcome_github_label),
                        url = AppUrls.GITHUB,
                    )
                }

                1 -> OnboardingPageScaffold(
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
                            onClick = { goToPage(2) },
                            enabled = bothAccepted,
                            modifier = Modifier.fillMaxWidth(0.6f)
                        ) { Text(stringResource(R.string.action_next)) }
                    },
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(0.9f)
                    ) {
                        PrivacyCheckRow(
                            label = stringResource(R.string.onboarding_privacy_policy_label),
                            url = AppUrls.PRIVACY_POLICY,
                            checked = privacyPolicyAccepted,
                            onCheckedChange = { privacyPolicyAccepted = it },
                        )
                        PrivacyCheckRow(
                            label = stringResource(R.string.onboarding_privacy_delete_account_label),
                            url = AppUrls.DELETE_ACCOUNT,
                            checked = deleteAccountAccepted,
                            onCheckedChange = { deleteAccountAccepted = it },
                        )
                    }
                    // Analytics opt-in: hide on fdroid where the logger is a no-op stub.
                    if (!isFdroidFlavor) {
                        Spacer(Modifier.height(12.dp))
                        AnalyticsOptInCard(
                            checked = analyticsEnabled,
                            onCheckedChange = {
                                analyticsEnabled = it
                                viewModel.setAnalyticsEnabled(it)
                            },
                        )
                    }
                }

                syncPageIndex -> {
                    // Cross-device sync opt-in — Play flavor only.
                    OnboardingPageScaffold(
                        iconContent = {
                            PulsingIcon(
                                icon = Icons.Filled.Cloud,
                                tint = onboardingBlue(),
                            )
                        },
                        title = stringResource(R.string.onboarding_sync_title),
                        subtitle = stringResource(R.string.onboarding_sync_description),
                        actions = {
                            Button(
                                onClick = { goToPage(flavorPageIndex) },
                                modifier = Modifier.fillMaxWidth(0.6f)
                            ) { Text(stringResource(R.string.action_next)) }
                        },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(0.9f),
                        ) {
                            SyncDataInfoRows()
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.onboarding_sync_toggle_label),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    Switch(
                                        checked = syncEnabled,
                                        onCheckedChange = {
                                            syncEnabled = it
                                            viewModel.setSyncEnabled(it)
                                        },
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.onboarding_sync_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = ContentAlpha.SECONDARY),
                            )
                            LinkRow(
                                icon = Icons.Filled.Info,
                                label = stringResource(R.string.settings_learn_more_backend),
                                url = AppUrls.LEARN_MORE_TIGERSYNC,
                            )
                            LinkRow(
                                icon = Icons.Filled.Shield,
                                label = stringResource(R.string.onboarding_privacy_policy_label),
                                url = AppUrls.PRIVACY_POLICY,
                            )
                            LinkRow(
                                icon = Icons.Filled.AccountCircle,
                                label = stringResource(R.string.onboarding_privacy_delete_account_label),
                                url = AppUrls.DELETE_ACCOUNT,
                            )
                        }
                    }
                }

                flavorPageIndex -> OnboardingPageScaffold(
                    iconContent = {
                        if (isFdroidFlavor) {
                            PulsingIcon(
                                icon = Icons.Filled.Info,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        } else {
                            PulsingIcon(
                                icon = Icons.Filled.Watch,
                                tint = onboardingRed(),
                            )
                        }
                    },
                    title = stringResource(
                        if (isFdroidFlavor) R.string.onboarding_flavor_fdroid_title
                        else R.string.onboarding_flavor_play_title
                    ),
                    subtitle = stringResource(
                        if (isFdroidFlavor) R.string.onboarding_flavor_fdroid_description
                        else R.string.onboarding_flavor_play_description
                    ),
                    actions = {
                        Button(
                            onClick = { goToPage(loginPageIndex) },
                            modifier = Modifier.fillMaxWidth(0.6f)
                        ) { Text(stringResource(R.string.action_next)) }
                    },
                ) {}

                loginPageIndex -> {
                    val focusManager = LocalFocusManager.current
                    OnboardingPageScaffold(
                        iconContent = { PersonKeyBadgeIcon(tint = onboardingGreen()) },
                        title = stringResource(R.string.onboarding_sign_in_title),
                        subtitle = stringResource(R.string.onboarding_sign_in_subtitle),
                        actions = {
                            SignInPageActions(
                                isSignedIn = isSignedIn,
                                isLoggingIn = isLoggingIn,
                                canSignIn = studentId.isNotBlank() && password.isNotBlank(),
                                onCheckServerStatus = { openUrl(context, AppUrls.SERVER_STATUS) },
                                onCustomEndpoint = { showEndpointEditor = true },
                                onSkip = { goToPage(permissionsPageIndex) },
                                onSignIn = {
                                    focusManager.clearFocus()
                                    viewModel.login(studentId, password) {
                                        password = ""
                                        goToPage(permissionsPageIndex)
                                    }
                                },
                                onNext = { goToPage(permissionsPageIndex) },
                            )
                        },
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(0.8f),
                        ) {
                            if (!isSignedIn) {
                                OutlinedAccountIdField(
                                    value = studentId,
                                    onValueChange = { raw ->
                                        studentId = raw.filter { ch -> !ch.isWhitespace() }.uppercase()
                                    },
                                    label = stringResource(R.string.sign_in_student_id),
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Next,
                                    onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                                    enabled = !isLoggingIn,
                                    autofillHint = android.view.View.AUTOFILL_HINT_USERNAME,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                TigerDuckSecureTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = { Text(stringResource(R.string.sign_in_password)) },
                                    shape = org.ntust.app.tigerduck.ui.component.FieldShape,
                                    textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                                    trailingIcon = if (!isLoggingIn) {
                                        {
                                            PasswordTrailingIcons(
                                                password = password,
                                                passwordVisible = passwordVisible,
                                                onClear = { password = ""; passwordVisible = false },
                                                onToggleVisibility = {
                                                    passwordVisible = !passwordVisible
                                                },
                                            )
                                        }
                                    } else null,
                                    enabled = !isLoggingIn,
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        keyboardType = KeyboardType.Password,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            focusManager.clearFocus()
                                            if (studentId.isNotBlank() && password.isNotBlank() && !isLoggingIn) {
                                                viewModel.login(studentId, password) {
                                                    password = ""
                                                    goToPage(permissionsPageIndex)
                                                }
                                            }
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { contentType = ContentType.Password },
                                )
                                if (loginError != null) {
                                    Text(
                                        text = loginError!!,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            } else {
                                // Named, not just ticked: the account shown is
                                // the one TigerSync will carry to the other
                                // devices, and a shared or mis-typed id is
                                // worth catching here rather than after the
                                // first sync.
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = onboardingGreen(),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.desktop_settings_signed_in_ntust),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = onboardingGreen(),
                                    )
                                }
                                viewModel.signedInStudentId?.let { id ->
                                    Text(
                                        text = id,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onBackground
                                            .copy(alpha = ContentAlpha.SECONDARY),
                                    )
                                }
                            }
                        }
                    }
                }

                permissionsPageIndex -> PermissionsPage(
                    systemPermissions = viewModel.systemPermissions,
                    onContinue = { goToPage(readyPageIndex) },
                )

                readyPageIndex -> OnboardingPage(
                    icon = Icons.Filled.CheckCircle,
                    iconTint = MaterialTheme.colorScheme.primary,
                    title = stringResource(R.string.onboarding_ready_title),
                    subtitle = stringResource(R.string.onboarding_ready_subtitle),
                    actions = {
                        OnboardingStartButton(
                            label = stringResource(R.string.onboarding_start_button),
                            onClick = { viewModel.completeOnboarding() },
                        )
                    },
                ) {}
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(96.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0f),
                            MaterialTheme.colorScheme.background,
                        ),
                    )
                ),
        )

        // Composed only while the pager shows: the endpoint editor has its
        // own back.
        OnboardingStepNavigation(
            page = pagerState.currentPage,
            canAdvance = canAdvanceFrom(pagerState.currentPage),
            isLoggingIn = isLoggingIn,
            onGoToPage = ::goToPage,
            onBackOnFirstPage = ::backOnFirstPage,
        )

        // Page indicator
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            repeat(pageCount) { i ->
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (pagerState.currentPage == i)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onBackground.copy(alpha = 0.3f)
                        )
                        .size(if (pagerState.currentPage == i) 10.dp else 8.dp)
                )
            }
        }
    }
}

/**
 * The sign-in page's buttons: Next once signed in, else the way out of a
 * failing sign-in and the sign-in itself. Neither Next nor Skip while a
 * sign-in runs: it cannot be stopped, so a student who skipped would be
 * signed in anyway, and its success would page the wizard on from
 * wherever they had gone. The Settings sign-in sheet cannot be closed
 * meanwhile either.
 */
@Composable
internal fun SignInPageActions(
    isSignedIn: Boolean,
    isLoggingIn: Boolean,
    canSignIn: Boolean,
    onCheckServerStatus: () -> Unit,
    onCustomEndpoint: () -> Unit,
    onSkip: () -> Unit,
    onSignIn: () -> Unit,
    onNext: () -> Unit,
) {
    if (isSignedIn) {
        // The session survived the upgrade, so this
        // page is a confirmation rather than a form —
        // an upgrading user is never asked to type a
        // password they already gave this install. A sign-in
        // here shows it once it has paged on, which it does as
        // the school takes the password: back on this page, the
        // rest of the sign-in may still be running.
        Button(
            onClick = onNext,
            enabled = !isLoggingIn,
            modifier = Modifier.fillMaxWidth(0.6f),
        ) { Text(stringResource(R.string.action_next)) }
    } else {
        // Ordered least-committal first: look at the
        // server, then repoint the app at a different
        // one, then give up and skip. A sign-in that
        // fails here has no other way to tell the user
        // whether the backend is the reason.
        TextButton(onClick = onCheckServerStatus) {
            Text(stringResource(R.string.settings_check_server_status))
        }
        // Not while a sign-in is in flight: it would
        // repoint the backend mid-round-trip, and its
        // completion pages the hidden pager on.
        TextButton(
            onClick = onCustomEndpoint,
            enabled = !isLoggingIn,
        ) {
            Text(stringResource(R.string.onboarding_custom_endpoint_button))
        }
        TextButton(onClick = onSkip, enabled = !isLoggingIn) {
            Text(
                stringResource(R.string.onboarding_skip_for_now),
                color = MaterialTheme.colorScheme.onBackground.copy(
                    alpha = if (isLoggingIn) ContentAlpha.DISABLED else ContentAlpha.SECONDARY,
                ),
            )
        }
        Button(
            onClick = onSignIn,
            enabled = canSignIn && !isLoggingIn,
            modifier = Modifier.fillMaxWidth(0.8f),
        ) {
            if (isLoggingIn) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(stringResource(R.string.onboarding_sign_in_button))
            }
        }
    }
}

/**
 * The wizard's back and forward arrows, and system back, which walks one
 * page back and hands page 0's press to [onBackOnFirstPage]. Forward is
 * gated to pages already visited ([canAdvance]) so per-page requirements
 * (privacy/login) still apply on first traversal. None of them moves while
 * a sign-in runs, for the reason [SignInPageActions] gives; system back is
 * taken and dropped then, rather than left to close the app.
 */
@Composable
internal fun BoxScope.OnboardingStepNavigation(
    page: Int,
    canAdvance: Boolean,
    isLoggingIn: Boolean,
    onGoToPage: (Int) -> Unit,
    onBackOnFirstPage: () -> Unit,
) {
    BackHandler {
        when {
            isLoggingIn -> Unit
            page > 0 -> onGoToPage(page - 1)
            else -> onBackOnFirstPage()
        }
    }
    FilledTonalIconButton(
        onClick = { onGoToPage(page - 1) },
        enabled = page > 0 && !isLoggingIn,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 24.dp, bottom = 40.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.action_back),
        )
    }
    FilledTonalIconButton(
        onClick = { onGoToPage(page + 1) },
        enabled = canAdvance && !isLoggingIn,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 24.dp, bottom = 40.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = stringResource(R.string.action_next),
        )
    }
}
