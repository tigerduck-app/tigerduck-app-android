package org.ntust.app.tigerduck

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.apphome.AppHomeRefresh
import org.ntust.app.tigerduck.appicon.LauncherIcons
import org.ntust.app.tigerduck.appicon.ShortcutRepublisher
import org.ntust.app.tigerduck.appicon.startLauncherIcon
import org.ntust.app.tigerduck.auth.AccountSessionEffects
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.StoredPasswordRetry
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.auth.session.follow
import org.ntust.app.tigerduck.browser.BrowserRiskProfiles
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.crash.CrashReports
import org.ntust.app.tigerduck.data.DataMigration
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppLanguageSync
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.network.tls.PinManager
import org.ntust.app.tigerduck.notification.BackgroundSyncWorker
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.sync.startWithdrawnTurns
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.debug.DebugClockController
import org.ntust.app.tigerduck.demo.keepsDocumentsHere
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.notification.ClassRemindersRemoval
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.analytics.AnalyticsLogger
import org.ntust.app.tigerduck.push.FcmBootstrap
import org.ntust.app.tigerduck.push.PushRegistrationService
import org.ntust.app.tigerduck.update.AppInUse
import org.ntust.app.tigerduck.update.RequiredUpdate
import org.ntust.app.tigerduck.update.sendWhatWaitedForAnUpdate
import org.ntust.app.tigerduck.wear.WearScheduleBridge
import org.ntust.app.tigerduck.widget.WidgetUpdater
import org.ntust.app.tigerduck.ui.settleBottomBar
import org.ntust.app.tigerduck.ui.theme.preloadKeptCjkCorrections
import javax.inject.Inject
import org.ntust.app.tigerduck.debug.DeveloperValues
import org.ntust.app.tigerduck.debug.PretendMissingApps

