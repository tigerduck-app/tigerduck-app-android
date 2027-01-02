package org.ntust.app.tigerduck.push

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.AuthTokenManager.SignInAttempt
import org.ntust.app.tigerduck.auth.DepartingSession
import org.ntust.app.tigerduck.auth.followTypedSignIn
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.PendingUnregisterPrefs
import org.ntust.app.tigerduck.data.preferences.clearAllButOwedUnregister
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.backend.ApiBase
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.notification.BackgroundSyncWorker
import org.ntust.app.tigerduck.library.LibrarySession
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.settings.SettingsViewModel
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * [PushRegistrationService] registering the device again after a registration failed:
 * https://github.com/tigerduck-app/tigerduck-app-android/issues/194. Play only, as fdroid has
 * no FCM token and never registers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PushRegistrationServiceTest {

    private lateinit var context: Application
    private lateinit var prefs: AppPreferences
    private lateinit var tokens: V3TokenStore
    private lateinit var credentials: CredentialManager
    private val backend = FakeBackend()

    /** The token manager of the last [service]. */
    private lateinit var auth: AuthTokenManager

    /** The sign-out and its wipe, and the next student with a session of their own. */
    private fun nextStudentSignsIn() {
        auth.logout()
        auth.session.open()
        tokens.save("access-b", "refresh-b", expiresAt = Long.MAX_VALUE)
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        prefs = AppPreferences(context)
        prefs.hasCompletedOnboarding = true
        tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-test", Context.MODE_PRIVATE))
        credentials = CredentialManager(context.getSharedPreferences("credentials-identity-test", Context.MODE_PRIVATE))
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
    }

    /** A session whose access token needs no refresh. */
    private fun signIn() {
        tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
    }

    /** With [signsIn], a request that finds no session signs in as AuthService's sign-in does. */
    private fun TestScope.service(
        signedIn: Boolean = true,
        signsIn: Boolean = false,
        owedStore: PendingUnregisterStore = owed,
    ): PushRegistrationService {
        if (signedIn) signIn()
        val auth = AuthTokenManager(tokens, backend.client, prefs, deviceUuid = "device-1")
        this@PushRegistrationServiceTest.auth = auth
        if (signsIn) {
            auth.signInWithStoredAccount = { signIn ->
                runCatching {
                    auth.login("B00000000", "moodle", moodlePrivateToken = null, signIn = signIn)
                }.fold(onSuccess = { SignInAttempt.SIGNED_IN }, onFailure = { SignInAttempt.FAILED })
            }
        }
        return PushRegistrationService(
            context = context,
            identity = PushIdentity(prefs, context, credentials),
            api = PushApiClient(backend.client, prefs, auth, registrationMark = RegistrationMark(context)),
            authTokenManager = auth,
            appPreferences = prefs,
            uiLanguage = UiLanguageMonitor(prefs),
            scope = backgroundScope,
            departingUnregister = DepartingDeviceUnregister(
                owed = OwedUnregister(owedStore),
                deleteDevice = PushApiClient(backend.client, prefs, auth)::deleteDevice,
                refresh = auth::refreshDeparting,
                sessionAt = { _ -> auth.isLoggedIn },
                now = System::currentTimeMillis,
                endpoint = { resolveAnnouncementEndpoint(prefs).url },
            ),
            permissionReport = NotificationPermissionReport(
                { permission }, { "device-1" }, PushApiClient(backend.client, prefs, auth), { auth.isLoggedIn }, { prefs.hasCompletedOnboarding },
            ).also { permissionReport = it },
        )
    }

    /** The notification permission as the system reports it to the last [service]; none asked for by default. */
    private var permission: String? = null
    private lateinit var permissionReport: NotificationPermissionReport

    /** The unregister a sign-out owes, kept in memory. */
    private val owed = object : PendingUnregisterStore {
        private var entries = emptyList<PendingUnregister>()
        val pending get() = entries.singleOrNull()
        override fun load() = entries.toList()
        override fun save(pending: PendingUnregister): Boolean {
            entries = entries.filterNot { ApiBase.sameBackend(it.session.baseUrl, pending.session.baseUrl) } + pending
            return true
        }
        override fun clear(base: String?) {
            entries = if (base == null) emptyList() else entries.filterNot { ApiBase.sameBackend(it.session.baseUrl, base) }
        }
    }

    /** Registers "fcm-1" while the backend refuses it the way it refuses a request with no session. */
    private suspend fun PushRegistrationService.failRegistration() {
        backend.answer(REGISTER, 401)
        update("fcm-1")
        awaitRegistrations()
        assertNotNull("the registration failed", diagnostic.value.lastError)
    }

    /**
     * A registration carries the notification permission (#851), as iOS's register does, and once it
     * lands the permission counts as sent: a return to the app after it reports nothing.
     */
    @OptIn(org.ntust.app.tigerduck.auth.session.StartsAccountWork::class)
    @Test
    fun `a registration carries the notification permission, and a return after it reports none`() = runTest {
        permission = "allowed"
        val service = service()

        service.update("fcm-1")
        service.awaitRegistrations()
        permissionReport.sendIfChanged(auth.session.current)

        assertEquals("allowed", JSONObject(backend.received(REGISTER).single().body).getString("notification_permission"))
        assertEquals(emptyList<Any>(), backend.received(PREFERENCES))
    }

    // Which sign-in a request goes under

    /** Read before the sign-in it may set off: after it, the POST would go as the next student. */
    @Test
    fun `a registration whose sign-in a sign-out overtook goes unsent`() = runTest {
        val service = service(signedIn = false)
        auth.signInWithStoredAccount = {
            nextStudentSignsIn()
            SignInAttempt.SIGNED_IN
        }

        service.update("fcm-1")
        service.awaitRegistrations()

        assertEquals(emptyList<Any>(), backend.received(REGISTER))
    }

    /** Read before the token: a token read after a sign-out is the next student's. */
    @Test
    fun `the Moodle credentials go under the sign-in read before the token`() = runTest {
        val service = service()

        service.refreshMoodleCredentials {
            nextStudentSignsIn()
            "made-up-next-token"
        }

        assertEquals(emptyList<Any>(), backend.received(CREDENTIALS))
    }

    @Test
    fun `the Moodle credentials go with the sign-in that stands`() = runTest {
        val service = service()

        service.refreshMoodleCredentials { "made-up-token" }

        assertEquals(1, backend.received(CREDENTIALS).size)
    }

    @Test
    fun `the push opt-out reads its sign-in before the sign-in it may set off`() = runTest {
        val service = service(signedIn = false)
        auth.signInWithStoredAccount = {
            nextStudentSignsIn()
            SignInAttempt.SIGNED_IN
        }

        service.updateServerPushOptOut(true)

        assertEquals(emptyList<Any>(), backend.received(PREFERENCES))
    }

    /** It waits for the PATCH before it, and a sign-out can land in that wait. */
    @Test
    fun `a TigerSync flip that waited its turn goes unsent past its sign-in`() = runTest {
        val service = service()
        val onTheWire = backend.hold(PREFERENCES)
        val first = launch { service.updateCloudSyncEnabled(false) }
        onTheWire.arrived.await()
        val second = launch { val _ = runCatching { service.updateCloudSyncEnabled(true) } }
        testScheduler.runCurrent()

        nextStudentSignsIn()
        onTheWire.release(200)
        first.join()
        second.join()

        assertEquals("the next student's device row is left alone", 1, backend.received(PREFERENCES).size)
    }

    // Turning TigerSync on

    @Test
    fun `turning TigerSync on after a failed registration registers again and clears the error`() = runTest {
        val service = service()
        service.failRegistration()

        service.updateCloudSyncEnabled(true)
        service.awaitRegistrations()

        assertEquals(2, backend.received(REGISTER).size)
        assertNull(service.diagnostic.value.lastError)
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `turning TigerSync on registers again when the server refuses the switch, and still reports it`() = runTest {
        val service = service()
        service.failRegistration()
        // A device the server holds no row for: only a registration adds one.
        backend.answer(PREFERENCES, 404)

        val refused = runCatching { service.updateCloudSyncEnabled(true) }.exceptionOrNull()
        service.awaitRegistrations()

        assertTrue("pushCloudSyncEnabled records the switch only on success", refused is PushApiException)
        assertEquals(2, backend.received(REGISTER).size)
        assertNull(service.diagnostic.value.lastError)
    }

    @Test
    fun `turning TigerSync on while a registration with it off is on the wire registers it on`() = runTest {
        prefs.cloudSyncEnabled = false
        val service = service()
        service.failRegistration()
        val held = backend.hold(REGISTER)
        service.onSignedIn()
        held.arrived.await()

        // What the TigerSync switch does: the preference first, then the PATCH, which finds no row.
        prefs.cloudSyncEnabled = true
        backend.answer(PREFERENCES, 404)
        val _ = runCatching { service.updateCloudSyncEnabled(true) }
        held.release(200)
        service.awaitRegistrations()

        val sent = backend.received(REGISTER).map { JSONObject(it.body).getBoolean("cloud_sync_enabled") }
        assertEquals(listOf(false, false, true), sent)
    }

    @Test
    fun `turning TigerSync on after a registration went through sends no second one`() = runTest {
        val service = service()
        service.update("fcm-1")
        service.awaitRegistrations()

        service.updateCloudSyncEnabled(true)
        service.awaitRegistrations()

        assertEquals(1, backend.received(REGISTER).size)
    }

    private suspend fun TestScope.startAgain(token: String = "fcm-1", signedIn: Boolean = false) = service(signedIn = signedIn).also {
        it.update(token)
        it.awaitRegistrations()
    }

    private fun sent() = backend.received("POST /devices/anonymous").size to backend.received(REGISTER).size

    /** #1051: the hourly background work starts the process too. */
    @Test
    fun `a start within a day of a registration that landed sends nothing, unless what it says changed`() = runTest {
        startAgain(signedIn = true)
        assertEquals(1 to 1, sent())

        assertTrue("reads as registered", startAgain().diagnostic.value.isRegistered)
        assertEquals(1 to 1, sent())

        startAgain(token = "fcm-2")
        assertEquals(2 to 2, sent())
        prefs.cloudSyncEnabled = !prefs.cloudSyncEnabled
        startAgain(token = "fcm-2")
        assertEquals(3 to 3, sent())
        permission = "denied"
        startAgain(token = "fcm-2")
        assertEquals(4 to 4, sent())
    }

    @Test
    fun `a day later, after a sign-in, or once it lapsed, a start registers again`() = runTest {
        startAgain(signedIn = true)
        val kept = context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE)
        kept.edit().putLong("registered_at", System.currentTimeMillis() - RegistrationMark.VALID_MS).commit()
        startAgain()
        assertEquals(2 to 2, sent())

        startAgain().run { onSignedIn(); awaitRegistrations() }
        startAgain()
        assertTrue(sent().second >= 3)

        val before = sent().second
        RegistrationMark(context).lapse()
        startAgain()
        assertEquals(before + 1, sent().second)
    }

    private suspend fun PushRegistrationService.retryAnHourLater() {
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        retryRegistrationIfDue { "fcm-1" }
        awaitRegistrations()
    }

    /** The backend may have taken a change whose answer was lost, or hold no row of this device's. */
    @Test
    fun `a process that stays up registers again once a change of its preferences failed, but not after a sign-out`() = runTest {
        val service = startAgain(signedIn = true)
        val mark = RegistrationMark(context)
        service.retryAnHourLater()
        assertEquals(1 to 1, sent())

        for ((round, code) in listOf(404, 503).withIndex()) {
            backend.answer(PREFERENCES, code)
            assertTrue(runCatching { service.updateCloudSyncEnabled(true) }.isFailure)
            assertTrue(mark.hasLapsed())
            service.retryAnHourLater()
            assertEquals(round + 2, sent().second)
            assertFalse(mark.hasLapsed())
        }

        mark.clear()
        assertFalse(mark.hasLapsed())
    }

    @Test
    fun `turning TigerSync on starts the automatic retry's backoff over`() = runTest {
        val service = service()
        service.failRegistration()
        // Two more failures put the next automatic retry half an hour out.
        backend.answer(REGISTER, 401, 401)
        repeat(2) {
            service.onSignedIn()
            service.awaitRegistrations()
        }

        // The registration this makes fails as well.
        backend.answer(REGISTER, 401)
        service.updateCloudSyncEnabled(true)
        service.awaitRegistrations()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        service.retryRegistrationIfDue { "fcm-1" }
        service.awaitRegistrations()

        assertEquals("after one failure the retry is due in 30 s", 5, backend.received(REGISTER).size)
    }

    // A registration asked for while one is running

    @Test
    fun `a registration asked for while one is on the wire is not sent alongside it`() = runTest {
        val service = service()
        val held = backend.hold(REGISTER)
        service.update("fcm-1")
        held.arrived.await()

        service.onSignedIn()
        held.release(200)
        service.awaitRegistrations()

        assertEquals(1, backend.received(ANNOUNCE).size)
        assertEquals(1, backend.received(REGISTER).size)
        assertNull(service.diagnostic.value.lastError)
    }

    @Test
    fun `a registration that fails after another was asked for is followed at once`() = runTest {
        val service = service()
        val held = backend.hold(REGISTER)
        service.update("fcm-1")
        held.arrived.await()

        service.onSignedIn()
        held.release(401)
        service.awaitRegistrations()

        assertEquals(2, backend.received(REGISTER).size)
        assertNull(service.diagnostic.value.lastError)
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `a token that arrives while a registration is on the wire is registered after it`() = runTest {
        val service = service()
        val held = backend.hold(REGISTER)
        service.update("fcm-1")
        held.arrived.await()

        service.update("fcm-2")
        held.release(200)
        service.awaitRegistrations()

        val sent = backend.received(REGISTER).map {
            JSONObject(it.body).getJSONObject("push_token").getString("token_value")
        }
        assertEquals(listOf("fcm-1", "fcm-2"), sent)
    }

    @Test
    fun `a sign-in while a signed-out registration is on the wire registers the account once`() = runTest {
        val service = service(signedIn = false)
        val held = backend.hold(ANNOUNCE)
        service.update("fcm-1")
        held.arrived.await()

        signIn()
        service.onSignedIn()
        held.release(200)
        service.awaitRegistrations()

        // The pass reads the session after its announce, so it registers the account itself.
        val registrations = backend.received(REGISTER)
        assertEquals(1, registrations.size)
        assertEquals("Bearer access-1", registrations.single().authorization)
        assertTrue(service.diagnostic.value.isRegistered)
    }

    // A registration that finds no session

    @Test
    fun `a registration that finds no session signs in first and registers the account`() = runTest {
        val service = service(signedIn = false, signsIn = true)

        service.update("fcm-1")
        service.awaitRegistrations()

        assertEquals(1, backend.received(LOGIN).size)
        assertEquals(listOf<String?>(null), backend.received(ANNOUNCE).map { it.authorization })
        assertEquals("Bearer access-2", backend.received(REGISTER).single().authorization)
        assertTrue(service.diagnostic.value.isRegistered)
    }

    // The first-run page moves on as the account shows, before the typed sign-in's Moodle token
    // and backend login are back, so the wizard can end, and release the registration it held,
    // while they are still out. The registration announces the device, waits for that sign-in
    // instead of making one of its own, and registers the account once its login lands.

    @Test
    fun `onboarding ending during the typed sign-in's Moodle token registers the account once its login lands`() = runTest {
        onboardingEndsDuringTypedSignIn(loginOut = false)
    }

    @Test
    fun `onboarding ending while the typed sign-in's backend login is out registers the account once it lands`() = runTest {
        onboardingEndsDuringTypedSignIn(loginOut = true)
    }

    /**
     * What waits for the login goes on as it lands, and can register before the typed sign-in, held
     * up on a busy phone, asks for its own registration: that one has nothing left to say.
     */
    @Test
    fun `a typed sign-in that asks once the registration that waited for it has landed sends no second one`() = runTest {
        onboardingEndsDuringTypedSignIn(loginOut = true) { service ->
            awaitUntil { service.diagnostic.value.isRegistered }
            service.awaitRegistrations()
        }
    }

    /** Left out only when it would say the same: what changed since the login landed still goes out. */
    @Test
    fun `a typed sign-in that asks after that registration sends what changed since`() = runTest {
        onboardingEndsDuringTypedSignIn(loginOut = true, registrations = 2) { service ->
            awaitUntil { service.diagnostic.value.isRegistered }
            service.awaitRegistrations()
            permission = "denied"
        }
        assertEquals("denied", JSONObject(backend.received(REGISTER).last().body).getString("notification_permission"))
    }

    @Test
    fun `a sign-in after the one a registration waited for registers again`() = runTest {
        val service = service(signedIn = false, signsIn = true)
        service.update("fcm-1")
        service.awaitRegistrations()
        // The automatic sign-in's own, as AuthService asks for it.
        service.onSignedIn()
        service.awaitRegistrations()
        assertEquals(1, backend.received(REGISTER).size)

        // Ones that stored no session of their own, as when Moodle gave no token.
        for (registered in 2..4) {
            service.onSignedIn()
            service.awaitRegistrations()
            assertEquals(registered, backend.received(REGISTER).size)
        }

        auth.login("B00000000", "moodle", moodlePrivateToken = null, signIn = currentSignIn())
        service.onSignedIn()
        service.awaitRegistrations()
        assertEquals(5, backend.received(REGISTER).size)
    }

    // The next student's sign-in while the last one's registration is out

    private fun registeredAs() = backend.received(REGISTER).map { it.authorization }

    /** The debug page's, which no sign-out cancels, so that its answer still lands after one. */
    private suspend fun TestScope.registrationOut(service: PushRegistrationService): Pair<FakeBackend.Held, Job> {
        service.update("fcm-1")
        service.awaitRegistrations()
        val held = backend.hold(REGISTER)
        val running = launch { service.syncNow() }
        held.arrived.await()
        return held to running
    }

    @Test
    fun `the last student's registration, landing late, does not stand for the next student's`() = runTest {
        val service = service()
        val (held, running) = registrationOut(service)

        auth.logout()
        service.unregister(departing())
        awaitUntil { deletes().isNotEmpty() && owed.pending == null }
        testScheduler.advanceUntilIdle()
        nextStudentSignsIn()
        service.onSignedIn()
        held.release(200)
        running.join()
        service.awaitRegistrations()

        assertEquals(listOf("Bearer access-1", "Bearer access-1", "Bearer access-b"), registeredAs())
    }

    @Test
    fun `nor does it pay for the registration the next student is owed once the DELETE is done`() = runTest {
        val service = service()
        val (held, running) = registrationOut(service)
        val deleting = backend.hold(deleteEndpoint())

        auth.logout()
        service.unregister(departing())
        deleting.arrived.await()
        nextStudentSignsIn()
        service.onSignedIn()
        held.release(200)
        running.join()
        deleting.release(204)
        awaitUntil { owed.pending == null }
        testScheduler.advanceUntilIdle()
        service.awaitRegistrations()

        assertEquals(listOf("Bearer access-1", "Bearer access-1", "Bearer access-b"), registeredAs())
    }

    /** The app's own registration, which the sign-out cancels: its answer covers nobody. */
    @Test
    fun `a registration a sign-out cancelled does not stand for the next student's`() = runTest {
        val service = service()
        val held = backend.hold(REGISTER)
        service.update("fcm-1")
        held.arrived.await()

        auth.logout()
        service.unregister(departing())
        awaitUntil { deletes().isNotEmpty() && owed.pending == null }
        testScheduler.advanceUntilIdle()
        nextStudentSignsIn()
        service.onSignedIn()
        held.release(200)
        awaitUntil { registeredAs().size == 2 }
        service.awaitRegistrations()

        assertEquals(listOf("Bearer access-1", "Bearer access-b"), registeredAs())
    }

    @OptIn(org.ntust.app.tigerduck.auth.session.StartsAccountWork::class)
    private fun currentSignIn() = auth.session.current

    /** The same two, the other way around: the typed sign-in asks while that registration is out. */
    @Test
    fun `a typed sign-in that asks while the registration that waited for it is out sends no second one`() = runTest {
        val register = backend.hold(REGISTER)
        onboardingEndsDuringTypedSignIn(loginOut = true, asked = { register.release(200) }) { register.arrived.await() }
    }

    /** [beforeAsking] holds the typed sign-in between its login and its registration; [asked] is told after that. */
    private suspend fun TestScope.onboardingEndsDuringTypedSignIn(
        loginOut: Boolean,
        registrations: Int = 1,
        asked: () -> Unit = {},
        beforeAsking: suspend (PushRegistrationService) -> Unit = {},
    ) {
        prefs.hasCompletedOnboarding = false
        val service = service(signedIn = false)
        // AuthService's automatic sign-in, which a registration finding no session makes unless
        // a sign-in is under way; this one must wait for the typed one instead.
        var automaticSignIns = 0
        auth.signInWithStoredAccount = {
            automaticSignIns++
            SignInAttempt.FAILED
        }
        // The token arrives during the wizard, and nothing leaves the device yet.
        service.update("fcm-1")
        service.awaitRegistrations()
        assertEquals(emptyList<FakeBackend.Received>(), backend.received(ANNOUNCE))
        // The typed sign-in past the account showing, as AuthService.login runs it: the Moodle
        // token's harvest, then the backend login, each held.
        val underWay = CompletableDeferred<Unit>()
        val harvest = CompletableDeferred<Unit>()
        val login = backend.hold(LOGIN)
        val typed = launch(Dispatchers.Default) {
            auth.signInInteractively { signIn ->
                underWay.complete(Unit)
                harvest.await()
                runCatching { auth.login("B00000000", "moodle", moodlePrivateToken = null, signIn = signIn) }
                    .fold(onSuccess = { SignInAttempt.SIGNED_IN }, onFailure = { SignInAttempt.FAILED })
            }
            followTypedSignIn(startSettingsCopy = {}, gained = {}, register = { beforeAsking(service); service.onSignedIn() })
            asked()
        }
        underWay.await()
        if (loginOut) {
            harvest.complete(Unit)
            login.arrived.await()
        }

        prefs.hasCompletedOnboarding = true
        service.onOnboardingCompleted()
        awaitUntil { backend.received(ANNOUNCE).isNotEmpty() }
        // Time for the pass to reach its session check past the announce, the sign-in still out.
        withContext(Dispatchers.Default) { delay(300) }
        assertEquals("no account registration before its login lands", emptyList<FakeBackend.Received>(), backend.received(REGISTER))

        harvest.complete(Unit)
        // Answered during the wait: the registration that waited says it, and nothing is left for the next.
        permission = "allowed"
        login.release(200)
        typed.join()
        service.awaitRegistrations()

        assertEquals("the registration waited for the sign-in's login", 1, backend.received(LOGIN).size)
        assertEquals(0, automaticSignIns)
        assertEquals("registered the account once", List(registrations) { "Bearer access-2" }, backend.received(REGISTER).map { it.authorization })
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `turning server push off with no session signs in and sends it on the account's row`() = runTest {
        val service = service(signedIn = false, signsIn = true)

        assertTrue(service.updateServerPushOptOut(true))

        assertEquals(1, backend.received(LOGIN).size)
        val patch = backend.received(PREFERENCES).single()
        assertEquals("Bearer access-2", patch.authorization)
        assertEquals(false, JSONObject(patch.body).getBoolean("server_push_enabled"))
        assertEquals(emptyList<FakeBackend.Received>(), backend.received(ANNOUNCE))
    }

    /** The settings page closed with the request out: its view model's scope is cancelled. */
    @Test
    fun `a server push choice is kept once the backend takes it, though the page that asked has gone`() = runTest {
        val service = service()
        val held = backend.hold(PREFERENCES)
        val page = launch { service.updateServerPushOptOut(true) }
        held.arrived.await()

        page.cancel()
        held.release(200)
        page.join()

        assertTrue(service.isServerPushOptedOut())
    }

    /** Each page builds its own flows, as its view model does. */
    @Test
    fun `a page opened while a server push change is out shows it under way, then how it went`() = runTest {
        val service = service()
        val held = backend.hold(PREFERENCES)
        val first = launch { service.updateServerPushOptOut(true) }
        held.arrived.await()
        first.cancel()

        val on = service.serverPush.isOn(backgroundScope)
        val changing = service.serverPush.isChanging(backgroundScope)
        assertEquals(false, on.value)
        assertTrue("no tap meanwhile", changing.value)
        held.release(200)
        first.join()
        runCurrent()

        assertEquals(false, on.value)
        assertEquals(false, changing.value)
    }

    @Test
    fun `a page opened while a server push change is out goes back to the kept choice once it is refused`() = runTest {
        val service = service()
        val held = backend.hold(PREFERENCES)
        val first = launch { service.updateServerPushOptOut(true) }
        held.arrived.await()
        first.cancel()
        val on = service.serverPush.isOn(backgroundScope)
        var failures = 0
        backgroundScope.launch { service.serverPush.failures.collect { failures++ } }
        runCurrent()
        held.release(400)
        first.join()
        runCurrent()

        assertTrue(on.value)
        assertEquals(1, failures)
    }

    // The sign-out's unregister

    private fun departing() = DepartingSession(
        "access-1",
        "refresh-1",
        accessExpiresAt = Long.MAX_VALUE,
        baseUrl = resolveAnnouncementEndpoint(prefs).url.trimEnd('/'),
    )

    private fun deleteEndpoint() = "DELETE /v4/devices/" + PushIdentity(prefs, context, credentials).uuid()

    private fun deletes() = backend.received(deleteEndpoint())

    /** The unregister's request runs on the I/O dispatcher, out of the test scheduler's reach. */
    private suspend fun awaitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    private fun unregisterWork(): List<WorkInfo.State> =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(DepartingUnregisterWorker.UNIQUE_NAME).get().map { it.state }

    // The demo account, which registered nothing and has no server to tell

    @Test
    fun `the demo registers nothing, and reports what a registered device reports`() = runTest {
        val service = service()
        auth.session.signIns.startDemo()

        service.update("fcm-1")
        service.awaitRegistrations()

        assertEquals(emptyList<Any>(), backend.received(REGISTER))
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `the demo's push opt-out stays on the device, and reads as accepted`() = runTest {
        val service = service()
        auth.session.signIns.startDemo()

        assertTrue(service.updateServerPushOptOut(true))

        assertTrue(service.isServerPushOptedOut())
        assertEquals(emptyList<Any>(), backend.received(PREFERENCES))
    }

    /** The settings page's view model over [service]; of its other collaborators the switch reaches none. */
    private fun settingsPage(service: PushRegistrationService): SettingsViewModel {
        val sessions = testSessions(context)
        return SettingsViewModel(
            appState = bare<AppState>().also { it.set("librarySession", bare<LibrarySession>()) },
            analyticsLogger = bare(), authService = bare(), libraryService = bare(), credentials = credentials, prefs = prefs,
            courseColorStore = bare(), wearBridge = bare(), identity = PushIdentity(prefs, context, credentials),
            pushRegistration = service, pushApiClient = bare(), syncApiClient = bare(), semesterCatalog = bare(), dataCache = bare(),
            signOutLossCheck = bare(), debugFixtures = bare(), demoAccount = bare(), courseIgnoreSync = bare(), unsentMarks = bare(),
            pendingCourseOverrides = bare(), termResets = bare(), reenableCheck = bare(), importedClassTableStore = bare(),
            appScope = CoroutineScope(Dispatchers.Unconfined), context = context, pinManager = bare(), sessions = sessions, signOutPlans = bare(),
        )
    }

    @Test
    fun `the demo's server push switch on the settings page turns off and on again`() = runTest {
        val service = service()
        auth.session.signIns.startDemo()
        val page = settingsPage(service)
        assertTrue(page.serverPushOn.value)

        page.setServerPushOn(false)
        assertEquals(false, page.serverPushOn.value)
        assertTrue(service.isServerPushOptedOut())

        page.setServerPushOn(true)
        assertTrue(page.serverPushOn.value)
        assertEquals(false, service.isServerPushOptedOut())
        assertEquals(false, page.isTogglingServerPush.value)
    }

    @Test
    fun `the demo's TigerSync switch stays on the device`() = runTest {
        val service = service()
        auth.session.signIns.startDemo()

        service.updateCloudSyncEnabled(true)

        assertTrue(prefs.cloudSyncEnabled)
        assertEquals(emptyList<Any>(), backend.received(PREFERENCES))
    }

    @Test
    fun `the demo's sync preferences go nowhere`() = runTest {
        val service = service()
        auth.session.signIns.startDemo()

        service.updateSyncPreferences().join()

        assertEquals(emptyList<Any>(), backend.received(PREFERENCES))
    }

    @Test
    fun `the demo's sign-out deletes nothing, as it is still the demo when asked`() = runTest {
        val service = service(signedIn = false)
        auth.session.signIns.startDemo()

        service.unregister(departing())
        // Left at once, as the sign-out leaves demo mode straight after this call.
        auth.session.signIns.leaveDemo()
        runCurrent()

        assertEquals(emptyList<Any>(), deletes())
        assertNull(owed.pending)
    }

    @Test
    fun `a sign-out's unregister the server cannot take yet is kept and queued for later`() = runTest {
        val service = service(signedIn = false)
        backend.answer(deleteEndpoint(), 503)

        service.unregister(departing())
        awaitUntil { deletes().isNotEmpty() }

        assertEquals(listOf("Bearer access-1"), deletes().map { it.authorization })
        assertEquals("access-1", owed.pending?.session?.accessToken)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), unregisterWork())
    }

    @Test
    fun `a sign-out's unregister the server takes leaves nothing owed`() = runTest {
        val service = service(signedIn = false)

        service.unregister(departing())
        awaitUntil { owed.pending == null && deletes().isNotEmpty() }

        assertEquals(1, deletes().size)
        assertNull(owed.pending)
    }

    @Test
    fun `a full reset after an unregister that failed keeps it owed and queued`() = runTest {
        // The credential store the reset wipes, plainly: Robolectric has no keystore.
        val credentials = context.getSharedPreferences("credentials-test", Context.MODE_PRIVATE)
        val store = PendingUnregisterPrefs(credentials)
        val service = service(signedIn = false, owedStore = store)
        backend.answer(deleteEndpoint(), 503)

        service.unregister(departing())
        awaitUntil { deletes().isNotEmpty() && unregisterWork().isNotEmpty() }
        // What the full reset runs after the sign-out: the sign-out's effects stop the
        // background sync, and CredentialManager.clearAll() wipes the credentials.
        BackgroundSyncWorker.cancel(context)
        clearAllButOwedUnregister(credentials)

        assertEquals("access-1", store.load().singleOrNull()?.session?.accessToken)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), unregisterWork())
    }

    // Signing in again after a sign-out, in the same process

    private fun registrations() = backend.received(REGISTER)

    @Test
    fun `signing in again after a sign-out registers the device at once`() = runTest {
        val service = service()
        service.update("fcm-1")
        service.awaitRegistrations()
        assertEquals(1, registrations().size)

        // The sign-out: the session goes, then the unregister.
        tokens.clear()
        service.unregister(departing())
        awaitUntil { deletes().isNotEmpty() && owed.pending == null }
        testScheduler.advanceUntilIdle()
        // The next sign-in: AuthService stores the session, then asks for a registration.
        signIn()
        service.onSignedIn()
        service.awaitRegistrations()

        assertEquals(2, registrations().size)
        assertEquals("fcm-1", JSONObject(registrations().last().body).getJSONObject("push_token").getString("token_value"))
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `a sign-in during the sign-out's unregister registers the device once the DELETE is done`() = runTest {
        val service = service()
        service.update("fcm-1")
        service.awaitRegistrations()
        tokens.clear()
        val held = backend.hold(deleteEndpoint())

        service.unregister(departing())
        held.arrived.await()
        signIn()
        service.onSignedIn()
        testScheduler.advanceUntilIdle()
        // Not while the DELETE is out: it would delete the row the registration adds.
        assertEquals(1, registrations().size)

        held.release(204)
        awaitUntil { owed.pending == null }
        testScheduler.advanceUntilIdle()
        service.awaitRegistrations()

        assertEquals(2, registrations().size)
        assertTrue(service.diagnostic.value.isRegistered)
    }

    @Test
    fun `a sign-out with no session owes nothing`() = runTest {
        val service = service(signedIn = false)

        service.unregister(null)
        testScheduler.advanceUntilIdle()

        assertEquals(0, deletes().size)
        assertEquals(emptyList<WorkInfo.State>(), unregisterWork())
    }

    private companion object {
        const val LOGIN = "POST /auth/login"
        const val ANNOUNCE = "POST /devices/anonymous"
        const val REGISTER = "POST /devices/register"
        const val PREFERENCES = "PATCH /devices/preferences"
        const val CREDENTIALS = "PATCH /auth/credentials"
    }
}

