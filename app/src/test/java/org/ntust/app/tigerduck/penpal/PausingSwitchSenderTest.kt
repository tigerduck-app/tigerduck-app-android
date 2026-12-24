package org.ntust.app.tigerduck.penpal

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.push.COURSE_SYNC_OFF
import org.ntust.app.tigerduck.push.DepartingDeviceUnregister
import org.ntust.app.tigerduck.push.NotificationPermissionReport
import org.ntust.app.tigerduck.push.OwedUnregister
import org.ntust.app.tigerduck.push.PendingUnregister
import org.ntust.app.tigerduck.push.PendingUnregisterStore
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.push.PushRegistrationService
import org.ntust.app.tigerduck.push.SyncPreferencePatches
import org.ntust.app.tigerduck.push.preferencesPatchBlockedOnFdroid
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * A switch a pen pal's question confirmed goes off on this phone only once the backend took it
 * (iOS PushRegistrationService.confirmOff, PushRegistrationServiceTests.confirmedTurnOff): TigerSync
 * through the queue its every PATCH takes, so a registration crossing it registers again with the
 * switch off, and course sync alone, before its screen sends every switch again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PausingSwitchSenderTest {

    private lateinit var context: Application
    private lateinit var prefs: AppPreferences
    private lateinit var auth: AuthTokenManager

    private val client = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    /** Each preferences PATCH's body and each registration's, in order. */
    private val patches = CopyOnWriteArrayList<JSONObject>()
    private val registers = CopyOnWriteArrayList<JSONObject>()
    private val events = CopyOnWriteArrayList<String>()

    // When set, the next PATCH waits at the backend until it completes.
    @Volatile private var heldPatch: CompletableFuture<Unit>? = null
    // The backend answers every PATCH with 503, or with every switch still on.
    @Volatile private var failing = false
    @Volatile private var keepsOn = false

    @Before
    fun setUp() {
        ApiVersionGate.resetForTesting()
        context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        prefs = AppPreferences(context).apply {
            hasCompletedOnboarding = true
            announcementApiBaseUrlOverride = "http://127.0.0.1:9/v4"
        }
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pausing-switch-test", Context.MODE_PRIVATE))
        tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        auth = AuthTokenManager(tokens, client, prefs, deviceUuid = "device-1")
    }

    private fun answer(request: Request): Response {
        val path = request.url.encodedPath
        val sent = JSONObject(Buffer().also { request.body?.writeTo(it) }.readUtf8().ifBlank { "{}" })
        val (code, body) = when {
            path.endsWith("/devices/register") -> {
                registers += sent
                events += "register"
                200 to """{"device_id":"device-1","push_token_id":1}"""
            }
            path.endsWith("/preferences") -> {
                patches += sent
                // Claimed before it is announced: a test that sets the next PATCH's hold once it sees
                // this one cannot have it taken by this one instead.
                val held = synchronized(this) { heldPatch.also { heldPatch = null } }
                events += "> patch"
                held?.get(10, TimeUnit.SECONDS)
                events += "< patch"
                if (failing) {
                    503 to """{"error":"unavailable"}"""
                } else {
                    // The backend answers with every switch it holds: all on, but what this PATCH turned.
                    val held = JSONObject("""{"device_id":"device-1","sync_courses":true,"cloud_sync_enabled":true}""")
                    if (!keepsOn) sent.keys().forEach { held.put(it, sent.get(it)) }
                    200 to held.toString()
                }
            }
            else -> 200 to "{}"
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun TestScope.service(): PushRegistrationService {
        // Never the real backend, even past the answering one.
        check(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val credentials = CredentialManager(context.getSharedPreferences("credentials-pausing-switch-test", Context.MODE_PRIVATE))
        return PushRegistrationService(
            context = context,
            identity = PushIdentity(prefs, context, credentials),
            api = PushApiClient(client, prefs, auth),
            authTokenManager = auth,
            appPreferences = prefs,
            uiLanguage = UiLanguageMonitor(prefs),
            scope = backgroundScope,
            departingUnregister = DepartingDeviceUnregister(
                owed = OwedUnregister(object : PendingUnregisterStore {
                    override fun load() = emptyList<PendingUnregister>()
                    override fun save(pending: PendingUnregister) = true
                    override fun clear(base: String?) = Unit
                }),
                deleteDevice = PushApiClient(client, prefs, auth)::deleteDevice,
                refresh = auth::refreshDeparting,
                sessionAt = { _ -> auth.isLoggedIn },
                now = System::currentTimeMillis,
                endpoint = { resolveAnnouncementEndpoint(prefs).url },
            ),
            permissionReport = NotificationPermissionReport(
                { null }, { "device-1" }, PushApiClient(client, prefs, auth), { auth.isLoggedIn }, { prefs.hasCompletedOnboarding },
            ),
        )
    }

    private fun sender(registration: PushRegistrationService) = PausingSwitchSender(registration, DemoPenPals())

    private suspend fun awaitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    private fun assumePlay() = assumeFalse("F-Droid has no TigerSync to turn off", BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))

    @Test
    fun `TigerSync goes off on this phone only once the backend took it`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val patch = CompletableFuture<Unit>().also { heldPatch = it }
        val sender = sender(service())

        val off = async(Dispatchers.Default) { sender.confirmOff(PenPalPausingSwitch.TIGER_SYNC, testSignIn()) }
        awaitUntil { events.contains("> patch") }
        assertTrue("still on while the backend has not answered", prefs.cloudSyncEnabled)
        patch.complete(Unit)
        off.await()

        assertFalse(prefs.cloudSyncEnabled)
        assertEquals("""{"cloud_sync_enabled":false}""", patches.single().toString())
    }

    @Test
    fun `course sync off goes alone, and is stored off on this phone once the backend took it, the rest left to the screen`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        prefs.syncCourses = true
        prefs.syncCourseColors = true
        val patch = CompletableFuture<Unit>().also { heldPatch = it }

        val off = async(Dispatchers.Default) { sender(service()).confirmOff(PenPalPausingSwitch.COURSES, testSignIn()) }
        awaitUntil { events.contains("> patch") }
        assertTrue("still on while the backend has not answered", prefs.syncCourses)
        patch.complete(Unit)
        off.await()

        assertEquals("""{"sync_courses":false}""", patches.single().toString())
        assertFalse(prefs.syncCourses)
        assertTrue(prefs.syncCourseColors)
        assertTrue(prefs.cloudSyncEnabled)
    }

    /**
     * Every switch sent from the screen while a confirmed course-off is out was read with course
     * sync still on: it goes after the turn-off, and reads the switch as the turn-off left it, so
     * the backend does not end up sharing the courses again (iOS PatchChains.syncPreferences).
     */
    @Test
    fun `every switch sent while course sync goes off goes after it, with course sync off`() = runTest {
        assumePlay()
        prefs.syncCourses = true
        val patch = CompletableFuture<Unit>().also { heldPatch = it }
        val service = service()
        val sender = sender(service)

        val off = async(Dispatchers.Default) { sender.confirmOff(PenPalPausingSwitch.COURSES, testSignIn()) }
        awaitUntil { events.contains("> patch") }
        val all = service.updateSyncPreferences()
        runCurrent()
        // Time for a PATCH that does not wait to reach the backend while the turn-off is held there.
        withContext(Dispatchers.Default) { delay(200) }
        patch.complete(Unit)
        off.await()
        all.join()

        assertEquals(listOf("> patch", "< patch", "> patch", "< patch"), events)
        assertEquals("""{"sync_courses":false}""", patches.first().toString())
        assertFalse("the backend's last word has course sync off", patches.last().getBoolean("sync_courses"))
        assertFalse(prefs.syncCourses)
    }

    /**
     * A course-off whose answer was lost may have been taken all the same, the courses then not
     * shared while this phone has the switch on: every switch is sent again as stored once a
     * registration lands, in this process or the next (iOS syncPreferencesPushPending).
     */
    @Test
    fun `a course-off that failed sends every switch again once a registration lands`() = runTest {
        assumePlay()
        prefs.syncCourses = true
        prefs.syncCourseColors = false
        prefs.syncCourseNames = true
        prefs.syncAssignments = false
        prefs.syncAssignmentReminders = true
        prefs.syncLiveActivity = false
        failing = true
        val _ = runCatching { sender(service()).confirmOff(PenPalPausingSwitch.COURSES, testSignIn()) }
        failing = false
        patches.clear()

        val next = service()
        next.update("fcm-1")
        next.awaitRegistrations()
        awaitUntil { patches.isNotEmpty() }

        assertEquals(1, registers.size)
        assertEquals(
            "every switch as this phone has it, the reminders' and the Live Activity's as what they show",
            JSONObject(
                """{"sync_courses":true,"sync_course_colors":false,"sync_course_names":true,"sync_assignments":false,""" +
                    """"sync_assignment_reminders":false,"sync_live_activity":true}""",
            ).toMap(),
            patches.single().toMap(),
        )
    }

    /**
     * A build before Assignments hung on the class table left its row at the backend with the class
     * table off and assignments and reminders on, which keeps the assignment list there: the first
     * registration after the update (`DataMigration`) says every one is off, once.
     */
    @Test
    fun `an update with the class table off tells the backend nothing under it syncs, once`() = runTest {
        assumePlay()
        prefs.syncCourses = false
        SyncPreferencePatches.oweAfterUpdate(context)

        for (start in 1..2) {
            val service = service()
            service.update("fcm-1")
            service.awaitRegistrations()
            awaitUntil { patches.isNotEmpty() }
            runCurrent()
            withContext(Dispatchers.Default) { delay(200) }
        }

        assertEquals(setOf<Any?>(false), patches.single().toMap().values.toSet())
    }

    /** Once every switch went as stored, nothing is owed, and a registration sends none. */
    @Test
    fun `after a course-off and every switch sent after it, a registration sends no switch`() = runTest {
        assumePlay()
        prefs.syncCourses = true
        val service = service()

        sender(service).confirmOff(PenPalPausingSwitch.COURSES, testSignIn())
        service.updateSyncPreferences().join()
        service.update("fcm-1")
        service.awaitRegistrations()
        runCurrent()
        withContext(Dispatchers.Default) { delay(200) }

        assertEquals(1, registers.size)
        assertEquals(2, patches.size)
    }

    @Test
    fun `a backend that fails or still says on throws, and the switch stays on`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        prefs.syncCourses = true
        val sender = sender(service())

        for (answer in listOf("fails", "keeps on")) {
            failing = answer == "fails"
            keepsOn = answer == "keeps on"
            for (which in PenPalPausingSwitch.entries) {
                try {
                    sender.confirmOff(which, testSignIn())
                    fail("$which went off though the backend $answer")
                } catch (expected: Exception) {
                    // The question shows the failure.
                }
                assertTrue("$which, $answer", prefs.cloudSyncEnabled)
                assertTrue("$which, $answer", prefs.syncCourses)
            }
        }
        assertEquals(4, patches.size)
    }

    /**
     * A registration that read TigerSync on while the turn-off was out may reach the backend after
     * it and turn it on again, so it registers again with the switch off (tigerduck-app-android#200).
     */
    @Test
    fun `a registration that crossed the turn-off registers again with TigerSync off`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val patch = CompletableFuture<Unit>().also { heldPatch = it }
        val service = service()
        val sender = sender(service)

        val off = async(Dispatchers.Default) { sender.confirmOff(PenPalPausingSwitch.TIGER_SYNC, testSignIn()) }
        awaitUntil { events.contains("> patch") }
        service.update("fcm-1")
        service.awaitRegistrations()
        assertTrue("it registered TigerSync on, as the phone still had it", registers.single().getBoolean("cloud_sync_enabled"))
        patch.complete(Unit)
        off.await()
        service.awaitRegistrations()

        assertEquals(2, registers.size)
        assertFalse(registers.last().getBoolean("cloud_sync_enabled"))
    }

    /** What the pen pals' read waits for as TigerSync turns on (PenPalTriggers). */
    @Test
    fun `TigerSync turned on is told once the backend took it, with the sign-in it went under`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()

        failing = true
        val _ = runCatching { service.updateCloudSyncEnabled(true, signIn) }
        failing = false
        service.updateCloudSyncEnabled(false, signIn)
        assertTrue("neither a failure nor a turn-off", told.isEmpty())

        service.updateCloudSyncEnabled(true, signIn)
        assertEquals(listOf(signIn), told)
    }

    /**
     * A turn-on the backend refused (a device it holds no row for answers 404) stays on on this
     * phone, where the screen stored it, and the registration that follows sends it on: the pen
     * pals' read waits for that one instead. One turned off since is told nothing.
     */
    @Test
    fun `TigerSync turned on and refused is told once a registration carried it on`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()

        failing = true
        val _ = runCatching { service.updateCloudSyncEnabled(true, signIn) }
        failing = false
        assertTrue(told.isEmpty())
        service.update("fcm-1")
        service.awaitRegistrations()

        assertTrue(registers.single().getBoolean("cloud_sync_enabled"))
        assertEquals(listOf(signIn), told)

        // Refused again, then turned off: the next registration carries it off, and nothing is told.
        failing = true
        val _ = runCatching { service.updateCloudSyncEnabled(true, signIn) }
        failing = false
        prefs.cloudSyncEnabled = false
        service.updateCloudSyncEnabled(false, signIn)
        service.update("fcm-2")
        service.awaitRegistrations()
        prefs.cloudSyncEnabled = true
        service.update("fcm-3")
        service.awaitRegistrations()

        assertEquals(3, registers.size)
        assertEquals(listOf(signIn), told)
    }

    /**
     * A registration that carried TigerSync on can land while the turn-on is out, and the turn-on's
     * refusal come after it: the switch is on at the backend all the same, so it is told then.
     */
    @Test
    fun `a turn-on refused after a registration carried it on is told at once`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()
        val patch = CompletableFuture<Unit>().also { heldPatch = it }

        val on = async(Dispatchers.Default) { runCatching { service.updateCloudSyncEnabled(true, signIn) } }
        awaitUntil { events.contains("> patch") }
        service.update("fcm-1")
        service.awaitRegistrations()
        assertTrue(registers.single().getBoolean("cloud_sync_enabled"))
        failing = true
        patch.complete(Unit)
        assertTrue(on.await().isFailure)

        assertEquals(listOf(signIn), told)
    }

    /**
     * The switches owed go before the registration that sends them ends, so a pen pals' read it
     * sets off finds course sync as this phone has it (iOS awaits the resend in the registration).
     */
    @Test
    fun `the switches owed are sent before a registration's turn-on is told`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        prefs.syncCourses = true
        val service = service()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { events += "told" } }
        val signIn = testSignIn()
        failing = true
        val _ = runCatching { sender(service).confirmOff(PenPalPausingSwitch.COURSES, signIn) }
        val _ = runCatching { service.updateCloudSyncEnabled(true, signIn) }
        failing = false
        events.clear()

        service.update("fcm-1")
        service.awaitRegistrations()
        awaitUntil { events.contains("told") }

        assertEquals(listOf("register", "> patch", "< patch", "told"), events)
        assertTrue(patches.last().getBoolean("sync_courses"))
    }

    /**
     * A sign-out cancels a registration whose owed switches are still out: it counts as none, so
     * the registration a sign-in asks for meanwhile still goes, for the row the sign-out deleted.
     */
    @Test
    fun `a sign-out while the switches owed are out leaves the next registration to go`() = runTest {
        assumePlay()
        val service = service()
        failing = true
        val _ = runCatching { sender(service).confirmOff(PenPalPausingSwitch.COURSES, testSignIn()) }
        failing = false
        events.clear()
        val resend = CompletableFuture<Unit>().also { heldPatch = it }

        service.update("fcm-1")
        awaitUntil { events.contains("> patch") }
        service.unregister(null)
        awaitUntil { !service.diagnostic.value.isRegistered }
        service.onSignedIn()
        resend.complete(Unit)
        awaitUntil { registers.size == 2 }
        service.awaitRegistrations()

        assertEquals(2, registers.size)
    }

    /**
     * TigerSync taken on while a registration sends the switches owed: told once that has ended,
     * so the read finds course sync at the backend as this phone has it (iOS waits out a running
     * registration before its PATCH).
     */
    @Test
    fun `TigerSync taken on while a registration sends the switches owed is told once it ended`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { events += "told" } }
        val signIn = testSignIn()
        failing = true
        val _ = runCatching { sender(service).confirmOff(PenPalPausingSwitch.COURSES, signIn) }
        failing = false
        events.clear()
        val resend = CompletableFuture<Unit>().also { heldPatch = it }

        service.update("fcm-1")
        awaitUntil { events.contains("> patch") }
        val on = async(Dispatchers.Default) { service.updateCloudSyncEnabled(true, signIn) }
        awaitUntil { events.contains("< patch") }
        withContext(Dispatchers.Default) { delay(200) }
        assertFalse("not while the switches owed are out", events.contains("told"))
        resend.complete(Unit)
        on.await()

        assertEquals(listOf("register", "> patch", "> patch", "< patch", "< patch", "told"), events)
    }

    /** The screen that turned TigerSync on may be gone while the registrations out end: it is told all the same. */
    @Test
    fun `TigerSync taken on is told though its caller was cancelled while registrations were out`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()
        failing = true
        val _ = runCatching { sender(service).confirmOff(PenPalPausingSwitch.COURSES, signIn) }
        failing = false
        events.clear()
        val resend = CompletableFuture<Unit>().also { heldPatch = it }

        service.update("fcm-1")
        awaitUntil { events.contains("> patch") }
        val on = backgroundScope.launch(Dispatchers.Default) { service.updateCloudSyncEnabled(true, signIn) }
        awaitUntil { events.contains("< patch") }
        withContext(Dispatchers.Default) { delay(200) }
        on.cancel()
        resend.complete(Unit)
        awaitUntil { told.isNotEmpty() }

        assertEquals(listOf(signIn), told)
    }

    /**
     * Nor when it goes while the PATCH is out: the backend may take it all the same, and the switch
     * is then on on this phone too, as iOS's turn-on runs to its end on the lifecycle's own chain.
     */
    @Test
    fun `TigerSync taken on is told though its caller was cancelled while the PATCH was out`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = false
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()
        val patch = CompletableFuture<Unit>().also { heldPatch = it }

        val on = backgroundScope.launch(Dispatchers.Default) { service.updateCloudSyncEnabled(true, signIn) }
        awaitUntil { events.contains("> patch") }
        on.cancel()
        patch.complete(Unit)
        awaitUntil { told.isNotEmpty() }

        assertEquals(listOf(signIn), told)
        assertTrue("on here, as at the backend", prefs.cloudSyncEnabled)
    }

    /** Nor when it goes while the turn-on waits for the lock a server-push PATCH holds. */
    @Test
    fun `TigerSync taken on is told though its caller was cancelled while it waited for the lock`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val service = service()
        val told = CopyOnWriteArrayList<SignIn>()
        backgroundScope.launch(Dispatchers.Unconfined) { service.cloudSyncTakenOn.collect { told += it } }
        val signIn = testSignIn()
        val turnOn = CompletableFuture<Unit>().also { heldPatch = it }

        // TigerSync's PATCH out, then the server-push one, which holds the lock while it is.
        val on = backgroundScope.launch(Dispatchers.Default) { service.updateCloudSyncEnabled(true, signIn) }
        awaitUntil { events.contains("> patch") }
        val optOut = CompletableFuture<Unit>().also { heldPatch = it }
        val pushOff = async(Dispatchers.Default) { service.updateServerPushOptOut(true) }
        awaitUntil { events.count { it == "> patch" } == 2 }
        turnOn.complete(Unit)
        awaitUntil { events.contains("< patch") }
        withContext(Dispatchers.Default) { delay(200) }
        on.cancel()
        optOut.complete(Unit)
        pushOff.await()
        awaitUntil { told.isNotEmpty() }

        assertEquals(listOf(signIn), told)
    }

    @Test
    fun `an ended sign-in and the demo send nothing`() = runTest {
        assumePlay()
        prefs.cloudSyncEnabled = true
        val sender = sender(service())
        val ended = SignInSeries().also { it.end() }.current

        for (which in PenPalPausingSwitch.entries) {
            val _ = runCatching { sender.confirmOff(which, ended) }
            sender.confirmOff(which, SignInSeries(demo = true).current)
        }

        assertTrue(patches.isEmpty())
        assertTrue(prefs.cloudSyncEnabled)
        assertTrue(prefs.syncCourses)
    }

    @Test
    fun `F-Droid sends neither switch`() = runTest {
        assertTrue(preferencesPatchBlockedOnFdroid(COURSE_SYNC_OFF, flavor = "fdroid"))
        assumeTrue(BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true))
        val sender = sender(service())

        for (which in PenPalPausingSwitch.entries) {
            assertTrue(runCatching { sender.confirmOff(which, testSignIn()) }.isFailure)
        }
        assertTrue(patches.isEmpty())
    }
}

private fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { get(it) }
