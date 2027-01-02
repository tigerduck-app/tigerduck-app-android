package org.ntust.app.tigerduck.auth

import android.content.Context
import android.content.SharedPreferences
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertNotNull
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.analytics.AnalyticsLogger
import org.ntust.app.tigerduck.auth.session.AccountPlan
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SchoolSignOut
import org.ntust.app.tigerduck.auth.session.SchoolStores
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.auth.session.SignOutPlans
import org.ntust.app.tigerduck.browser.BrowserCleanup
import org.ntust.app.tigerduck.browser.BrowserDataCleaner
import org.ntust.app.tigerduck.browser.BrowserDownloads
import org.ntust.app.tigerduck.browser.BrowserSettings
import org.ntust.app.tigerduck.browser.StorageClearing
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubApiClient
import org.ntust.app.tigerduck.clubs.ClubDirectory
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.crash.CrashReports
import org.ntust.app.tigerduck.crash.CrashSender
import org.ntust.app.tigerduck.crash.RecordingCrashSender
import org.ntust.app.tigerduck.crash.testCrashReports
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.cache.PortalLinksCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.demo.DemoAccount
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.display.DisplayChoices
import org.ntust.app.tigerduck.emptyclassroom.ClassroomDemoData
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageFiles
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import org.ntust.app.tigerduck.inbox.quietInbox
import org.ntust.app.tigerduck.liveactivity.LiveActivityBoundaryScheduler
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.liveactivity.LiveActivityNotifier
import org.ntust.app.tigerduck.liveactivity.LiveActivityPreferences
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.MoodleTokenPairStore
import org.ntust.app.tigerduck.network.MoodleTokenService
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.network.SsoLoginService
import org.ntust.app.tigerduck.network.moodle.MoodleWebservice
import org.ntust.app.tigerduck.notification.AssignmentNotificationScheduler
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalsPageOrder
import org.ntust.app.tigerduck.penpal.playPenPalGate
import org.ntust.app.tigerduck.penpal.quietPenPalLink
import org.ntust.app.tigerduck.penpal.quietPenPalRefresh
import org.ntust.app.tigerduck.penpal.quietPenPalRequests
import org.ntust.app.tigerduck.push.DepartingDeviceUnregister
import org.ntust.app.tigerduck.push.NotificationPermissionReport
import org.ntust.app.tigerduck.push.NotificationSettingsSync
import org.ntust.app.tigerduck.push.OwedUnregister
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.push.PushRegistrationService
import org.ntust.app.tigerduck.push.SettingsDocumentApiClient
import org.ntust.app.tigerduck.sync.outbox.Outbox
import org.ntust.app.tigerduck.widget.WidgetBoundaryScheduler
import org.ntust.app.tigerduck.widget.WidgetUpdater
import java.io.File
import java.io.IOException

/** What [accountWorld] builds: the stores and services a sign-out and a sign-in run over. */
internal class AccountWorld(
    val appPrefs: AppPreferences,
    val credentials: CredentialManager,
    val dataCache: DataCache,
    val bulletinCache: BulletinCache,
    val portalLinksCache: PortalLinksCache,
    val imported: ImportedClassTableStore,
    val tokens: AuthTokenManager,
    val auth: AuthService,
    val browserClearings: MutableStateFlow<Int>,
    val sessions: AccountSessions,
    /** Not started: the caller does, on the scope and at the point it wants. */
    val effects: AccountSessionEffects,
    val pushApi: PushApiClient,
    val notificationSettingsSync: NotificationSettingsSync,
    val courseService: CourseService,
    val semesterCatalog: SemesterCatalog,
    val widgetUpdater: WidgetUpdater,
    val academicCalendar: AcademicCalendarStore,
    val demoAccount: DemoAccount,
    val fixtures: DebugFixtureStore,
    /** Every sign-out: the school's real plan; School Mail and the library hold nothing here. */
    val plans: SignOutPlans,
    /** Where the demo's course changes and clubs show, as one instance each, the way Hilt hands them out. */
    val demoShows: DemoShows,
    /** The Play build's crash reports, kept under [android.content.Context.getNoBackupFilesDir] as the app keeps them. */
    val crashReports: CrashReports,
    /** The read loop, where the demo's pen pal's assignments are held, and which the sign-out forgets. */
    val penPalRefresh: PenPalRefresh,
    val sso: SsoLoginService,
    val moodle: MoodleTokenService,
    val displayChoices: DisplayChoices,
)

