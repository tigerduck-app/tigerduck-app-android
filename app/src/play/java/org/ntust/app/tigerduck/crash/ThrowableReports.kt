package org.ntust.app.tigerduck.crash

/** The package every class of the app's own code, this module's and `:shared`'s, is named under. */
private const val APP_PACKAGE = "org.ntust.app.tigerduck."

/**
 * A Java or Kotlin crash as the uncaught handler reports it (MOCK-SPEC 3.2): the throwable's class
 * as the type, never its message, and the frames of the thread it was thrown on, top first, at
 * most 64. Null for a throwable with no frames, as iOS drops a crash without a call stack.
 */
internal fun throwableReport(error: Throwable, facts: DeviceFacts, userId: String?, atMs: Long, id: String): CrashReport? =
    CrashReport.of(
        id = id,
        userId = userId,
        source = CrashReport.Source.UNCAUGHT_HANDLER,
        facts = facts,
        exceptionType = error.javaClass.name,
        occurredAtMs = atMs,
        frames = error.stackTrace.asSequence().take(CrashReport.MAX_FRAMES).map(::javaFrame).toList(),
    )

/**
 * A Java or Kotlin frame: its class, its method, and its file and line. A release build's R8 drops
 * the file, and keeps a line the mapping reads back, so a line without a file is kept as Android
 * prints it, `Unknown Source:12`. A native method has neither.
 *
 * In the app only for the app's own package: R8 renames classes, the libraries' as well as the
 * app's, so an obfuscated name could be either and is never taken for the app's.
 */
internal fun javaFrame(element: StackTraceElement) = CrashFrame(
    image = element.className,
    symbol = element.methodName,
    location = when {
        element.lineNumber >= 0 -> "${element.fileName ?: "Unknown Source"}:${element.lineNumber}"
        else -> element.fileName
    },
    inApp = isAppClass(element.className),
)

/** Whether [className] names a class of the app's own code, by its package. */
internal fun isAppClass(className: String): Boolean = className.startsWith(APP_PACKAGE)
