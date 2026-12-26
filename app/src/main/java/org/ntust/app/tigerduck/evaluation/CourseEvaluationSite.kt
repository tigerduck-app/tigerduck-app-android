package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ntust.app.tigerduck.network.HtmlParser
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.RequestsStoppedException
import org.ntust.app.tigerduck.shared.account.SignIn
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/** Why the school's course evaluation could not be read. */
sealed class CourseEvaluationError(message: String) : Exception(message) {
    class NotAuthenticated : CourseEvaluationError("not signed in to the course evaluation")
    class InvalidResponse : CourseEvaluationError("course evaluation: unreadable answer")

    /** A page the readers were not written against; it was reported when it came back 2xx. */
    class PageChanged : CourseEvaluationError("course evaluation page changed")

    /** A 5xx at the school: a passing server error, asked again ([org.ntust.app.tigerduck.network.isTransientFailure]), no sooner than its `Retry-After`. */
    class ServerError(val retryAfterMs: Long? = null) : CourseEvaluationError("course evaluation: server error")
}

/** A post's outcome, the list read after it, and when that read began. */
data class SubmitAnswer(val outcome: EvaluationOutcome, val list: EvaluationList?, val listReadStartedAtMs: Long)

/** The school's course evaluation for one sign-in of one student, read and posted in one language. */
interface EvaluationSite {
    val signIn: SignIn
    val studentId: String

    /** The language the school's pages are read and posted in: English unless the app is in Chinese. */
    val english: Boolean

    /** The open evaluation's list, or null while none is open. */
    suspend fun openList(): EvaluationList?

    suspend fun list(term: EvaluationTerm): EvaluationList

    /** Opens a course's form as the list's own link does. Opening one records nothing. */
    suspend fun form(course: EvaluationCourse, list: EvaluationList): EvaluationForm

    /** The forms that opened, by course number, a few at a time. */
    suspend fun forms(courses: List<EvaluationCourse>, list: EvaluationList): Map<String, EvaluationForm>

    /** A new captcha, which replaces the session's earlier one. */
    suspend fun captcha(): ByteArray

    /**
     * Posts one course's answers once and judges the outcome on the list read after it. The course
     * is marked unsure on disk before the post goes and stays so until an outcome is known, unless
     * the post certainly never left; it is never posted again by itself. When the mark does not reach
     * disk nothing is sent ([EvaluationOutcome.NotSent]).
     */
    suspend fun submit(body: String, form: EvaluationForm, before: EvaluationList): SubmitAnswer
}

/**
 * What a site needs of the app's school session ([org.ntust.app.tigerduck.network.NtustSessionManager]
 * and [org.ntust.app.tigerduck.network.SsoLoginService]): its client and shared jar, the language
 * cookie, and a sign-in through SSO.
 */
class SchoolSession(
    val client: OkHttpClient,
    /** Whether a sign-in of the school session is recent enough to try a page before signing in again. */
    val sessionWarm: () -> Boolean,
    val useLanguage: (english: Boolean, service: HttpUrl) -> Unit,
    val keepSitesChinese: () -> Unit,
    val dropCookies: (host: String) -> Unit,
    val signIn: suspend (service: String, studentId: String, password: String, isStillWanted: () -> Boolean) -> Boolean,
)

/**
 * [EvaluationSite] at the school's JudgeCourseServ, as the iPhone's `CourseEvaluationSite`. Every
 * request goes in the site's language ([SchoolSession.useLanguage]) and leaves every other school
 * site Chinese after it. A page the readers refuse is reported ([report]) when it came back 2xx.
 */
