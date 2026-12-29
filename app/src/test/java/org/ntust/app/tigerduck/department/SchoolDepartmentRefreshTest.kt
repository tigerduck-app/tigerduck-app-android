package org.ntust.app.tigerduck.department

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException

/** When the student's department is asked for, what is kept of the answer, and what is sent (tigerduck-app#1318). */
class SchoolDepartmentRefreshTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val signIns = SignInSeries()
    private val asked = mutableListOf<String>()
    private val sent = mutableListOf<String>()
    private var mayRead = true

    private suspend fun refresh(stored: SchoolDepartment?, answer: () -> String?): SchoolDepartment? {
        val _ = prefs.school.department.set(stored, signIns.current)
        SchoolDepartmentRefresh(
            kept = prefs.school.department,
            studentId = { "B00000000" },
            fetch = { id, _ -> asked += id; answer() },
            upload = { name, _ -> sent += name },
            mayRead = { mayRead },
            now = { NOW },
        ).run(signIns.current)
        return prefs.school.department.get()
    }

    @Test
    fun `the school is asked again 30 days after it named a department and 7 after it named none`() {
        for ((confirmed, days, due) in listOf(
            Triple(true, 29, false), Triple(true, 30, true), Triple(false, 6, false), Triple(false, 7, true), Triple(true, -1, true),
        )) {
            assertEquals("$confirmed $days", due, SchoolDepartment.isDue(SchoolDepartment(CS, NOW - days * DAY, confirmed), NOW))
        }
        assertEquals(true, SchoolDepartment.isDue(null, NOW))
    }

    @Test
    fun `an answer without a department and a server's failure keep the known one and wait`() = runTest {
        val old = SchoolDepartment(CS, NOW - 40 * DAY, confirmed = true)
        val kept = SchoolDepartment(CS, NOW, confirmed = false)
        assertEquals(kept, refresh(old) { null })
        assertEquals(kept, refresh(old) { throw DepartmentServerError(500) })
        assertEquals(SchoolDepartment(null, NOW, confirmed = false), refresh(null) { null })
        assertEquals(SchoolDepartment(EE, NOW, confirmed = true), refresh(old) { EE })
        assertEquals(listOf(CS, CS, EE), sent)
    }

    @Test
    fun `a school that was not reached is asked with the next refresh`() = runTest {
        assertNull(refresh(null) { throw IOException("timed out") })
        assertNull(refresh(null) { throw DepartmentNotReached("not signed in") })
        assertEquals(2, asked.size)
        assertEquals(emptyList<String>(), sent)
    }

    @Test
    fun `a department still fresh is sent without a read, and nothing runs while a sign-in is held back`() = runTest {
        val fresh = SchoolDepartment(CS, NOW - DAY, confirmed = true)
        assertEquals(fresh, refresh(fresh) { throw AssertionError("asked") })
        assertEquals(listOf(CS), sent)
        mayRead = false
        assertNull(refresh(null) { throw AssertionError("asked") })
    }

    @Test
    fun `the kept department survives a restart and goes with the sign-out`() {
        val kept = SchoolDepartment(CS, NOW, confirmed = true)
        val _ = prefs.school.department.set(kept, signIns.current)
        assertEquals(kept, AppPreferences(context).school.departmentShown.value)

        prefs.forgetSchoolChoices()
        assertNull(prefs.school.departmentShown.value)
        assertNull(AppPreferences(context).school.department.get())
    }

    private companion object {
        const val CS = "資訊工程系"
        const val EE = "電機工程系"
        const val DAY = 24 * 60 * 60 * 1000L
        const val NOW = 1_800_000_000_000L
    }
}