@HiltAndroidApp
class TigerDuckApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var appPreferences: AppPreferences

    @Inject
    lateinit var fcmBootstrap: FcmBootstrap

    @Inject
    lateinit var requiredUpdate: RequiredUpdate

    @Inject
    lateinit var pushRegistration: PushRegistrationService

    @Inject
    lateinit var permissionReport: org.ntust.app.tigerduck.push.NotificationPermissionReport

    @Inject
    lateinit var dataMigration: DataMigration

    // Injected so it exists from launch: built, it records this build's first run, before anything
    // can write a queue (an edit an older build queued with no time is sent with that bound).
    @Inject
    lateinit var oldEntryTime: org.ntust.app.tigerduck.sync.outbox.OldEntryTime

    @Inject lateinit var dataCache: DataCache
    @Inject lateinit var displayChoices: org.ntust.app.tigerduck.display.DisplayChoices
    @Inject lateinit var moodleColorStore: org.ntust.app.tigerduck.data.MoodleColorStore

    @Inject lateinit var authService: AuthService
    @Inject lateinit var sessions: AccountSessions
    @Inject lateinit var signOutPlans: org.ntust.app.tigerduck.auth.session.SignOutPlans

    @Inject lateinit var wearBridge: WearScheduleBridge
    @Inject lateinit var pinManager: PinManager
    @Inject lateinit var academicCalendar: AcademicCalendarStore
    @Inject lateinit var courseChangeStore: CourseChangeStore
    @Inject lateinit var courseChangeTriggers: org.ntust.app.tigerduck.coursechanges.CourseChangeTriggers
    @Inject lateinit var departmentRefresh: org.ntust.app.tigerduck.department.SchoolDepartmentRefresh
    @Inject lateinit var evaluationTriggers: org.ntust.app.tigerduck.evaluation.EvaluationTriggers
    @Inject lateinit var clubFeeds: org.ntust.app.tigerduck.clubs.ClubFeeds
    @Inject lateinit var penPalTriggers: org.ntust.app.tigerduck.penpal.PenPalTriggers

    @Inject lateinit var decoderModule: org.ntust.app.tigerduck.files.DecoderModule
    @Inject lateinit var appHome: AppHomeRefresh

    @Inject
    lateinit var shortcutRepublisher: ShortcutRepublisher

    @Inject
    lateinit var analyticsLogger: AnalyticsLogger

    @Inject
    lateinit var crashReports: CrashReports

    @Inject
    lateinit var debugClockController: DebugClockController

    @Inject
    lateinit var liveActivityManager: LiveActivityManager

    @Inject
    lateinit var uiLanguage: UiLanguageMonitor

    @Inject
    lateinit var appLanguageSync: AppLanguageSync

    @Inject
    lateinit var notificationChannels: NotificationChannelRegistrar

    @Inject
    lateinit var accountSessionEffects: AccountSessionEffects

    @Inject
    lateinit var storedPasswordRetry: StoredPasswordRetry

    @Inject
    lateinit var librarySession: org.ntust.app.tigerduck.library.LibrarySession

    @Inject
    lateinit var libraryService: org.ntust.app.tigerduck.shared.LibraryService

    @Inject
    lateinit var libraryPasswordRetry: org.ntust.app.tigerduck.library.LibraryPasswordRetry

    // Injected so it exists from launch: it redraws the widgets on a change
    // of language itself, which no other launch path would start.
    @Inject
    lateinit var widgetUpdater: WidgetUpdater

    // The DI singleton, not a private scope: it carries a logging
    // CoroutineExceptionHandler (see CoroutineModule) so a failure in the
    // safety-net publishes below can't crash the process pre-first-frame.
    // DataCache does its own withContext(Dispatchers.IO) for file I/O, so
    // the scope's Default dispatcher is fine here.
    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    /**
     * The bottom bar's one-time fix-ups, then whose the class table's switches and Home's layout are,
     * from what the phone shows once those are done: before any sync or sign-in of this process.
     */
    @OptIn(StartsAccountWork::class)
    private fun startDisplayChoices() {
        settleBottomBar(appPreferences)
        displayChoices.start(authService.storedStudentId, sends = !sessions.school.current.keepsDocumentsHere)
    }

    private fun startTlsPins() {
        // TLS pins (TLS pins spec, A5, A6 and A8): TigerSync's document on coming to the
        // foreground and every 6 hours while the app stays there; the watch told of every new
        // document and acceptance; and after a Continue, a sync, as after a network error.
        inUse.atEachReturn(appScope) { pinManager.keepFresh() }
        appScope.launch { wearBridge.publishTlsPins() }
        appScope.launch { pinManager.changes.collect { wearBridge.publishTlsPins() } }
        appScope.launch {
            pinManager.accepted.collect {
                withContext(Dispatchers.IO) { BackgroundSyncWorker.requestSync(this@TigerDuckApp) }
            }
        }
    }

    /**
     * What the backend learns of this device by itself, on fdroid too: this build's version after an
     * update, and the notification permission at the first start and every return to the foreground
     * when it changed, as the iPhone's scene activation reports it (`NotificationPermissionReport`). And the
     * term's roster at each turn of "Show withdrawn courses" ([startWithdrawnTurns]).
     */
    @OptIn(StartsAccountWork::class)
    private fun startDeviceReports() {
        pushRegistration.startVersionReport()
        inUse.atEachReturn(appScope) { permissionReport.sendIfChanged(sessions.school.current) }
        val _ = startWithdrawnTurns(this, appScope, appPreferences, displayChoices) { authService.authState.value }
    }

    /**
     * The subscribed clubs' activities and the club list, on the first load and on every return to
     * the foreground, as the iPhone's scene activation fetches them: nothing while the account holds
     * no feed ([ClubFeeds]). The pen pals, the course changes and the evaluations' red dot are asked then too, the department after a refresh.
     */
    @OptIn(StartsAccountWork::class)
    private fun startClubFeeds() {
        inUse.atEachReturn(appScope) { clubFeeds.refresh(sessions.school.current) }
        penPalTriggers.start(appScope, { sessions.school.current }, inUse.lifecycle)
        courseChangeTriggers.start(appScope, { sessions.school.current }, inUse.lifecycle)
        evaluationTriggers.start(appScope, { sessions.school.current }, inUse.lifecycle)
        val _ = departmentRefresh.start(appScope, { sessions.school.current }, dataCache.backgroundSyncVersion, inUse.lifecycle)
    }

    /**
     * Wear OS bridge: publishes to the paired watch on schedule, auth and accent changes. On fdroid
     * the bridge is a no-op stub; these calls are still safe.
     */
    private fun startWearBridge() {
        dataCache.setOnCoursesSavedListener {
            appScope.launch { wearBridge.publish() }
        }
        appScope.launch {
            appPreferences.accentColorChanged.collect { wearBridge.publish() }
        }
        // The watch's course cards follow the interface style.
        appScope.launch {
            merge(appPreferences.visualPresetChanged, moodleColorStore.colorsChanged).collect { wearBridge.publish() }
        }
        // Mirror language changes to the watch so its UI follows the phone.
        appScope.launch {
            appPreferences.appLanguageChanged.collect { wearBridge.publish() }
        }
    }

    // Crash reports, Play only (CrashReports): sent at launch, at every return to the app as the iPhone's
    // scene activation sends them, and after the wizard (AppState); none before it is done.
    @OptIn(StartsAccountWork::class)
    private fun startCrashReports() {
        crashReports.start(appScope, sessions.school.current)
        inUse.atEachReturn(appScope) { crashReports.send(sessions.school.current) }
    }

    /** The app in front, and free to ask its servers: what asks them at each return to it follows this. */
    private val inUse by lazy { AppInUse(ProcessLifecycleOwner.get().lifecycle, RequestStop.stopped, appScope + Dispatchers.Main.immediate) }

    override fun onCreate() {
        if (android.os.Process.isIsolated()) return // RarService's process: nothing starts in it, nor is injected by super's.
        super.onCreate()
        requiredUpdate.start() // before anything is sent, drawn or signed out
        val signOutCutShort = signOutPlans.finishOwedSignOut() // before anything acts on the account, the migration too
        crashReports.install() // next, as it reads the account: a crash from here on is recorded, on Play
        preloadKeptCjkCorrections(this) // from disk, as the theme reads it on its first frame
        org.ntust.app.tigerduck.ui.screen.mail.DocumentScannerBuild.install(this) // before any activity, Play only
        DeveloperValues.clearOnRelease(this, appPreferences)
        PretendMissingApps.init(this) // debug builds' switches
        // Before anything uses DataCache: the owed sign-out above clears none of its files, and its
        // wipe below does. BootReceiver and BackgroundSyncWorker both run without an
        // Activity, so leaving this to AppState let WorkManager's persisted periodic sync fire on the
        // upgrade launch and rebuild caches that a pending migration step then deleted. AppState
        // re-reads the cached outcome for the reset prompt.
        dataMigration.run()
        // Then its wipe, after which the school session opens (SignOutWipe).
        if (signOutCutShort) signOutPlans.finishOwedWipe()
        startDisplayChoices()
        // What class reminders left, once (#854): their alarms, banners and channel.
        appScope.launch(Dispatchers.IO) { ClassRemindersRemoval.runOnce(this@TigerDuckApp, appPreferences) }
        analyticsLogger.setEnabled(appPreferences.analyticsEnabled)
        // Seeded, or with cloud sync off the status dot's backend row stays "unknown" at a cold launch.
        ServerStatusTracker.setCloudSyncEnabled(org.ntust.app.tigerduck.sync.SyncPolicies(appPreferences).current.tigerSyncOn)
        analyticsLogger.setUserProperty("app_version", BuildConfig.VERSION_NAME)
        debugClockController.bootstrap()
        appLanguageSync.atLaunch()
        notificationChannels.register()
        startAppIcon() // follows the pick, Default the portal's order, and a full reset
        decoderModule.resume() // what Google Play was still fetching for an earlier process, on Play
        uiLanguage.onLocales(resources.configuration.locales.toLanguageTags())
        // Firebase's own requests stop for a required update too. The token is fetched once; a later
        // one, and every registration, waits for the end of a stop by itself (PushRegistrationService).
        analyticsLogger.followRequestStop(appScope)
        appScope.launch(Dispatchers.Main.immediate) { RequestStop.awaitLifted(); fcmBootstrap.start() }
        appScope.sendWhatWaitedForAnUpdate(this)
        // After an update, the backend learns this build's version, and at each return a changed notification permission.
        startDeviceReports()
        warnIfPinsNearExpiry()
        // What browsers opened at risk left, which only a later process can delete.
        BrowserRiskProfiles.shared.sweepAtStart(this)
        startTlsPins()
        startClubFeeds()
        startCrashReports()
        startWearBridge()
        // The background sync, reminders, notifications and Live Update follow the sign-in from every page.
        accountSessionEffects.start(appScope, signOutCutShort)
        // A stored password the school or the library refused goes again once its wait is over.
        storedPasswordRetry.start(appScope)
        libraryPasswordRetry.start(appScope)
        followSchoolAccount()
        // A sign-in with the stored library credentials, at a return to the app or behind the Library page, changes what
        // Settings and the flip read. A refusal also takes the password off the watch, until the library takes it again.
        appScope.launch {
            libraryService.storedSignIns.collect { outcome ->
                org.ntust.app.tigerduck.library.onStoredLibrarySignIn(
                    outcome,
                    librarySession,
                    wearBridge::publishLibraryCredentials,
                )
            }
        }
        // The watch hides classes on the quiet days last sent: a new calendar or a flipped switch publishes.
        appScope.launch {
            academicCalendar.changes.collect { wearBridge.publish() }
        }
        // It shows the classes the school changed as it was last sent them too, so a new course
        // changes feed needs a publish as well. The store reads its copy from disk as this starts,
        // on the app's scope rather than the main thread.
        appScope.launch {
            courseChangeStore.onEachNewFeed { wearBridge.publish() }
        }
        // Switching language recreates the Activities but not the process, so without this the channel names in
        // system Settings would stay in the old language until the next cold start. One collector, conflated, so
        // each reads the language as it is then. The widgets follow it in WidgetUpdater.
        appScope.launch {
            uiLanguage.changes.conflate().collect { relocalizeSystemSurfaces() }
        }
        // Mirror the debug screen-capture override, so flipping it takes effect on the paired watch's
        // LibraryQR window without a restart. No-op in release builds, whose toggle row is hidden.
        appScope.launch { appPreferences.disableScreenCaptureProtectionChanged.collect { wearBridge.publish() } }
        appScope.launch { wearBridge.publish() }  // safety-net publish at launch
        appScope.launch { wearBridge.publishLibraryCredentials() }
    }

    /**
     * The launcher's icon: the pick in Settings, or for Default the first icon of the portal's order
     * this build ships ([org.ntust.app.tigerduck.data.preferences.AppIconPreference.launcherIcon]).
     * The order (`GET /v4/app-home`) is revalidated at launch and at every return to the foreground,
     * as the iPhone's scene activation does it, and applied once per change (MOCK-SPEC 3.5).
     */
    private fun startAppIcon() {
        val launcher = LauncherIcons(this)
        appScope.startLauncherIcon(appPreferences.appIcon, shortcutRepublisher, launcher::show)
        appScope.launch(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { appHome.run() }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (android.os.Process.isIsolated()) return // where nothing was injected
        // A language picked in the phone's own Settings arrives here, and is the setting first.
        appLanguageSync.onConfigurationChanged()
        // What a change of locales here stands for is in UiLanguageMonitor.
        uiLanguage.onLocales(newConfig.locales.toLanguageTags())
    }

    /**
     * What follows the school account's every change at this level, from the state it starts in,
     * which runs where [onCreate] does until the first thing that hops off it.
     */
    private fun followSchoolAccount() {
        // The dot hides itself while signed out, but the tracker is
        // process-wide: a status written before logout would still be here
        // for the next account to inherit, green from the moment the dot
        // comes back. Clearing on the auth signal rather than inside
        // the sign-out (SignOutPlans) keeps a UI singleton out of the auth layer.
        appScope.follow(sessions.school.changes) { signedIn ->
            ServerStatusTracker.setSignedIn(signedIn)
            if (!signedIn) ServerStatusTracker.reset()
        }
        appScope.follow(sessions.school.changes) {
            // Off the main thread: the stores behind these are encrypted.
            withContext(Dispatchers.Default) {
                // Neither way touches the library account, which signs in and
                // out by itself: only a moment to read its state again.
                librarySession.refresh()
                wearBridge.publish()
                // Auth state flips when a sign-in finishes or a logout
                // clears the credentials, so this is also a moment to
                // (re)mirror the library credentials onto the paired watch.
                wearBridge.publishLibraryCredentials()
            }
        }
    }

    /**
     * Rename the notification channels and redraw the Live Update, the two
     * system-drawn surfaces besides the widgets that keep whatever language
     * they were last given. Quietly: a new language is no reason to chime,
     * see [org.ntust.app.tigerduck.liveactivity.LiveActivityNotifier.apply].
     */
    private fun relocalizeSystemSurfaces() {
        notificationChannels.register()
        liveActivityManager.refresh(quiet = true)
        shortcutRepublisher.request()
    }
}
