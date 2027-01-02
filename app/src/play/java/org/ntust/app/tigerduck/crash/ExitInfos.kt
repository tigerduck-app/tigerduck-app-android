package org.ntust.app.tigerduck.crash

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.InputStream
import java.util.UUID

/**
 * One past exit of this app's process, as `ApplicationExitInfo` tells it: why, when, what the
 * process kept with itself ([CrashAccount]), and its trace, opened only when read.
 */
internal class PastExit(val kind: Kind, val timestampMs: Long, val summary: ByteArray?, val trace: () -> InputStream?) {
    enum class Kind { NATIVE_CRASH, ANR, JAVA_CRASH, OTHER }

    companion object {
        /**
         * This app's past exits, newest first, on Android 11 and later; none before it. Its own
         * process' alone: the history has those a RAR archive was read in too, whose end, a crash as
         * much as any, is only an archive that didn't open.
         */
        fun of(context: Context): List<PastExit> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
            val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            return manager.getHistoricalProcessExitReasons(context.packageName, 0, 0)
                .filter { it.processName == Application.getProcessName() }.map { of(it) }
        }

        @RequiresApi(Build.VERSION_CODES.R)
        private fun of(info: ApplicationExitInfo) = PastExit(
            kind = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> Kind.NATIVE_CRASH
                ApplicationExitInfo.REASON_ANR -> Kind.ANR
                ApplicationExitInfo.REASON_CRASH -> Kind.JAVA_CRASH
                else -> Kind.OTHER
            },
            timestampMs = info.timestamp,
            summary = info.processStateSummary,
            trace = { info.traceInputStream },
        )
    }
}

/**
 * Native crashes and ANRs from the exit infos Android 11 and later keep (MOCK-SPEC 3.2), each read
 * once: the exits in the history at a read are kept ([KEY_SEEN]), by their times, and the next read
 * reads only the others. Kept as a set, not as the newest time, so an exit after the phone's clock
 * went back is read too. Crashes from before this build, which no report was promised for, are
 * never sent: their processes kept no build (see below). One of this build before the first read,
 * as a crash early in the first launch with crash reports, is read at the first.
 *
 * A native crash's frames come from its tombstone (Android 12 and later; Android 11 hands over
 * none, and its native crashes go unreported), an ANR's from the main thread of its trace. A Java
 * crash's exit (`REASON_CRASH`) has no Java trace and the uncaught handler reported it already, so
 * it is never a second report. Each names the account and the build its process kept, the model
 * alone being this phone's; one whose process kept no build, as a build before this one, is none.
 */
internal class ExitInfos(
    private val prefs: SharedPreferences,
    private val facts: DeviceFacts,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** The reports among [exits] not read before, oldest first. */
    fun reportsSince(exits: List<PastExit>): List<CrashReport> {
        val seen = prefs.getStringSet(KEY_SEEN, null).orEmpty()
        // Kept before any trace is read: one that brought the reader down is not read again. The
        // cost: a death, or a write to the reports that fails, between this and the caller's
        // keeping of them loses the reports read here, which no later launch reads again. The
        // history Android keeps is short, so the set is too, and an exit gone from it is gone.
        prefs.edit().putStringSet(KEY_SEEN, exits.mapTo(HashSet(), ::key)).commit()
        return exits.filterNot { key(it) in seen }.sortedBy { it.timestampMs }.mapNotNull(::report)
    }

    /** An exit's mark among those read: its time, which no two exits of the app's one process share. */
    private fun key(exit: PastExit) = exit.timestampMs.toString()

    private fun report(exit: PastExit): CrashReport? {
        // The build that crashed, which an update since may have replaced: unknown, no report, as
        // its frames could be read back with no mapping and its version would blame another.
        val process = CrashAccount.pastProcessOf(exit.summary) ?: return null
        val (type, frames) = when (exit.kind) {
            PastExit.Kind.NATIVE_CRASH -> read(exit) { Tombstones.read(it) }?.let { it.exceptionType to it.frames }
            PastExit.Kind.ANR -> read(exit) { AnrTraces.mainThreadFrames(it) }?.let { ANR to it }
            PastExit.Kind.JAVA_CRASH, PastExit.Kind.OTHER -> null
        } ?: return null
        return CrashReport.of(
            id = newId(),
            userId = process.userId,
            source = CrashReport.Source.EXIT_INFO,
            facts = DeviceFacts(process.appVersion, process.appBuild, process.osVersion, facts.model),
            exceptionType = type,
            occurredAtMs = exit.timestampMs,
            frames = frames,
        )
    }

    /** [parse] of [exit]'s trace; null with none, or one that cannot be read. */
    private fun <T> read(exit: PastExit, parse: (InputStream) -> T?): T? =
        try {
            exit.trace()?.use(parse)
        } catch (_: java.io.IOException) {
            null
        }

    companion object {
        /** The file this keeps its mark in, beside nothing else. */
        const val PREFS_NAME = "crash_reports"

        /** The times of the exits in the history at the last read; absent before the first read. */
        const val KEY_SEEN = "exit_info_seen"

        private const val ANR = "ANR"
    }
}
