package org.ntust.app.tigerduck.department

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.testSignIn

/** The read of the double major and minor system, over made-up answers; the cases are iOS's (tigerduck-app#1318). */
class StudentDepartmentServiceTest {

    private val sent = mutableListOf<Request>()
    private var signedInAt = 1L

    /** The site: its root answers [root], landing on [rootAt], and the student's record is [info] with [code]. */
    private fun service(
        info: String = "", code: Int = 200, root: String = "<html>雙主修</html>", rootAt: String = StudentDepartmentService.ROOT,
        signedIn: Boolean = true, onRoot: () -> Unit = {},
    ): StudentDepartmentService {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            sent += request
            val isRoot = request.method == "GET"
            if (isRoot) onRoot()
            Response.Builder()
                .request(if (isRoot) request.newBuilder().url(rootAt).build() else request)
                .protocol(Protocol.HTTP_1_1).code(if (isRoot) 200 else code).message("")
                .body((if (isRoot) root else info).toResponseBody("text/html".toMediaType()))
                .build()
        }.build()
        return StudentDepartmentService({ client }, { signedIn }, { signedInAt })
    }

    private fun info(studentId: String = "B00000000", department: String = "\\\"資訊工程系 \\\"") =
        """{"serverModel":"{\"StudentId\":\"$studentId\",\"Department\":$department,\"Email\":null}","serverMessage":"\"\""}"""

    @Test
    fun `the department is the one the school names for this student, asked for on the live session`() = runTest {
        assertEquals("資訊工程系", service(info()).fetch("b00000000", testSignIn()))
        assertEquals(listOf("GET", "POST"), sent.map { it.method })
        assertEquals(StudentDepartmentService.ROOT + "Announcement/QueryStudentInfo", sent.last().url.toString())
        assertEquals("{}", Buffer().also { sent.last().body!!.writeTo(it) }.readUtf8())
    }

    @Test
    fun `an answer that names no department, or is a page, gives none`() = runTest {
        assertNull(service(info(department = "\\\"\\\"")).fetch("B00000000", testSignIn()))
        assertNull(service(info(department = "null")).fetch("B00000000", testSignIn()))
        assertNull(service("<html>維護中</html>").fetch("B00000000", testSignIn()))
    }

    @Test
    fun `another student's answer, a server failure and no session are errors`() = runTest {
        assertNotReached { service(info(studentId = "B00000001")).fetch("B00000000", testSignIn()) }
        assertNotReached { service(info(), signedIn = false).fetch("B00000000", testSignIn()) }
        try {
            service("", code = 503).fetch("B00000000", testSignIn())
            fail("a server failure was read as an answer")
        } catch (e: DepartmentServerError) {
            assertEquals(503, e.code)
        }
    }

    @Test
    fun `a sign-in page in its answer is a refusal, sent no password`() = runTest {
        val signInPage = """<form id="loginForm" action="/account/login" method="post"><input name="Username"/><input name="Password" type="password"/></form>"""
        val service = service(root = signInPage, rootAt = "https://ssoam2.ntust.edu.tw/account/login")

        assertNull(service.fetch("B00000000", testSignIn()))
        assertEquals(listOf("GET"), sent.map { it.method })

        // Unless another sign-in renewed the session meanwhile, whose cookies this read went without.
        assertNotReached {
            service(root = signInPage, rootAt = "https://ssoam2.ntust.edu.tw/account/login", onRoot = { signedInAt = 2L })
                .fetch("B00000000", testSignIn())
        }
    }

    @Test
    fun `nothing is asked for a student who signed out`() = runTest {
        val signIns = SignInSeries()
        val old = signIns.current
        signIns.end()

        assertNotReached { service(info()).fetch("B00000000", old) }
        assertTrue(sent.isEmpty())
    }

    private suspend fun assertNotReached(ask: suspend () -> String?) {
        val answer = try {
            ask()
        } catch (_: DepartmentNotReached) {
            return
        }
        fail("answered $answer")
    }
}
