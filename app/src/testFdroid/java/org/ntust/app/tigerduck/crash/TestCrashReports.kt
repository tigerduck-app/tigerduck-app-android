package org.ntust.app.tigerduck.crash

import android.content.Context

/** The F-Droid build's [CrashReports] for a JVM test, which keeps nothing; its constructor differs by flavor. */
@Suppress("UNUSED_PARAMETER")
internal fun testCrashReports(context: Context): CrashReports = CrashReports()
