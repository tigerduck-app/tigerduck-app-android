package org.ntust.app.tigerduck.auth.session

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A school sign-out cancels the score system's shared transcript download before the school
 * session goes (#882), as it does course selection's and Moodle's fetches: one still out would
 * make its next request under whoever signs in next's cookies. Read from the sign-out's source,
 * whose collaborators a JVM test cannot build.
 */
class SchoolSignOutDownloadsTest {

    private val rel = "src/main/java/org/ntust/app/tigerduck/auth/session/SignOutPlans.kt"

    private fun source(): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, rel).let { if (it.isFile) return it.readText() }
            File(dir, "app/$rel").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel from ${File("").absolutePath}")
    }

    @Test
    fun `the school sign-out cancels the transcript downloads before the session goes`() {
        val source = source()
        val clear = source.indexOf("private fun clearAccount(")
        val cancel = source.indexOf("scoreService.cancelSharedFetches()", clear)
        val session = source.indexOf("sessionManager.signOut()", clear)
        assertTrue("the school sign-out no longer cancels the score downloads", clear >= 0 && cancel > clear)
        assertTrue("it cancels them only after the session is gone", cancel < session)
    }
}