internal class SchoolEvaluationSite(
    private val school: SchoolSession,
    override val signIn: SignIn,
    override val studentId: String,
    private val password: String,
    override val english: Boolean,
    private val rules: EvaluationRulesStore,
    private val report: (EvaluationReport.Kind, EvaluationTerm, List<String>, String, String?) -> Unit,
    private val memory: EvaluationMemory,
    private val sleep: suspend (Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : EvaluationSite {
    private class Page(val html: String, val url: HttpUrl, val status: Int, val location: String? = null, val retryAfterMs: Long? = null)

    private val client: OkHttpClient get() = school.client

    /** The post goes once and where it was addressed: no redirect followed, no retry after a dropped connection. */
    private val postClient: OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    }

    override suspend fun openList(): EvaluationList? = coroutineScope {
        if (!signIn.isCurrent) throw CourseEvaluationError.NotAuthenticated()
        if (!school.sessionWarm()) signInToService()
        val rulesRefresh = async { rules.refresh() }
        val page = signedInPage(Request.Builder().url(ENTRY_URL).get().build())
        rulesRefresh.await()
        // While no evaluation is open the service answers 200 at the entry page itself. Any other
        // status says nothing about whether one is.
        if (page.status >= 500) throw CourseEvaluationError.ServerError(page.retryAfterMs)
        if (page.status !in SUCCESS) throw CourseEvaluationError.InvalidResponse()
        val term = EvaluationTerm.ofListPath(page.url.encodedPath) ?: return@coroutineScope null
        parsed(EvaluationReport.Kind.LIST, term, page, rules.current()) { EvaluationListPage.parse(page.html, term, it) }
    }

    override suspend fun list(term: EvaluationTerm): EvaluationList {
        val page = signedInPage(Request.Builder().url(url(term.listPath)).get().build())
        if (page.status >= 500) throw CourseEvaluationError.ServerError(page.retryAfterMs)
        return parsed(EvaluationReport.Kind.LIST, term, page, rules.current()) { EvaluationListPage.parse(page.html, term, it) }
    }

    override suspend fun form(course: EvaluationCourse, list: EvaluationList): EvaluationForm {
        var opened = course
        var page = page(opening(course, list))
        if (isBounced(page)) {
            // The list's token ended with its session: the form is asked with a new list's.
            val renewed = list(list.term)
            opened = renewed.courses.firstOrNull { it.courseNo == course.courseNo } ?: throw CourseEvaluationError.InvalidResponse()
            page = page(opening(opened, renewed))
            if (isBounced(page)) throw CourseEvaluationError.NotAuthenticated()
        }
        if (page.status >= 500) throw CourseEvaluationError.ServerError(page.retryAfterMs)
        if (page.url.encodedPath != list.term.formPath) throw CourseEvaluationError.PageChanged()
        val current = rules.current()
        val form = parsed(EvaluationReport.Kind.FORM, list.term, page, current) {
            EvaluationFormPage.parse(page.html, list.term, opened, english, it)
        }
        if (form.unlisted.isNotEmpty() && page.status in SUCCESS) {
            report(EvaluationReport.Kind.UNKNOWN_FORM, list.term, form.unlisted, page.html, current.etag)
        }
        return form
    }

    /** The request that opens [course]'s form from [list], with that list's token. */
    private fun opening(course: EvaluationCourse, list: EvaluationList): Request {
        val opening = course.opening ?: throw CourseEvaluationError.InvalidResponse()
        val body = FormEncoding.body(
            listOf(
                "courseNo" to course.courseNo, "subKind" to opening.subKind,
                "givelessonteach" to opening.givelessonteach, "__RequestVerificationToken" to list.token,
            ),
        )
        return posting(list.term.formPath, body, referer = list.term.listPath)
    }

    // A few at a time: the school once took a burst from one address for an attack.
    override suspend fun forms(courses: List<EvaluationCourse>, list: EvaluationList): Map<String, EvaluationForm> =
        courses.chunked(FORMS_AT_ONCE).flatMap { chunk ->
            coroutineScope {
                chunk.map { course -> async { course.courseNo to orNull { form(course, list) } } }.awaitAll()
            }
        }.mapNotNull { (courseNo, form) -> form?.let { courseNo to it } }.toMap()

    override suspend fun captcha(): ByteArray = withContext(Dispatchers.IO) {
        if (!signIn.isCurrent) throw CourseEvaluationError.NotAuthenticated()
        val request = Request.Builder().url(url("/JudgeCourseServ/Captcha/GenerateCaptcha?t=${now()}")).get().build()
        client.newCall(request).execute().use { response ->
            val type = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
            val bytes = response.body.bytes()
            val png = bytes.size >= PNG_MAGIC.size && PNG_MAGIC.indices.all { bytes[it] == PNG_MAGIC[it] }
            if (response.code != 200 || type != "image/png" || bytes.size > MAX_CAPTCHA_BYTES || !png) {
                throw CourseEvaluationError.InvalidResponse()
            }
            bytes
        }
    }

    override suspend fun submit(body: String, form: EvaluationForm, before: EvaluationList): SubmitAnswer {
        // Every request of this site goes in its language, so none can take the form's cookie away
        // while it is posted. A form read before the app's language changed is not posted, nor
        // one under a sign-in that ended (the mark below).
        if (form.isEnglish != english) return SubmitAnswer(EvaluationOutcome.Unknown, null, now())
        val wasUnsure = form.courseNo in memory.unsure.value
        // On disk before the post goes (EvaluationMemory.markUnsure), off the caller's thread; the
        // mark is the sign-in's last check before the post, under its lock. Nothing goes without it:
        // a course held in memory alone could go again after a restart. Only a write the disk
        // refused is told as one; a sign-in that ended took its page with it.
        when (withContext(Dispatchers.IO) { memory.markUnsure(form.courseNo, signIn) }) {
            EvaluationMemory.Mark.ON_DISK -> Unit
            EvaluationMemory.Mark.REFUSED -> return SubmitAnswer(EvaluationOutcome.NotSent, null, now())
            EvaluationMemory.Mark.SIGNED_OUT -> return SubmitAnswer(EvaluationOutcome.Unknown, null, now())
        }
        val posted = try {
            page(posting(form.term.submitPath, body, referer = form.term.formPath), postClient)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Certainly not sent (no address, no connection): the mark this post set goes. Any
            // other failure may have reached the school, and the course stays unsure.
            if (!wasUnsure && neverSent(e)) memory.clearUnsure(form.courseNo, signIn)
            return SubmitAnswer(EvaluationOutcome.Unknown, null, now())
        }
        val afterStartedAt = now()
        val after = listOrNull(form.term) ?: return SubmitAnswer(EvaluationOutcome.Unknown, null, afterStartedAt)
        return when (val outcome = EvaluationOutcome.judge(posted.status, posted.location, posted.html, before.doneByCourse, after, form.courseNo)) {
            EvaluationOutcome.Accepted -> {
                memory.clearUnsure(form.courseNo, signIn)
                SubmitAnswer(outcome, after, afterStartedAt)
            }
            is EvaluationOutcome.Rejected -> confirmRejected(outcome, form, after, afterStartedAt)
            // judge never answers NotSent; were it to, the post went, and the course stays unsure.
            EvaluationOutcome.Unknown, EvaluationOutcome.NotSent -> SubmitAnswer(EvaluationOutcome.Unknown, after, afterStartedAt)
        }
    }

    /** A rejection counts only once a later read still shows the course pending. */
    private suspend fun confirmRejected(
        outcome: EvaluationOutcome.Rejected,
        form: EvaluationForm,
        after: EvaluationList,
        afterStartedAt: Long,
    ): SubmitAnswer {
        sleep(REJECTION_RECHECK_MS)
        val againStartedAt = now()
        val again = listOrNull(form.term) ?: return SubmitAnswer(EvaluationOutcome.Unknown, after, afterStartedAt)
        if (again.courses.firstOrNull { it.courseNo == form.courseNo }?.isDone != false) {
            return SubmitAnswer(EvaluationOutcome.Unknown, again, againStartedAt)
        }
        memory.clearUnsure(form.courseNo, signIn)
        return SubmitAnswer(outcome, again, againStartedAt)
    }

    private suspend fun listOrNull(term: EvaluationTerm): EvaluationList? = orNull { list(term) }

    /** [block]'s answer, or null for any failure but a cancellation, which goes on. */
    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun posting(path: String, body: String, referer: String): Request {
        val sent = body.toByteArray(Charsets.UTF_8)
        return Request.Builder()
            .url(url(path))
            .post(OneShotBody(sent))
            .header("Origin", EvaluationTerm.ORIGIN)
            .header("Referer", EvaluationTerm.ORIGIN + referer)
            .build()
    }

    private suspend fun <T> parsed(
        kind: EvaluationReport.Kind,
        term: EvaluationTerm,
        page: Page,
        current: CurrentRules,
        parse: (EvaluationRules) -> T,
    ): T = try {
        withContext(Dispatchers.Default) { parse(current.rules) }
    } catch (changed: EvaluationPageChanged) {
        // An error page, such as the school refusing this address, is no layout of the service's.
        if (page.status in SUCCESS) report(kind, term, changed.problems, page.html, current.etag)
        throw CourseEvaluationError.PageChanged()
    }

    private suspend fun signInToService() {
        val signedIn = school.signIn(ENTRY_URL, studentId, password) { signIn.isCurrent }
        if (!signedIn) throw CourseEvaluationError.NotAuthenticated()
    }

    /**
     * The jar is shared, so a request of a sign-in no longer current would go out with the next
     * account's cookies.
     */
    private suspend fun page(request: Request, through: OkHttpClient = client): Page = withContext(Dispatchers.IO) {
        if (!signIn.isCurrent) throw CourseEvaluationError.NotAuthenticated()
        school.useLanguage(english, SERVICE)
        try {
            through.newCall(request).execute().use { response ->
                Page(response.body.string(), response.request.url, response.code, response.header("Location"), response.retryAfterMs())
            }
        } finally {
            school.keepSitesChinese()
        }
    }

    /**
     * A page of the service, signed in again once when the school sends it elsewhere. The service's
     * server answers 400 to a request whose cookies pass its header limit; its cookies go then too.
     */
    private suspend fun signedInPage(request: Request): Page {
        val first = page(request)
        if (!isBounced(first)) return first
        if (!signIn.isCurrent) throw CourseEvaluationError.NotAuthenticated()
        school.dropCookies(EvaluationTerm.HOST)
        signInToService()
        val again = page(request)
        if (isBounced(again)) throw CourseEvaluationError.NotAuthenticated()
        return again
    }

    /** A failure before a byte of the request left: the name not looked up, no connection made, no TLS session agreed, or every request stopped. */
    private fun neverSent(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(MAX_CAUSES).any {
        it is UnknownHostException || it is ConnectException || it is NoRouteToHostException || it is SSLHandshakeException ||
            it is RequestsStoppedException
    }

    private fun isBounced(page: Page): Boolean =
        page.url.host != EvaluationTerm.HOST || page.status == HTTP_BAD_REQUEST || HtmlParser.isSSOLoginPage(page.html, page.url)

    /** A form body OkHttp sends once: a request whose body is one-shot is never sent again by OkHttp itself. */
    private class OneShotBody(private val bytes: ByteArray) : okhttp3.RequestBody() {
        private val sent = bytes.toRequestBody(FORM)

        override fun contentType() = sent.contentType()
        override fun contentLength() = sent.contentLength()
        override fun writeTo(sink: okio.BufferedSink) = sent.writeTo(sink)
        override fun isOneShot() = true
    }

    companion object {
        const val ENTRY_URL = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/"
        private val SERVICE = ENTRY_URL.toHttpUrl()
        private val FORM = "application/x-www-form-urlencoded".toMediaType()
        private val SUCCESS = 200..299
        private const val HTTP_BAD_REQUEST = 400
        private const val FORMS_AT_ONCE = 4
        private const val MAX_CAPTCHA_BYTES = 64 * 1024
        private const val REJECTION_RECHECK_MS = 3_000L
        private const val MAX_CAUSES = 16
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        private fun url(path: String) = EvaluationTerm.ORIGIN + path
    }
}
