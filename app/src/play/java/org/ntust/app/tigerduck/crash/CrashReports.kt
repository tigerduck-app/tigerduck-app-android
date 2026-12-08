package org.ntust.app.tigerduck.crash

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Crash reports to the backend (`POST /v4/crashes`, MOCK-SPEC 3.2), on the Play build alone: the
 * F-Droid build's [CrashReports] has none of this. iOS's are `CrashReportUploads` (tigerduck-app#1076,
 * #1081), and this follows it but in what Android captures:
 *
 * - [install], first thing at launch: the uncaught handler, in front of the system's, and the
 *   account each crash names, following the backend's token ([CrashAccount]).
 * - [start], once the sign-out a process death cut short has finished: what the last launches left
 *   taken up, the handler's crashes and the exit infos' native crashes and ANRs ([ExitInfos]), then
 *   a send.
 * - [send], at launch, on every return to the app and after the wizard; nothing goes before the
 *   wizard, the privacy page in it, is done ([CrashUploads]).
 * - [forgetAccount], at every school sign-out: what waits is dropped.
 *
 * No switch of its own, as on iOS: the wizard's privacy page is the consent. Never the exception's
 * message, the termination reason, the screen or the app's data: a report holds its type, its
 * frames, the build, the phone's model and Android version, the time and the account's id.
 */
@Singleton
class CrashReports internal constructor(
    private val tokens: V3TokenStore,
    private val account: CrashAccount,
    private val store: PendingCrashReports,
    private val exits: ExitInfos,
    private val uploads: CrashUploads,
    private val facts: DeviceFacts,
    private val pastExits: () -> List<PastExit>,
    private val clock: () -> Long,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        credentials: CredentialManager,
        baseClient: OkHttpClient,
        authTokenManager: AuthTokenManager,
        identity: PushIdentity,
        prefs: AppPreferences,
    ) : this(context, credentials.v3Tokens, PendingCrashReports(File(context.noBackupFilesDir, FOLDER), System::currentTimeMillis),
        CrashApiClient(baseClient.newBuilder().guardedBy(authTokenManager).build(), { resolveAnnouncementEndpoint(prefs).url },
            authTokenManager::requireAuthHeader),
        { prefs.finishedCurrentOnboarding }, { authTokenManager.isLoggedIn }, identity)

    private constructor(
        context: Context,
        tokens: V3TokenStore,
        store: PendingCrashReports,
        sender: CrashSender,
        onboarded: () -> Boolean,
        signedIn: () -> Boolean,
        identity: PushIdentity,
    ) : this(
        tokens = tokens,
        account = CrashAccount { summary -> keepWithProcess(context, summary) },
        store = store,
        exits = ExitInfos(context.getSharedPreferences(ExitInfos.PREFS_NAME, Context.MODE_PRIVATE), DeviceFacts.current()),
        uploads = CrashUploads(store, sender, onboarded, signedIn, identity::uuid, identity::storedSecret),
        facts = DeviceFacts.current(),
        pastExits = { PastExit.of(context) },
        clock = System::currentTimeMillis,
    )

    // Done once start has taken up what the last launches left: a send or a sign-out waits for it.
    private val takenUp = CompletableDeferred<Unit>()

    /**
     * Installs the uncaught handler in front of the one there was, and has the account follow the
     * backend's token from the one stored now. First thing at launch, so a crash from then on is
     * recorded. A second call adds no second handler, which would write each crash twice.
     */
    fun install() {
        if (Thread.getDefaultUncaughtExceptionHandler() is UncaughtCrashHandler) return
        tokens.onAccessToken = account::note
        account.note(runCatching { tokens.accessToken }.getOrNull())
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(UncaughtCrashHandler(store, facts, account::userId, clock, previous))
    }

    /**
     * Takes up what the last launches left, the handler's crashes before the exit infos', and then
     * sends it with [signIn]'s session, as the launch's send.
     */
    fun start(scope: CoroutineScope, signIn: SignIn): Job = scope.launch(Dispatchers.IO) {
        try {
            store.takeUpUncaught()
            store.add(exits.reportsSince(pastExits()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "crash reports not taken up: ${e.logSummary()}")
        } finally {
            takenUp.complete(Unit)
        }
        send(signIn)
    }

    /** Sends what waits, with [signIn]'s session when there is one; nothing before the wizard is done. */
    suspend fun send(signIn: SignIn) {
        takenUp.await()
        uploads.send(signIn)
    }

    /**
     * Drops every report not sent yet, at a school sign-out: the launches that made them were the
     * departing account's. After the start's taking up, which would otherwise bring them back.
     */
    suspend fun forgetAccount() {
        takenUp.await()
        withContext(Dispatchers.IO) { store.clear() }
    }

    private companion object {
        const val TAG = "CrashReports"

        /** `noBackupFilesDir/crash_reports/`, which [PendingCrashReports] keeps. */
        const val FOLDER = "crash_reports"

        /** The account's id kept with this process, for its exit info ([CrashAccount]); Android 11 and later. */
        fun keepWithProcess(context: Context, summary: ByteArray?) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            context.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(summary)
        }
    }
}