internal class DemoShows(
    val courseChanges: CourseChangeStore,
    val clubDirectory: ClubDirectory,
    val clubActivities: ClubActivities,
    val clubSubscriptions: ClubSubscriptions,
)

/**
 * The real services over the real stores of [context], the way a process builds them. The
 * sign-out's own clearing runs on [appScope]; the registration, the settings pushes and everything
 * else that would reach a network run on [idleScope], which never runs them. The school is a fake,
 * and every other request is refused. Play only: the widgets' analytics logger differs by flavor.
 */
internal fun accountWorld(
    context: Context,
    credentialPrefs: SharedPreferences,
    appScope: CoroutineScope,
    idleScope: CoroutineScope,
    /** The backend's stand-in for the requests a sync sends; refused without one. */
    backend: OkHttpClient? = null,
    /** The backend's stand-in for its logins; refused without one. */
    backendLogin: OkHttpClient? = null,
    /** The outbox the school's sign-out clears; one with no channel, as the app's is today. */
    outbox: Outbox = Outbox(emptySet()),
    /** Where the crash reports go, and the made-up device secret a signed-out upload proves the device with. */
    crashSender: CrashSender = RecordingCrashSender(),
    crashSecret: String? = null,
    /** The school's stand-in, Moodle's sign-in included, over the app's own cookie jar; the pages of [schoolPage], and no Moodle, without one. */
    network: ((CookieJar) -> OkHttpClient)? = null,
    /** Where a typed sign-in runs, for a world whose [appScope] never runs a thing. */
    signInScope: CoroutineScope = appScope,
    /** Where the imported class tables are read and written, which a typed sign-in waits for before it shows. */
    importedOn: CoroutineDispatcher = Dispatchers.Unconfined,
    /** Runs as the school takes a password, before its answer comes back; last, for a trailing lambda. */
    schoolAnswering: () -> Unit = {},
): AccountWorld {
    val prefs = { file: String -> context.getSharedPreferences(file, Context.MODE_PRIVATE) }
    val school = OkHttpClient.Builder().addInterceptor { chain ->
        if (chain.request().method == "POST") schoolAnswering()
        schoolPage(chain.request())
    }.build()
    val refusing = OkHttpClient.Builder().addInterceptor { throw IOException("no network in this test") }.build()
    val sessions = AccountSessions(
        DebugFixtureStore(context), appScope, SignOutOwed(prefs("tigerduck_account_wipe")), SharedPrefsMailStateStore(context),
    )
    val appPrefs = AppPreferences(context)
    val credentials = CredentialManager(credentialPrefs)
    val fixtures = DebugFixtureStore(context)
    val academicCalendar = AcademicCalendarStore(context, refusing, appPrefs)
    val dataCache = DataCache(context, academicCalendar)
    val bulletinCache = BulletinCache(context)
    val portalLinksCache = PortalLinksCache(context)
    val imported = ImportedClassTableStore({ ImportedClassTableStore.fileIn(context) }, { credentials.ntustStudentId }, importedOn)

    /** One read loop, as the app's: the demo shows its pen pal's assignments in it, and the sign-out forgets them. */
    val penPalRefresh by lazy { quietPenPalRefresh(imported, PenPalPreferences(context, imported, DemoPenPals())) }
    val penPalRequests = quietPenPalRequests(context)
    val penPalLink = quietPenPalLink(context)
    val crashReports = testCrashReports(context, crashSender, credentials.v3Tokens, secret = crashSecret)
    val demoShows = DemoShows(
        CourseChangeStore(prefs("course_changes"), refusing, { "https://api.example.test/v3" }, { true }),
        ClubDirectory(prefs("club_directory"), ClubApiClient(refusing), { true }, emptyFlow(), idleScope),
        ClubActivities(context, ClubApiClient(refusing)),
        ClubSubscriptions(context),
    )
    val demoAccount = with(demoShows) {
        DemoAccount(
            context, fixtures, dataCache, bulletinCache, appPrefs, imported, sessions,
            { courseChanges }, { clubDirectory },
            ClubStores({ clubSubscriptions }, { clubActivities }, { clubDirectory }, Dispatchers.Unconfined), portalLinksCache,
            { penPalRefresh }, playPenPalGate(), { penPalRequests }, { penPalLink }, { quietInbox(context) },
        )
    }
    val sessionManager = NtustSessionManager(appPrefs, DemoModeInterceptor(fixtures), session = sessions.school, credentials = network?.let { Lazy { credentials } })
    val schoolNetwork = network?.invoke(sessionManager.client.cookieJar)
    val latch = PersistedStoredPasswordLatch(context, credentials)
    val sso = SsoLoginService(sessionManager, latch) { schoolNetwork ?: school }
    val tokens = AuthTokenManager(credentials.v3Tokens, backendLogin ?: refusing, appPrefs, "device-1", session = sessions.school)
    // As its Hilt constructor builds it, over the refusing client.
    val moodleTokens = MoodleTokenService(
        clientFor = { schoolNetwork ?: refusing },
        tokenStore = object : MoodleTokenPairStore {
            override var token: String?
                get() = credentials.moodleToken
                set(value) {
                    credentials.moodleToken = value
                }
            override var privateToken: String?
                get() = credentials.moodlePrivateToken
                set(value) {
                    credentials.moodlePrivateToken = value
                }
            override val studentId: String? get() = credentials.ntustStudentId
            override val password: String? get() = credentials.ntustPassword
            override fun storeIfSignedIn(studentId: String, token: String, privateToken: String?): Boolean =
                credentials.storeMoodleTokenIfSignedIn(studentId, token, privateToken)
        },
        passwordLatch = latch,
        scope = if (network != null) appScope else idleScope,
        now = System::currentTimeMillis,
    )
    val courseService = CourseService(context, sessionManager, sso, dataCache, appPrefs, academicCalendar, sessions, idleScope)
    val uiLanguage = UiLanguageMonitor(appPrefs)
    val pushApi = PushApiClient(backend ?: refusing, appPrefs, tokens)
    val liveUpdate = LiveActivityPreferences(context)
    val assignmentReminders = AssignmentNotificationScheduler(context)
    val notificationSettingsSync = NotificationSettingsSync(
        SettingsDocumentApiClient(refusing, appPrefs, tokens), liveUpdate, appPrefs, tokens, credentials,
        assignmentReminders, dataCache, idleScope,
    )
    val displayChoices = DisplayChoices(context, appPrefs, credentials)
    val widgetUpdater = WidgetUpdater(
        context, dataCache, WidgetBoundaryScheduler(context, academicCalendar),
        AnalyticsLogger(context, appPrefs), idleScope, uiLanguage,
    )
    val pushRegistration = PushRegistrationService(
        context, PushIdentity(appPrefs, context, credentials), pushApi, tokens, appPrefs, uiLanguage, idleScope,
        DepartingDeviceUnregister(OwedUnregister(credentials), pushApi, tokens, appPrefs),
        // The notification permission, which no account flow here reads.
        NotificationPermissionReport({ null }, { "device-1" }, pushApi, { tokens.isLoggedIn }, { true }),
    )
    lateinit var plans: SignOutPlans
    val auth = AuthService(
        context = context,
        sessionManager = sessionManager,
        ssoLoginService = sso,
        credentials = credentials,
        pushRegistration = pushRegistration,
        notificationSettingsSync = notificationSettingsSync,
        authTokenManager = tokens,
        moodleTokenService = moodleTokens,
        storedPasswordLatch = latch,
        importedClassTables = imported,
        displayChoices = displayChoices,
        appScope = signInScope,
        demoAccount = demoAccount,
        sessions = sessions,
        signOutPlans = { plans },
    )
    plans = SignOutPlans(
        school = SchoolSignOut(
            context = context,
            auth = auth,
            credentials = credentials,
            authTokenManager = tokens,
            notificationSettingsSync = notificationSettingsSync,
            courseService = courseService,
            moodleService = MoodleService(
                sessionManager, moodleTokens, courseService, dataCache, appPrefs,
                MoodleWebservice(sessionManager, moodleTokens), sessions, idleScope,
            ),
            scoreService = org.ntust.app.tigerduck.network.NtustScoreService(sessionManager, sso, dataCache, credentials, appScope),
            classroomUsage = ClassroomUsageService(sessionManager, sso, ClassroomDemoData(context, sessions.school, appPrefs), ClassroomUsageFiles(dataCache)),
            prefs = appPrefs,
            sessionManager = sessionManager,
            stores = SchoolStores(
                { BulletinReadStateStore(context) }, { appPrefs }, { latch }, { demoShows.clubSubscriptions },
                { demoShows.clubActivities }, { demoShows.courseChanges }, { PenPalPreferences(context, imported, DemoPenPals()) },
                { penPalRefresh }, { imported }, { outbox },
                { dataCache }, { crashReports }, { EvaluationMemory(context) },
                { PenPalsPageOrder(context, DemoPenPals()) }, { penPalRequests }, { penPalLink }, { quietInbox(context) },
            ),
            pushRegistration = pushRegistration,
            demoAccount = demoAccount,
            bulletinCache = bulletinCache,
            portalLinksCache = portalLinksCache,
            widgetUpdater = widgetUpdater,
            session = sessions.school,
            appScope = appScope,
        ),
        mail = AccountPlan({ false }) {},
        library = AccountPlan({ false }) {},
        readLibraryAgain = {},
        leaveDemoLibrary = demoAccount::signOutLibrary,
    )
    // The in-app browser's WebView storage, counted each time it is cleared.
    val browserClearings = MutableStateFlow(0)
    val liveUpdates = LiveActivityManager(
        preferences = liveUpdate,
        notifier = LiveActivityNotifier(context, liveUpdate, appPrefs, NotificationChannelRegistrar(context, appPrefs)),
        dataCache = dataCache,
        isSignedIn = { auth.authState.value },
        appPrefs = appPrefs,
        academicCalendar = academicCalendar,
        boundaryScheduler = LiveActivityBoundaryScheduler(context),
        appScope = idleScope,
        session = sessions.school,
    )
    val browser = BrowserDataCleaner(
        storage = {
            browserClearings.value++
            StorageClearing(inTime = true)
        },
        settings = BrowserSettings(context),
        downloads = BrowserDownloads(idleScope) { _, _ -> throw IOException("no downloads in this test") },
        cleanup = BrowserCleanup(context),
        scope = idleScope,
    )
    val effects = AccountSessionEffects(
        context = context,
        events = sessions.events,
        signedIn = { auth.authState.value },
        assignmentReminders = assignmentReminders,
        refreshLiveUpdates = liveUpdates::refresh,
        stopLiveUpdates = liveUpdates::stop,
        clearBrowser = browser::clear,
        browserClearingOwed = { false },
    )
    return AccountWorld(
        appPrefs, credentials, dataCache, bulletinCache, portalLinksCache, imported, tokens, auth, browserClearings, sessions, effects,
        pushApi, notificationSettingsSync, courseService, SemesterCatalog(sessionManager, appPrefs, credentials), widgetUpdater,
        academicCalendar, demoAccount, fixtures, plans, demoShows, crashReports, penPalRefresh, sso, moodleTokens, displayChoices,
    )
}

