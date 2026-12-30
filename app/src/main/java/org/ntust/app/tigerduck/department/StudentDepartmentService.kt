package org.ntust.app.tigerduck.department

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.network.HtmlParser
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.network.SsoPages
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The school answered with an error of its own, [code]: asked again as after an answer that names no department. */
class DepartmentServerError(val code: Int) : IOException("student department: HTTP $code")

/** The school was not reached, or answered for no one or another student: asked again with the next refresh. */
class DepartmentNotReached(why: String) : IOException("student department: $why")

/**
 * Reads the student's department from the school's double major and minor system on cour01, on the
 * school session the app holds ([ensureSignedIn]). The system says it lets in only some years, and
 * what it answers anyone else is unknown, so a sign-in page in its answer is a refusal and gets no
 * password, whose refusal would count. As iOS `StudentDepartmentService`; the answers' shapes are in
 * its `api-poc/api/ntust/student_departments.py`.
 */
@Singleton
class StudentDepartmentService internal constructor(
    private val client: () -> OkHttpClient,
    private val ensureSignedIn: suspend () -> Boolean,
    /** When the school session last signed in: another sign-in meanwhile may have emptied the cookies this read went with. */
    private val signedInAtMs: () -> Long,
) {
    @Inject constructor(sessionManager: NtustSessionManager, authService: AuthService) : this(
        client = { sessionManager.client },
        ensureSignedIn = { authService.ensureAuthenticated() },
        signedInAtMs = { sessionManager.loginTimestampMs },
    )

    /**
     * The department the school names for [studentId]; null when it refuses the student or names
     * none. Throws [DepartmentServerError] or [DepartmentNotReached], or another failure to reach it.
     */
    suspend fun fetch(studentId: String, signIn: SignIn): String? {
        if (!signIn.isCurrent || !ensureSignedIn()) throw DepartmentNotReached("not signed in")
        return withContext(Dispatchers.IO) { read(studentId, signIn) }
    }

    private fun read(studentId: String, signIn: SignIn): String? {
        val signedInAt = signedInAtMs()
        val answer = try {
            check(signIn)
            val pages = SsoPages(client())
            val (first, firstUrl) = pages.fetchPage(ROOT)
            val (html, url) = pages.resolveOIDCBridgeForms(first, firstUrl)
            if (HtmlParser.isSSOLoginPage(html, url) || HtmlParser.isSsoHost(url.host)) null else studentInfo(signIn)
        } catch (e: SsoLoginError.HttpStatus) {
            throw DepartmentServerError(e.code)
        }
        if (answer == null && signedInAtMs() != signedInAt) throw DepartmentNotReached("the session changed")
        return answer?.let { departmentIn(it, studentId) }
    }

    /** The student's record as the system answers it; null when it sent the request to a sign-in page. */
    private fun studentInfo(signIn: SignIn): String? {
        check(signIn)
        val request = Request.Builder().url(ROOT + "Announcement/QueryStudentInfo").post("{}".toRequestBody(JSON)).build()
        return client().newCall(request).execute().use { response ->
            when {
                HtmlParser.isSsoHost(response.request.url.host) -> null
                !response.isSuccessful -> throw DepartmentServerError(response.code)
                else -> response.body.string()
            }
        }
    }

    private fun check(signIn: SignIn) {
        if (!signIn.isCurrent) throw DepartmentNotReached("signed out")
    }

    internal companion object {
        const val ROOT = "https://cour01.ntust.edu.tw/StudentDoubleMajor/"
        private val JSON = "application/json".toMediaType()

        /**
         * The department [answer] names, the student's record being JSON in a string of it; null for
         * a page, a record that cannot be read or one that names none. Another student's, from a
         * session an earlier account left, is no answer.
         */
        fun departmentIn(answer: String, studentId: String): String? {
            val student = runCatching { objectOf(objectOf(answer)?.get("serverModel")?.asString) }.getOrNull() ?: return null
            val id = text(student, "StudentId") ?: return null
            if (!id.equals(studentId.trim(), ignoreCase = true)) throw DepartmentNotReached("another student's answer")
            return text(student, "Department")
        }

        private fun objectOf(json: String?): JsonObject? =
            json?.let(JsonParser::parseString)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun text(json: JsonObject, key: String): String? =
            runCatching { json.get(key)?.takeUnless { it.isJsonNull }?.asString }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