/**
 * Answers every request in place of the backend, which nothing reaches: the interceptor never
 * calls proceed(). Each endpoint answers 200 unless a test queued another status for it, and a
 * [Held] answer keeps its request waiting until the test releases it.
 */
private class FakeBackend {
    class Received(val endpoint: String, val body: String, val authorization: String?)

    class Held {
        val arrived = CompletableDeferred<Unit>()
        private val reply = CompletableFuture<Int>()

        fun release(code: Int) {
            reply.complete(code)
        }

        fun await(): Int = reply.get(10, TimeUnit.SECONDS)
    }

    private val received = CopyOnWriteArrayList<Received>()
    private val queued = ConcurrentHashMap<String, ConcurrentLinkedQueue<Any>>()

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain -> answer(chain.request()) }
        .build()

    fun answer(endpoint: String, vararg codes: Int) {
        codes.forEach { queue(endpoint).add(it) }
    }

    fun hold(endpoint: String): Held = Held().also { queue(endpoint).add(it) }

    fun received(endpoint: String): List<Received> = received.filter { it.endpoint == endpoint }

    private fun queue(endpoint: String) = queued.getOrPut(endpoint) { ConcurrentLinkedQueue() }

    private fun answer(request: Request): Response {
        val path = request.url.encodedPath
        val endpoint = request.method + " " + when {
            path.endsWith("/devices/anonymous") -> "/devices/anonymous"
            path.endsWith("/devices/register") -> "/devices/register"
            path.endsWith("/auth/login") -> "/auth/login"
            path.endsWith("/auth/credentials") -> "/auth/credentials"
            // Its path holds the install's device id.
            path.endsWith("/preferences") -> "/devices/preferences"
            else -> path
        }
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        received += Received(endpoint, body, request.header("Authorization"))
        val code = when (val next = queued[endpoint]?.poll()) {
            is Held -> {
                next.arrived.complete(Unit)
                next.await()
            }
            is Int -> next
            else -> 200
        }
        val reply = when {
            code !in 200..299 -> """{"detail":"refused"}"""
            endpoint == "POST /auth/login" ->
                """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":900,"device_id":"device-1"}"""
            // As the backend answers a PATCH: every switch it holds, with the ones this one turned.
            endpoint.endsWith("/devices/preferences") -> JSONObject("""{"device_id":"device-1","cloud_sync_enabled":true}""").apply {
                val sent = JSONObject(body.ifBlank { "{}" })
                sent.keys().forEach { put(it, sent.get(it)) }
            }.toString()
            else -> """{"device_id":"device-1","push_token_id":1,"cloud_sync_enabled":true}"""
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .body(reply.toResponseBody("application/json".toMediaType()))
            .build()
    }
}