/** The school's pages: its sign-in form for every visit, and SSO's home page once a password is posted. */
private fun schoolPage(request: Request): Response {
    val (url, html) = if (request.method == "POST") SERVICE to SERVICE_PAGE else LOGIN_URL to LOGIN_PAGE
    return Response.Builder()
        // As if OkHttp had followed the redirect to it.
        .request(request.newBuilder().url(url).build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
        .build()
}

private const val SERVICE = "https://ssoam2.ntust.edu.tw/Home/Index"
private const val LOGIN_URL = "https://ssoam2.ntust.edu.tw/account/login?ReturnUrl=%2Fconnect"
private const val SERVICE_PAGE = "<html><body>Your applications</body></html>"

private val LOGIN_PAGE = """
    <html><body>
    <form id="loginForm" action="/account/login" method="post">
      <input type="hidden" name="__RequestVerificationToken" value="made-up-token" />
      <input type="text" name="Username" />
      <input type="password" name="Password" />
    </form>
    </body></html>
""".trimIndent()

/**
 * What docs/account-state.md gives the school account, as [student] left it: every key filled,
 * typed as its source reads it, and every DataCache file, in the folder DataCache keeps it in.
 */
internal class SchoolAccountFill(private val context: Context, private val student: String, private val semester: String) {
    private val inventory = AccountStateInventory.app

    private fun prefs(file: String): SharedPreferences = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    /** What the school account keeps under a key: each key of its own, and each of a file of its own. */
    val keys: List<AccountStateInventory.Key> by lazy {
        inventory.rows.filter { it.scope == "school" }.flatMap { row ->
            when (row.store) {
                "prefs" -> inventory.keys[row.name].orEmpty().filter { it.type != null }
                "cache", "database" -> emptyList()
                else -> listOfNotNull(inventory.keys[row.store].orEmpty().firstOrNull { it.name == row.name && it.type != null })
            }
        }
    }

    /** The key [key] is filled under: a family's under a term. */
    private fun stored(key: AccountStateInventory.Key) = key.name.replace("*", semester)

    /** A value of [key]'s type that is not its default. */
    private fun sample(key: AccountStateInventory.Key): Any = when (key.type) {
        "Boolean" -> key.default != "true"
        "Int" -> 7
        "Long" -> 7L
        "Float" -> 1.5f
        "StringSet" -> setOf("1")
        else -> "$student's"
    }

    private fun SharedPreferences.Editor.put(name: String, value: Any): SharedPreferences.Editor = when (value) {
        is Boolean -> putBoolean(name, value)
        is Int -> putInt(name, value)
        is Long -> putLong(name, value)
        is Float -> putFloat(name, value)
        is Set<*> -> putStringSet(name, value.map { it.toString() }.toSet())
        else -> putString(name, value.toString())
    }

    /** Fills every key. */
    fun fillPreferences() {
        keys.groupBy { it.file }.forEach { (file, keys) ->
            prefs(file).edit().apply { keys.forEach { put(stored(it), sample(it)) } }.commit()
        }
    }

    /** What every key holds now, by file and key. */
    fun held(): Map<Pair<String, String>, Any?> = keys.associate { (it.file to stored(it)) to prefs(it.file).all[stored(it)] }

    val cacheRoots by lazy {
        mapOf(
            "cache" to File(context.cacheDir, "TigerDuckCache"),
            "data" to File(context.filesDir, "TigerDuckData"),
            "files" to context.filesDir,
        )
    }

    /**
     * A file of the student's for each DataCache row, where DataCache keeps it: a family's under a
     * term, a folder's with a file in it, and a write cut short beside a file in each of
     * DataCache's folders.
     */
    fun fillDataCache(): List<File> = inventory.rows.filter { it.store == "cache" && it.scope == "school" }.flatMap { row ->
        val where = inventory.cacheRoot(row.name)
        assertNotNull("where DataCache keeps ${row.name}", where)
        val root = cacheRoots.getValue(where!!)
        when {
            row.name == "*.tmp" -> listOf(
                File(cacheRoots.getValue("cache"), "course_lookups.json.tmp"),
                File(cacheRoots.getValue("data"), "unsent_marks.json.tmp"),
            )
            row.name.endsWith("/") -> listOf(File(root, row.name + "7/slides.pdf"))
            else -> listOf(File(root, row.name.replace("*", semester)))
        }.onEach {
            it.parentFile?.mkdirs()
            it.writeText("[]")
        }
    }

    fun filesUnder(root: File): List<String> =
        root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }.toList()
}
