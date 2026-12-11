package org.ntust.app.tigerduck.crash

import java.util.UUID

/**
 * Records a Java or Kotlin crash and hands it on (MOCK-SPEC 3.2): one small report written to disk
 * as the process is about to die ([PendingCrashReports.writeUncaught]), synchronously, naming the
 * account the launch has at that moment ([userId]), and then always [previous], the handler that
 * was there before, so the system still shows its dialog and ends the process, and Play still
 * gets its copy. Nothing about recording may stand in the way of that: any failure is dropped.
 */
internal class UncaughtCrashHandler(
    private val store: PendingCrashReports,
    private val facts: DeviceFacts,
    private val userId: () -> String?,
    private val clock: () -> Long,
    /** The handler before this one, which every crash is handed on to. */
    internal val previous: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            throwableReport(error, facts, userId(), clock(), UUID.randomUUID().toString())?.let(store::writeUncaught)
        } catch (_: Throwable) {
            // Recording is not worth a crash of its own, nor a crash left unhandled.
        } finally {
            previous?.uncaughtException(thread, error)
        }
    }
}
