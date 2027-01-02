package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.core.os.ConfigurationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.DepartingSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Snapshot consumed by the bulletin notification settings screen so users
 * (and us in support) can see whether the push pipeline is healthy.
 *
 * Carries no timestamps: the "last registration" / "last sync" times this
 * used to hold were display-only fields for the TigerSync status card's
 * relative-time rows, which spec §6 removes. Registration success/failure
 * is still tracked live via [isRegistered] / [lastError].
 */
data class PushDiagnostic(
    val hasFcmToken: Boolean,
    val isRegistered: Boolean,
    val lastError: String?,
)

/**
 * [PushDiagnostic.lastError] for a failure: its message, or "" when it has
 * none, which the status card shows as the generic "Failed" in the app's
 * language at the time (latestErrorText). Never its class name, which a
 * release build shortens to R8's name for it, such as "v44".
 */
internal fun Throwable.diagnosticText(): String = message?.takeUnless { it.isBlank() }.orEmpty()

/**
 * Coalesces the two events that trigger a server-side device registration —
 * an FCM token arriving and the user signing in — and POSTs once both are
 * available. Mirrors the iOS PushRegistrationService actor. A registration
 * that does not land is retried automatically; see [retryRegistrationIfDue].
 */
@Singleton
class PushRegistrationService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identity: PushIdentity,
    private val api: PushApiClient,
    private val authTokenManager: AuthTokenManager,
    private val appPreferences: AppPreferences,
    private val uiLanguage: UiLanguageMonitor,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val departingUnregister: DepartingDeviceUnregister,
    private val permissionReport: NotificationPermissionReport,
    /** What the backend was last told of this device, and when; a registration that would repeat it is skipped (#1051). */
    private val mark: RegistrationMark = RegistrationMark(context),
) {
    private val mutex = Mutex()
    private var fcmToken: String? = null
    private var debounceJob: Job? = null

    // Latched while unregister()'s API call is in flight so a token rotation or
    // FcmBootstrap restart between mutex release and HTTP completion can't
    // resurrect the row we're deleting under anon-$deviceId.
    private var isUnregistering = false

    // Bookkeeping for retryRegistrationIfDue(), guarded by [mutex]. Owed from
    // process start: the startup registration has not landed yet and, if
    // fetching its token fails, nothing else asks again. Timed on the
    // monotonic clock so a wall-clock change cannot shorten the backoff.
    private var registrationOwed = true
    private var consecutiveRegistrationFailures = 0
    private var lastRegistrationAttemptAt = SystemClock.elapsedRealtime()

    // Guarded by [mutex]. performRegister passes that have started and not
    // ended: a count, as one that unregister() cancelled can still be
    // finishing when the next starts.
    private var registrationsRunning = 0
    // Guarded by [mutex]. A registration asked for while one was running,
    // for endRegistration to start after it unless that one covered it.
    private var registrationAskedWhileRunning = false

    // Guarded by [mutex]. The backoff was started over while a registration
    // ran, whose failure then does not count; see failureCounts.
    private var streakResetWhileRunning = false

    // Guarded by [mutex]. Passes that registered the account and ended, and
    // the switch the last of them sent: for the switch's PATCH to tell
    // whether one crossed it; see updateCloudSyncEnabled.
    private var accountPassesEnded = 0
    private var lastAccountPass: RegistrationPass? = null

    // Guarded by [mutex]. The sign-in TigerSync was turned on in, which the backend refused: told
    // once a registration carried the switch on, which turns it on there all the same.
    private var takenOnOwed: SignIn? = null

    // The sign-in work starting here belongs to, read where it starts.
    @OptIn(StartsAccountWork::class)
    private fun signInNow() = authTokenManager.session.current

    // The TigerSync switch's PATCHes, in order; see SwitchPatches.
    private val switchPatches = SwitchPatches { enabled, signIn ->
        val held = api.updateDevicePreferences(identity.uuid(), signIn, cloudSyncEnabled = enabled)
        check(held.holdsCloudSync(enabled)) { "the backend kept TigerSync as it was" }
    }

    private val takenOn = MutableSharedFlow<SignIn>(extraBufferCapacity = 8)

    /**
     * Each sign-in under which TigerSync turned on was taken by the backend and recorded here
     * ([updateCloudSyncEnabled]), or, refused, carried on by the registration that followed: when
     * the pen pals it paused are read again, which a read as the switch flipped could have found
     * still paused (iOS AppEnvironment.cloudSyncEnabledDidChange).
     */
    val cloudSyncTakenOn: SharedFlow<SignIn> = takenOn.asSharedFlow()

    private val requests = DeviceRequests(identity, permissionReport::current, api::registerAnonymous)

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // The 同步內容 switches' PATCHes, in order; see SyncPreferencePatches.
    private val syncPreferences = SyncPreferencePatches(
        kept = prefs,
        stored = { syncPreferencesOf(appPreferences) },
        patch = { body, signIn -> api.updateDevicePreferences(identity.uuid(), signIn, body) },
        storeCourseSyncOff = { appPreferences.syncCourses = false },
    )

    // Tells the backend this build's version after an update; see startVersionReport.
    private val versionReport = VersionReport(prefs, scope, BuildConfig.VERSION_CODE.toLong(), System::nanoTime, ::sendVersion)

    private val _diagnostic = MutableStateFlow(loadInitialDiagnostic())
    val diagnostic: StateFlow<PushDiagnostic> = _diagnostic.asStateFlow()

    init {
        // The in-app language picker (SettingsViewModel.setAppLanguage) only
        // flips the local preference — nothing else re-registers the device,
        // so without this the server would keep composing push copy (the
        // Moodle-reauth notification most of all — it targets a device the
        // user hasn't opened lately, exactly the device most likely to be
        // stale) in the language the device happened to register with.
        // UiLanguageMonitor rather than the setting: on API 33+ the setting
        // changes before the new language reaches the context that
        // currentLocaleTag reads "Follow system" from, and a phone-language
        // change under "Follow system" never touches the setting at all.
        // PushRegistrationService is always constructed at app start
        // (AuthService depends on it and TigerDuckApp field-injects
        // AuthService eagerly), on both flavors, so this collector is live
        // before the language picker can fire.
        scope.launch {
            uiLanguage.changes.collect { syncLocalePreference() }
        }
    }

    suspend fun update(fcmToken: String) {
        val changed = mutex.withLock {
            if (isUnregistering) return@withLock false
            if (fcmToken == this.fcmToken) return@withLock false
            this.fcmToken = fcmToken
            true
        }
        if (changed) {
            updateDiagnostic { it.copy(hasFcmToken = true) }
            scheduleRegister()
        }
    }

    /**
     * Tells the backend this build's version if it may still hold the one before ([VersionReport]),
     * and holds back the gate's `app_version_retired` until it has. At app start, once the owed
     * sign-out has finished: a report sent before it would go as the account it is ending.
     */
    fun startVersionReport() {
        ApiVersionGate.holdsVersionRetirement = versionReport::holdsRetirement
        departingUnregister.awaitBeforeSending = versionReport::awaitAnswered
        versionReport.reportIfDue()
    }

    /**
     * The version report's registration, as the account signed in now; none before consent, with no
     * backend session (the demo has none) or during an unregister. The diagnostic is the token's.
     */
    private suspend fun sendVersion(): VersionReport.Outcome {
        val signIn = signInNow()
        if (!appPreferences.hasCompletedOnboarding || !authTokenManager.isLoggedIn) return VersionReport.Outcome.UNSENT
        if (mutex.withLock { isUnregistering }) return VersionReport.Outcome.UNSENT
        return try {
            permissionReport.registering(requests.versionRequest(currentLocaleTag()), signIn, api::register)
            VersionReport.Outcome.LANDED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "version report failed: ${e.logSummary()}")
            VersionReport.Outcome.after(e)
        }
    }

    /** A sign-in starts the backoff over, as iOS's `registerAgain` does. */
    suspend fun onSignedIn() {
        mutex.withLock {
            // Here, so that a registration out, whose end needs the lock, still covers this one.
            mark.signedIn(authTokenManager.loginsStored)
            startStreakOver()
            requestRegistration()
        }
    }

    /** Starts the backoff over, with [mutex] held; a pass running now does not count its failure. */
    private fun startStreakOver() {
        consecutiveRegistrationFailures = 0
        if (registrationsRunning > 0) streakResetWhileRunning = true
    }

    /**
     * Consent has landed — release the registration that [performRegister] was holding back.
     *
     * The FCM token usually arrives during onboarding, so by the time the user finishes there is a
     * token cached and nothing else that would re-trigger a register until the next sign-in or
     * token rotation. Without this the device would stay unannounced for the rest of the install
     * on a user who never signs in.
     */
    suspend fun onOnboardingCompleted() {
        scheduleRegister()
    }

    /**
     * Re-runs a device registration that has not landed in this process,
     * when [isRegistrationRetryDue] says one is due: the automatic stand-in
     * for the Sync Now button spec §6 removed. `FcmBootstrap` (play) calls it
     * on app foreground, from `BackgroundSyncWorker`, and when connectivity
     * returns; the fdroid `FcmBootstrap` never does.
     *
     * [currentToken] fetches the FCM token and is called only once a retry is
     * known to be due, so before consent nothing at all happens. The token is
     * fetched each time rather than taken from memory because a fetch that
     * failed at startup leaves none there. The registration itself goes
     * through [scheduleRegister] and so through every gate [performRegister]
     * applies to any registration: a token, consent, no unregister in flight.
     */
    suspend fun retryRegistrationIfDue(currentToken: suspend () -> String?) {
        if (!registrationRetryDue()) return
        val token = currentToken()?.takeIf { it.isNotBlank() } ?: run {
            // The fetch itself came back empty — a device with no network at
            // boot, which is the case this retry exists for. Recorded as a
            // failed attempt, or `millisSinceLastAttempt` keeps growing past
            // every backoff and each connectivity `onAvailable` fires a fresh
            // token fetch the instant it arrives, on every handover.
            recordRegistrationAttempt(landed = false)
            return
        }
        // Again: a registration may have started or landed during the fetch.
        if (!registrationRetryDue()) return
        val changed = mutex.withLock {
            if (isUnregistering) return
            (token != fcmToken).also { fcmToken = token }
        }
        if (changed) updateDiagnostic { it.copy(hasFcmToken = true) }
        scheduleRegister()
    }

    private suspend fun registrationRetryDue(): Boolean = mutex.withLock {
        isRegistrationRetryDue(
            hasCompletedOnboarding = appPreferences.hasCompletedOnboarding,
            registrationOwed = (registrationOwed || mark.hasLapsed()) && !isUnregistering,
            registrationPending = debounceJob?.isActive == true,
            consecutiveFailures = consecutiveRegistrationFailures,
            millisSinceLastAttempt = SystemClock.elapsedRealtime() - lastRegistrationAttemptAt,
        )
    }

    private suspend fun scheduleRegister() {
        mutex.withLock { requestRegistration() }
    }

    /** [scheduleRegister] with [mutex] already held. */
    private fun requestRegistration() {
        val request = RegistrationAttemptState(registrationOwed, consecutiveRegistrationFailures)
            .onRegistrationRequested(isUnregistering)
        registrationOwed = request.state.registrationOwed
        if (!request.startNow) return
        // Left to finish: a request already sent would not stop, and its failure could land after the
        // next registration's success. endRegistration takes this request up after it.
        if (registrationsRunning > 0) {
            registrationAskedWhileRunning = true
            return
        }
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(250) // coalesces the token + sign-in arrivals, so we only POST once
            RequestStop.awaitLifted() // due as soon as requests go on, with no failure counted
            performRegister()
        }
    }

    /**
     * Waits until no registration is debouncing or running on [scope],
     * including one started while it waits: for TigerSync taken on
     * ([updateCloudSyncEnabled]), and for tests, which cannot reach those
     * jobs otherwise.
     */
    internal suspend fun awaitRegistrations() {
        while (true) {
            val job = mutex.withLock { debounceJob } ?: return
            job.join()
            if (mutex.withLock { debounceJob === job }) return
        }
    }

    /**
     * Unregisters the device as the account that signed out, with [departing], the session the
     * sign-out took before it wiped the tokens; null when it had none. Kept until the server has
     * it, see [DepartingDeviceUnregister].
     */
    fun unregister(departing: DepartingSession?) {
        // The demo account registered nothing, so there is nothing to delete
        // and no server to tell. Read now rather than in the coroutine:
        // sign-out leaves demo mode straight after calling this.
        if (authTokenManager.session.isDemo) {
            scope.launch { updateDiagnostic { it.copy(isRegistered = false, lastError = null) } }
            return
        }
        mark.clear()
        val deviceId = identity.uuid()
        scope.launch {
            // Latch isUnregistering in the same critical section that cancels
            // the debounce so a token rotation or scheduleRegister fired during the API round-trip
            // can't resurrect the row we're deleting under anon-$deviceId. The token is kept: the
            // next sign-in registers with it at once, and nothing else in this process fetches one.
            mutex.withLock {
                debounceJob?.cancel()
                isUnregistering = true
                // A sign-out owes no registration: the row is being deleted on
                // purpose, and the next sign-in or token asks for a new one.
                registrationOwed = false
                consecutiveRegistrationFailures = 0
                registrationAskedWhileRunning = false
            }
            try {
                if (departing != null) {
                    departingUnregister.owe(deviceId, departing)
                    // Queued before the first try, so a process ended during
                    // it still has the debt sent; a run finding it paid ends.
                    DepartingUnregisterWorker.enqueue(context)
                }
                departingUnregister.send()
            } finally {
                // Always reset state so a cancelled coroutine (e.g. test scope
                // cancellation) can't leave isUnregistering latched true and
                // block all future scheduleRegister() calls.
                withContext(NonCancellable) {
                    mutex.withLock { isUnregistering = false }
                }
            }
            val hasToken = mutex.withLock { fcmToken != null }
            updateDiagnostic {
                PushDiagnostic(
                    hasFcmToken = hasToken,
                    isRegistered = false,
                    lastError = null,
                )
            }
            // A sign-in while the DELETE was out asked for a registration,
            // which the latch held back until now.
            mutex.withLock { if (registrationOwed) requestRegistration() }
        }
    }

    /**
     * BCP-47 tag for the language the app is actually displaying: the same
     * answer [AppLanguageManager.localizedContext] gives for
     * [AppPreferences.appLanguage]. Falls back to the application context's
     * locale only when the preference means "follow system" — see
     * [AppLanguageManager.resolveExplicitLocale].
     */
    private fun currentLocaleTag(): String? =
        AppLanguageManager.resolveExplicitLocale(appPreferences.appLanguage)?.toLanguageTag()
            ?: ConfigurationCompat.getLocales(context.resources.configuration)[0]?.toLanguageTag()

    /**
     * PATCH the device's locale alone in response to an in-app language
     * change, so server-composed push copy stops arriving in the old
     * language before the next unrelated registration event.
     *
     * Signed in only: the PATCH needs a session, and a signed-out device
     * has no `user_devices` row for `locale` to live on — a signed-out
     * device's next real registration (`DeviceRequests.announce`) will reach the
     * server anyway once it signs in, and `performRegister` always carries
     * the current tag.
     *
     * Deliberately a locale-only PATCH rather than a full [syncNow]: a full
     * re-register also re-sends the FCM token and re-announces the
     * anonymous device row on every language toggle, and reuses a
     * debounce/mutex built around the token/sign-in coalescing use case for
     * an unrelated trigger. The backend applies `locale` only when
     * non-null, so this narrow PATCH can't be clobbered by — or clobber —
     * any of the other preference PATCHes below.
     *
     * Silent and non-fatal by design: a failure here is never shown to the
     * user. Both lookups above sit inside the same runCatching as the PATCH
     * itself, so a failure here can't kill the language-change collector
     * in init — it stays alive and retries on the next language change.
     */
    private suspend fun syncLocalePreference() {
        val signIn = signInNow()
        if (!authTokenManager.isLoggedIn) return
        runCatching {
            val locale = currentLocaleTag() ?: return@runCatching
            val deviceId = identity.uuid()
            api.updateDevicePreferences(deviceId, signIn, locale = locale)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(TAG, "locale preference PATCH failed: ${e.logSummary()}")
        }
    }

    private suspend fun performRegister(): Boolean {
        // The demo account contacts no server, so there is nothing to register; report what a
        // registered device reports, rather than the refusal every request gets.
        if (authTokenManager.session.isDemo) {
            recordRegistrationAttempt(landed = true)
            updateDiagnostic { it.copy(isRegistered = true, lastError = null) }
            return true
        }
        // Snapshot token under the mutex so a concurrent token rotation or
        // updateServerPushOptOut can't flip state between read and POST.
        val token = mutex.withLock {
            // An unregister in flight is not an attempt at anything: the row is being deleted on
            // purpose, nothing is owed while it is, and moving the retry's clock here would space
            // out the registration the next sign-in asks for.
            if (isUnregistering) return false
            registrationsRunning++
            fcmToken
        }
        var pass: RegistrationPass? = null
        // The sign-in first: a sign-out during the pass stops its POST, rather than sending it as the
        // next account.
        val signIn = signInNow()
        try {
            val ended = registerWith(token, signIn)
            // Switches a PATCH may have lost, before the pass ends and what waits on it reads the pen
            // pals (iOS resendSyncPreferencesIfPending, awaited in the registration). The pass is
            // kept after: one a sign-out cancels here covers no registration asked meanwhile.
            if (ended.landed && ended.withAccount && syncPreferences.owed) syncPreferences.sendAll(signIn)
            pass = ended
            return ended.landed
        } finally {
            // Also after an unregister cancelled this pass, or the count stays up.
            withContext(NonCancellable) { endRegistration(token, pass, signIn) }
        }
    }

    /**
     * Ends a [performRegister] pass that sent [token]. A registration asked for while it ran starts
     * now, unless [ended] covered it: so a failure is followed at once rather than after the retry's
     * backoff, and a token or sign-in that arrived during the pass is still registered. One whose
     * [signIn] has ended covers nothing: the account it registered is not the next one's.
     */
    private suspend fun endRegistration(token: String?, ended: RegistrationPass?, signIn: SignIn) {
        mutex.withLock {
            val pass = ended?.takeIf { signIn.isCurrent }
            registrationsRunning--
            if (registrationsRunning == 0) streakResetWhileRunning = false
            if (pass != null && pass.landed && pass.withAccount) {
                accountPassesEnded++
                lastAccountPass = pass
                if (pass.syncOn) takenOnOwed?.let { takenOnOwed = null; if (it.isCurrent) takenOn.tryEmit(it) }
            }
            // The switch flipped while this pass was out: register again with
            // it as it is now, whatever else was asked meanwhile.
            if (pass?.leftSwitchBehind(appPreferences.cloudSyncEnabled) == true && authTokenManager.isLoggedIn) {
                registrationAskedWhileRunning = false
                requestRegistration()
                return@withLock
            }
            if (registrationsRunning > 0 || !registrationAskedWhileRunning) return@withLock
            registrationAskedWhileRunning = false
            val covered = pass?.covers(
                sentToken = token,
                tokenNow = fcmToken,
                signedInNow = authTokenManager.isLoggedIn,
                cloudSyncNow = appPreferences.cloudSyncEnabled,
            ) == true
            if (covered) registrationOwed = false else requestRegistration()
        }
    }

    private suspend fun registerWith(token: String?, signIn: SignIn): RegistrationPass {
        if (token == null) {
            // No token in this process — the fetch has never succeeded. This pass failed as surely as
            // a rejected POST does, so it has to climb the same backoff; without it the retry spins
            // on every trigger for as long as the device stays offline.
            recordRegistrationAttempt(landed = false, signIn = signIn)
            return RegistrationPass(landed = false)
        }
        // Nothing identifying leaves the device until the user has been through onboarding and seen
        // the privacy page. `fcmBootstrap.start()` runs from Application.onCreate and an FCM token
        // needs no permission, so without this the very first launch would announce the device id
        // and token before the user had agreed to anything. Mirrors iOS, where AppState only calls
        // `pushCoordinator.enable()` once `hasCompletedOnboarding` is true. `onOnboardingCompleted()`
        // re-fires this the moment consent lands, so the token is not lost.
        //
        // Recorded as an attempt that is not a failure: a device that has not consented is not
        // failing at anything, and no amount of retrying opens this gate — only the user finishing
        // onboarding does, and that registers immediately through `onOnboardingCompleted()`.
        // Climbing the backoff here would leave the first retry after consent spaced by half an
        // hour for no reason. Moving the clock alone is still right: this process did just run the
        // registration path.
        if (!appPreferences.hasCompletedOnboarding) {
            recordRegistrationAttempt(landed = false, countsAsFailure = false, signIn = signIn)
            return RegistrationPass(landed = false)
        }
        val signedIn = authTokenManager.isLoggedIn
        val syncOn = appPreferences.cloudSyncEnabled
        val content = registrationContent(token, signedIn, syncOn)
        // Said already today: nothing goes out. An account whose session is gone signs in, and says it anew.
        val saidToday = content != null && _diagnostic.value.lastError == null && mark.covers(content)
        if (saidToday && (signedIn || !authTokenManager.signInIfSignedOut())) {
            updateDiagnostic { it.copy(hasFcmToken = true, isRegistered = signedIn) }
            recordRegistrationAttempt(landed = true, signIn = signIn)
            return RegistrationPass(landed = true, withAccount = signedIn, syncOn = signedIn && syncOn)
        }
        return sendRegistration(token, signIn, syncOn, announced = content.takeUnless { signedIn }) { said, login ->
            // What changed since [said] was read makes the next one's differ, and that one is sent.
            if (said != null) signIn.ifCurrent { mark.keep(said, login) }
        }
    }

    /**
     * Both registrations of [registerWith]. [landed] hears what a pass the backend took whole said and
     * the login it went under: with no account, [announced] and null.
     */
    private suspend fun sendRegistration(
        token: String,
        signIn: SignIn,
        syncOn: Boolean,
        announced: String?,
        landed: (said: String?, login: Int?) -> Unit,
    ): RegistrationPass {
        // Announce the hardware first, every time, signed in or not. The two registrations answer
        // different questions — "which device is this" and "whose account is on it" — and only the
        // device one puts a row in the table custom-push targeting reads. Gating it on sign-in would
        // leave a device that signs in immediately just as unreachable as one that never does.
        val serverPush = !isServerPushOptedOut()
        val announceError = requests.announce(token, serverPushEnabled = serverPush)

        // Without an account there is no second registration to make. The backend links the two rows
        // on sign-in and unlinks them on sign-out, so nothing is delivered twice either way. An
        // account whose session is gone signs in first.
        if (!authTokenManager.signInIfSignedOut()) {
            updateDiagnostic {
                it.copy(
                    hasFcmToken = true,
                    // Not isRegistered, which the settings screen reads as cloud sync live: no
                    // account row exists. Custom push reaches this device; user-scoped push not.
                    lastError = announceError?.diagnosticText(),
                )
            }
            recordRegistrationAttempt(landed = announceError == null, signIn = signIn)
            if (announceError == null) landed(announced, null)
            return RegistrationPass(landed = announceError == null)
        }
        // Read past the wait for a sign-in, during which what it says can change.
        val login = authTokenManager.loginsStored
        val said = registrationContent(token, signedIn = true, syncOn, serverPush)
        return runCatching {
            val request = requests.registerRequest(token, currentLocaleTag())
            permissionReport.registering(request.copy(cloudSyncEnabled = syncOn), signIn) { r, s -> devicePushWrites.withLock { api.register(r.withPushSwitches(prefs), s) } }
        }.fold(
            onSuccess = {
                versionReport.recordLanded() // It carried this build's version.
                if (announceError == null) landed(said, login)
                updateDiagnostic {
                    it.copy(
                        hasFcmToken = true,
                        isRegistered = true,
                        lastError = null,
                    )
                }
                true
            },
            onFailure = { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "register failed: ${e.logSummary()}")
                updateDiagnostic { it.copy(lastError = e.diagnosticText()) }
                false
            },
        ).let { took ->
            recordRegistrationAttempt(landed = took, signIn = signIn)
            RegistrationPass(took, withAccount = true, syncOn = syncOn)
        }
    }

    /** What a registration with [token] would say now, for [mark]; null while the device's secret cannot be read. */
    private fun registrationContent(
        token: String, signedIn: Boolean, syncOn: Boolean, serverPush: Boolean = !isServerPushOptedOut(),
    ): String? = runCatching {
        val request = requests.registerRequest(token, currentLocaleTag()).copy(cloudSyncEnabled = syncOn).withPushSwitches(prefs)
        RegistrationMark.content(resolveAnnouncementEndpoint(appPreferences).url, signedIn, serverPush, request)
    }.getOrNull()

    /**
     * Records one pass through the registration path for the retry's backoff: always when it happened,
     * and what it did to the debt and the failure streak, which are the next account's once the pass's
     * [signIn] has ended.
     *
     * [countsAsFailure] `false` moves the clock without climbing the backoff ladder — for a gate that
     * is closed for a reason no retry can change (consent), as opposed to one that failed and should be
     * spaced out (no token, a rejected POST).
     */
    private suspend fun recordRegistrationAttempt(landed: Boolean, countsAsFailure: Boolean = true, signIn: SignIn? = null) {
        mutex.withLock {
            lastRegistrationAttemptAt = SystemClock.elapsedRealtime()
            if (signIn?.isCurrent == false) return@withLock
            val counts = countsAsFailure && failureCounts(streakResetWhileRunning)
            val next = RegistrationAttemptState(registrationOwed, consecutiveRegistrationFailures)
                .afterRegistrationAttempt(landed, counts)
            registrationOwed = next.registrationOwed
            consecutiveRegistrationFailures = next.consecutiveFailures
        }
    }

    /**
     * Re-registration retry, currently called by the debug API-endpoint
     * override screen's Save/Reset actions so a changed backend URL gets a
     * fresh registration immediately. `performRegister` already updates
     * `isRegistered` / `lastError` on both the success and the API-failure
     * path; this only has to cover the no-op paths performRegister itself
     * stays silent about, so a caller showing progress doesn't silently lie
     * about success once it stops.
     */
    suspend fun syncNow(): Boolean {
        mark.clear()
        val ok = performRegister()
        if (!ok) {
            // No "not signed in" case: signed out is a supported outcome now
            // that the announce registers the device on its own, and a failed
            // announce has already written the real error to the diagnostic —
            // stamping a reason over it would replace the cause with a
            // symptom.
            val reason = mutex.withLock {
                when {
                    isUnregistering -> "Unregister in progress"
                    fcmToken == null -> "Waiting for FCM token"
                    else -> null
                }
            }
            // Only stamp a reason when performRegister bailed *before* the API
            // call — register-API failures already set lastError themselves.
            if (reason != null) {
                updateDiagnostic { it.copy(lastError = reason) }
            }
        }
        return ok
    }

    /**
     * Atomic read-modify-write for the diagnostic snapshot. Concurrent
     * performRegister.onSuccess + unregister callers would otherwise lose
     * updates if both read .value, transformed, and wrote back without a lock.
     */
    private suspend fun updateDiagnostic(block: (PushDiagnostic) -> PushDiagnostic) {
        mutex.withLock {
            val next = block(_diagnostic.value)
            _diagnostic.value = next
            val editor = prefs.edit()
                .putBoolean(KEY_HAS_TOKEN, next.hasFcmToken)
                .putBoolean(KEY_REGISTERED, next.isRegistered)
            if (next.lastError == null) editor.remove(KEY_LAST_ERR)
            else editor.putString(KEY_LAST_ERR, next.lastError)
            editor.apply()
        }
    }

    private fun loadInitialDiagnostic(): PushDiagnostic = PushDiagnostic(
        hasFcmToken = prefs.getBoolean(KEY_HAS_TOKEN, false),
        isRegistered = prefs.getBoolean(KEY_REGISTERED, false),
        lastError = prefs.getString(KEY_LAST_ERR, null),
    )

    /** Current value of the user-facing server-push opt-out. Default `false`
     *  (i.e. opted in) on every flavor except fdroid, which is always read as
     *  opted out regardless of what is stored — see
     *  [effectiveServerPushOptedOut]. Reads SharedPreferences synchronously —
     *  safe for initial UI hydration in the settings screen. */
    fun isServerPushOptedOut(): Boolean =
        effectiveServerPushOptedOut(prefs.getBoolean(KEY_SERVER_PUSH_OPT_OUT, false))

    /** PATCH the backend, and persist the opt-out locally only once the
     *  backend has accepted it — a rejected change must not survive
     *  anywhere, not just in the in-memory switch
     *  ([ServerPushSwitch] goes back to the kept one). Returns `true` on full success (backend + local),
     *  `false` if the call failed, in which case the pref is left exactly
     *  where it was. `lastError` is surfaced via the diagnostic for the
     *  status card either way. See [applyOptOutIfAccepted] for the
     *  extracted, unit-tested invariant. No-ops on fdroid: the toggle that
     *  leads here is greyed out and off (`CloudSyncSettingsScreen`), but
     *  this is the actual boundary to the network call, so it is guarded
     *  here too rather than trusted to stay unreachable from the UI alone —
     *  the signed-in branch below has no FCM token dependency to fall back
     *  on the way [performRegister] does. Through [serverPush], the switch the pages show. */
    suspend fun updateServerPushOptOut(optOut: Boolean): Boolean = serverPush.change(on = !optOut) { sendServerPushOptOut(optOut) }

    val serverPush = ServerPushSwitch { !isServerPushOptedOut() }

    private suspend fun sendServerPushOptOut(optOut: Boolean): Boolean {
        if (BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true)) return false
        // Demo account: kept on the device, and reported as accepted.
        if (authTokenManager.session.isDemo) {
            prefs.edit().putBoolean(KEY_SERVER_PUSH_OPT_OUT, optOut).apply()
            updateDiagnostic { it.copy(lastError = null) }
            return true
        }
        val deviceId = identity.uuid()
        val signIn = signInNow()
        // An account whose session is gone signs in first, as its row is the
        // one that decides. Outside the mutex, which registrations wait on.
        val signedIn = authTokenManager.signInIfSignedOut()
        // Across the PATCH AND the pref write, so a concurrent performRegister (which snapshots under
        // the same mutex) can't read an in-flight value, and rapid toggle taps go out in order.
        // updateDiagnostic takes the mutex too, so it runs after, or it would deadlock.
        val error: String? = mutex.withLock {
            // Two different rows hold this flag, and which one decides
            // depends on whether there is an account. Signed in, operator
            // targeting reads `user_devices` and the PATCH owns it. Signed
            // out, targeting reads `device_registrations` and the PATCH has
            // no session to authenticate with — it would 401 and the setting
            // would never leave the device — so the announce carries it
            // instead. With no token yet there is no row to correct: the
            // attempt below is a no-op success, and the pref is stored so
            // the first announce will carry it. So it is when the backend
            // refuses the device secret and the next launch starts over
            // (DeviceRequests.sendOptOut).
            val token = if (isUnregistering) null else fcmToken
            val failure = applyOptOutIfAccepted(prefs, KEY_SERVER_PUSH_OPT_OUT, optOut) {
                if (signedIn) {
                    api.updateDevicePreferences(deviceId, signIn, serverPushEnabled = !optOut)
                } else if (token != null) {
                    requests.sendOptOut(token, serverPushEnabled = !optOut)
                }
            }
            failure?.let {
                Log.w(TAG, "server push preference update failed: ${it.logSummary()}")
                it.diagnosticText()
            }
        }
        // Clear stale errors on success, set them on failure — either way the
        // status card now reflects backend reachability for this PATCH.
        updateDiagnostic { it.copy(lastError = error) }
        return error == null
    }

    /**
     * Unlike [updateServerPushOptOut], this has no fdroid check of its own —
     * the toggle that reaches it is unreachable there (`CloudSyncSettingsScreen`),
     * and the network boundary is guarded once, for this and
     * [updateSyncPreferences] together, inside
     * [PushApiClient.updateDevicePreferences] — see `preferencesPatchBlockedOnFdroid`.
     *
     * Turning TigerSync on is how a user restarts sync, and the PATCH registers
     * nothing, so a failed registration, whose error stays on the status card
     * until one lands, is made again with the retry's backoff started over.
     * Also after a refused PATCH: the server answers 404 for a device it holds
     * no row for, and only a registration adds one. The refusal is still
     * thrown.
     *
     * The switch is recorded here once the server has accepted it, unless it
     * was flipped again meanwhile: turning it on fails closed, and so does a
     * turn-off a pen pal's question confirmed, which stays on until then
     * (`PausingSwitchSender`); a plain turn-off the caller records before this
     * runs (fail open). A registration sends the switch as it reads it when it
     * goes out, so one that crossed this PATCH registers again with the switch
     * as it is now: here for one that ended while the PATCH was out, in
     * endRegistration for one still running (tigerduck-app-android#200). The
     * PATCH goes under [signIn], the sign-in the flip was made in.
     */
    suspend fun updateCloudSyncEnabled(enabled: Boolean, signIn: SignIn = signInNow()) {
        val request = switchPatches.request()
        if (authTokenManager.session.isDemo) {
            if (enabled && switchPatches.isLatest(request)) appPreferences.cloudSyncEnabled = true
            return
        }
        // To its end once asked, past a screen that has gone, as iOS's lifecycle chain runs it: the
        // backend can take the PATCH after the caller stopped waiting, and it is recorded and told then.
        val passesBefore = withContext(NonCancellable) { mutex.withLock { accountPassesEnded } }
        var sent = false
        val refusal = try {
            sent = withContext(NonCancellable) { switchPatches.send(request, enabled, signIn) }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        }
        // Recorded here rather than by the caller once this returns, so a
        // registration that ends from now on reads it.
        val took = sent && refusal == null && switchPatches.isLatest(request)
        if (took) appPreferences.cloudSyncEnabled = enabled
        // To its end, though the screen that asked has gone: the switch is recorded already.
        withContext(NonCancellable) {
            mutex.withLock {
                if (switchPatches.isLatest(request)) {
                    takenOnOwed = signIn.takeIf { enabled && refusal != null }
                    // One that carried it on already ended while the PATCH was out.
                    if (takenOnOwed != null && accountPassesEnded != passesBefore && lastAccountPass?.syncOn == true) {
                        takenOnOwed = null
                        takenOn.tryEmit(signIn)
                    }
                }
                if (refusal != null) mark.lapse() // The registration below carries the switch on.
                if (enabled && _diagnostic.value.lastError != null) {
                    startStreakOver()
                    requestRegistration()
                } else if (
                    accountPassesEnded != passesBefore &&
                    lastAccountPass?.leftSwitchBehind(appPreferences.cloudSyncEnabled) == true &&
                    authTokenManager.isLoggedIn
                ) {
                    // A registration that read the switch before this PATCH ended
                    // while it was out; its request may have reached the server
                    // after this one. One still running is checked as it ends.
                    requestRegistration()
                }
            }
            // Told once the registrations out now have ended: one may be sending the switches owed, which
            // a read before then finds as the backend had them (iOS waits them out before the PATCH).
            if (took && enabled) {
                awaitRegistrations()
                takenOn.tryEmit(signIn)
            }
        }
        if (refusal != null) throw refusal
    }

    /**
     * Tells the backend the Moodle token stored now, as each return to the app does. The sign-in is
     * read before [storedToken]: a token read after a sign-out is the next account's, and goes
     * under its own sign-in or not at all.
     */
    suspend fun refreshMoodleCredentials(storedToken: () -> String?) {
        val signIn = signInNow()
        if (!authTokenManager.isLoggedIn) return
        val token = storedToken() ?: return
        val _ = runCatching { api.updateCredentials(token, signIn) }
    }

    /**
     * Sends every 同步內容 switch as stored when its turn among their PATCHes comes
     * ([SyncPreferencePatches]), on the application's scope, past the screen that flipped one
     * (iOS pushSyncPreferences' detached task), under the sign-in it was flipped in: the job, for
     * what waits on it. A failure is logged. See [updateCloudSyncEnabled]'s note on where the fdroid
     * guard lives.
     */
    fun updateSyncPreferences(): Job {
        val signIn = signInNow()
        if (authTokenManager.session.isDemo) return Job().apply { complete() }
        return scope.launch { syncPreferences.sendAll(signIn) }
    }

    /** Course sync off, which a pen pal's question confirmed, in turn with those PATCHes; see [SyncPreferencePatches.sendCourseSyncOff]. */
    suspend fun confirmCourseSyncOff(signIn: SignIn) = syncPreferences.sendCourseSyncOff(signIn)

    private companion object {
        const val TAG = "Push.Register"
        const val PREFS_NAME = "push_diagnostics"
        const val KEY_HAS_TOKEN = "has_token"
        const val KEY_REGISTERED = "registered"
        const val KEY_LAST_ERR = "last_error"
        const val KEY_SERVER_PUSH_OPT_OUT = "server_push_user_opt_out"
    }
}

