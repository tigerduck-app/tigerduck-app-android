package org.ntust.app.tigerduck.ui.screen.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.analytics.AnalyticsLogger
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.ui.AppState
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val appState: AppState,
    private val authService: AuthService,
    private val analyticsLogger: AnalyticsLogger,
    val prefs: AppPreferences,
    @ApplicationScope appScope: CoroutineScope,
) : ViewModel() {

    // On the application's scope, off the main thread and past the wizard: see OnboardingSignIn.
    private val signIn = OnboardingSignIn(appScope, viewModelScope, authService::login)

    /**
     * The sign-in page's spinner and locks: on from the tap until the page has moved on, or until
     * the sign-in ends without signing in. Not [AuthService.isLoggingIn], which stays on while the
     * Moodle token and the backend login finish after the page has moved on.
     */
    val isLoggingIn: StateFlow<Boolean> = signIn.busy
    val loginError = authService.loginError
    val isSignedIn = authService.authState

    /**
     * The stored account, for the sign-in page's already-signed-in state.
     * A plain read: it cannot change while the wizard is up without a sign-in
     * that recomposes the page anyway.
     */
    val signedInStudentId: String?
        get() = authService.storedStudentId
    val systemPermissions = appState.systemPermissions

    /**
     * On once the account shows as signed in, until the page has moved on ([moveOn]): owed to
     * whichever page is there then, one made again meanwhile included.
     */
    val moveOwed: StateFlow<Boolean> = signIn.moveOwed

    /** Signs in; once the account shows as signed in, [moveOwed] turns on. */
    fun login(studentId: String, password: String) {
        signIn.start(studentId, password)
    }

    /** The page's move on with [scroll], on the main thread, while [moveOwed]; see OnboardingSignIn. */
    suspend fun moveOn(scroll: suspend () -> Unit) = signIn.moveOn(scroll)

    fun setAnalyticsEnabled(enabled: Boolean) {
        prefs.analyticsEnabled = enabled
        analyticsLogger.setEnabled(enabled)
    }

    fun setSyncEnabled(enabled: Boolean) {
        // Through AppState, not straight to prefs: it holds the observable
        // copy the settings screen and the revision poll read. Writing the
        // preference alone left them on the value from process start, which
        // an upgrade re-run makes visible — the user turns TigerSync off in
        // the wizard and lands on a settings screen that still says on.
        appState.cloudSyncEnabled = enabled
    }

    fun completeOnboarding() {
        appState.completeOnboarding()
    }
}
