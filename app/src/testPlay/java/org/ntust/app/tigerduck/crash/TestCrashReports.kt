package org.ntust.app.tigerduck.crash

import android.content.Context
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.File

/** Every upload a [CrashSender] was asked for, each answered 204. */
internal class RecordingCrashSender : CrashSender {
    val sent = mutableListOf<List<CrashReport>>()

    override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int = 204.also { sent += reports }

    override suspend fun anonymous(deviceId: String, secret: String, reports: List<CrashReport>): Int = 204.also { sent += reports }
}

/** Where [testCrashReports] keeps its reports, as the app does. */
internal fun crashReportsFolder(context: Context) = File(context.noBackupFilesDir, "crash_reports")

/**
 * The Play build's [CrashReports] for a JVM test, keeping its reports under [context]'s folders
 * and sending through [sender]; its constructor differs by flavor. [secret] is a made-up one.
 */
internal fun testCrashReports(
    context: Context,
    sender: CrashSender = RecordingCrashSender(),
    tokens: V3TokenStore = V3TokenStore(context.getSharedPreferences("crash-test-credentials", Context.MODE_PRIVATE)),
    onboarded: () -> Boolean = { true },
    secret: String? = null,
): CrashReports {
    val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    val store = PendingCrashReports(crashReportsFolder(context), System::currentTimeMillis)
    return CrashReports(
        tokens = tokens,
        account = CrashAccount(facts) {},
        store = store,
        exits = ExitInfos(context.getSharedPreferences(ExitInfos.PREFS_NAME, Context.MODE_PRIVATE), facts),
        uploads = CrashUploads(store, sender, onboarded, { tokens.refreshToken != null }, { "00000000-0000-5000-8000-000000000000" }, { secret }),
        facts = facts,
        pastExits = { emptyList() },
        clock = System::currentTimeMillis,
    )
}