/**
 * The effective server-push opt-out: fdroid is always read as opted out — it
 * never registers a push token to opt in or out of in the first place (no
 * FCM token) — regardless of what [storedOptOut] says.
 *
 * [flavor] defaults to [BuildConfig.FLAVOR] for the one production call
 * site, [PushRegistrationService.isServerPushOptedOut]. Tests pass it
 * explicitly instead, for the same reason
 * [org.ntust.app.tigerduck.data.preferences.effectiveCloudSyncEnabled] does:
 * a literal expectation on `BuildConfig.FLAVOR` would only hold under one
 * Gradle variant's unit-test task.
 */
internal fun effectiveServerPushOptedOut(storedOptOut: Boolean, flavor: String = BuildConfig.FLAVOR): Boolean =
    storedOptOut || flavor.equals("fdroid", ignoreCase = true)

/**
 * Whether [PushRegistrationService.retryRegistrationIfDue] should re-run a
 * device registration now. Spec §6 removed the Sync Now button, and a
 * registration that fails while the process stays warm (FCM, the hourly
 * worker and daily use all keep it warm) would otherwise wait for a sign-in,
 * a token rotation or the process dying, with no bound on how long that is.
 *
 * Due only when every one of these holds:
 * - [flavor] is not fdroid, which has no FCM token to register (its
 *   version goes by [VersionReport]);
 * - [hasCompletedOnboarding]: nothing identifying leaves the device before
 *   the user has been through onboarding and seen the privacy page, the
 *   same gate `performRegister` applies to every registration;
 * - [registrationOwed]: a registration was asked for in this process and
 *   none has landed since, so the retry is a no-op once one has;
 * - not [registrationPending]: one already debouncing or on the wire is not
 *   retried on top of itself;
 * - [millisSinceLastAttempt] has reached [registrationRetryBackoffMillis]
 *   for [consecutiveFailures], so a trigger that fires often (every resume)
 *   cannot turn into a loop.
 *
 * [flavor] defaults to [BuildConfig.FLAVOR]; tests pass it explicitly, for
 * the reason [effectiveServerPushOptedOut] gives.
 */
internal fun isRegistrationRetryDue(
    hasCompletedOnboarding: Boolean,
    registrationOwed: Boolean,
    registrationPending: Boolean,
    consecutiveFailures: Int,
    millisSinceLastAttempt: Long,
    flavor: String = BuildConfig.FLAVOR,
): Boolean {
    if (flavor.equals("fdroid", ignoreCase = true)) return false
    if (!hasCompletedOnboarding || !registrationOwed || registrationPending) return false
    return millisSinceLastAttempt >= registrationRetryBackoffMillis(consecutiveFailures)
}
