package org.ntust.app.tigerduck.penpal

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.auth.retryingAfterRelogin
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.EmptyBody
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The backend's pen pal routes (`docs/api-v4.md` on tigerduck-backend, "Pen pals"), as iOS's
 * `PenPalClient`. Every request goes with [SignIn]'s session, and none goes once that
 * sign-in has ended ([NotSignedInException]). A refusal the backend names that a screen tells apart
 * is thrown as a [PenPalRefusedException]; any other refusal as a [BackendException] with its status
 * and code; an answer of the wrong shape as a [PenPalUnreadableException]. An id is a pairing's or a
 * request's; a pairing code and a student ID travel only in a body.
 */
interface PenPalBackend {
    /** The list with its ETag, or null on a 304: still the list [etag] came with. */
    suspend fun list(etag: String?, signIn: SignIn): ETagged<PenPalList>?

    suspend fun classTable(id: String, signIn: SignIn): PenPalClassTable

    suspend fun clubs(id: String, signIn: SignIn): PenPalClubs

    suspend fun assignments(id: String, signIn: SignIn): PenPalAssignments

    /** Sets the caller's own switches [change] names; the answer holds all of them. */
    suspend fun allow(change: PenPalAllowChange, id: String, signIn: SignIn): ListedPenPal

    /** Ends the pairing, for both students; also fine for one that already ended. [blocking] blocks the other one too. */
    suspend fun end(id: String, blocking: Boolean, signIn: SignIn)

    /** The caller's own link, made at the first ask. */
    suspend fun link(signIn: SignIn): OwnPenPalLink

    /** Another link in place of the caller's, whose old one then pairs with no one. */
    suspend fun resetLink(signIn: SignIn): OwnPenPalLink

    suspend fun requests(signIn: SignIn): PenPalRequestLists

    /**
     * Asks the student with [studentId]; the pairing, when they had asked the caller too. The
     * backend answers the same whether or not there is such a student.
     */
    suspend fun request(studentId: String, signIn: SignIn): ListedPenPal?

    suspend fun withdrawRequest(studentId: String, signIn: SignIn)

    suspend fun acceptRequest(id: String, signIn: SignIn): ListedPenPal

    /** Refuses [studentId]'s request, or clears a withdrawn one; [blocking] blocks them, request or none. */
    suspend fun refuseRequest(studentId: String, blocking: Boolean, signIn: SignIn)

    /** The students the caller blocked, newest first. */
    suspend fun blocks(signIn: SignIn): List<PenPalBlock>

    suspend fun unblock(studentId: String, signIn: SignIn)

    suspend fun report(report: PenPalReport, signIn: SignIn)

    suspend fun look(code: String, signIn: SignIn): PenPalCodeState

    suspend fun ask(code: String, signIn: SignIn): PenPalCodeState

    suspend fun withdraw(code: String, signIn: SignIn)
}

/**
 * [PenPalBackend] over HTTP. Built as [org.ntust.app.tigerduck.push.SettingsDocumentApiClient] is:
 * the base is read on each call, the header comes from [AuthTokenManager.requireAuthHeader], and the
 * session guard ([guardedBy]) sends it only to the backend that issued it. As iOS's backend client
 * does for every request, a session the backend refuses (401) is signed in again once ([relogin])
 * and the request sent once more. Nothing here logs: a code, a link or a body is never written out,
 * and a failure's message names the route and the status only.
 */
@Singleton
class PenPalClient internal constructor(
    baseClient: OkHttpClient,
    private val prefs: AppPreferences,
    private val authTokenManager: AuthTokenManager,
    private val relogin: suspend (SignIn) -> Boolean,
) : PenPalBackend {
    @Inject
    constructor(baseClient: OkHttpClient, prefs: AppPreferences, authTokenManager: AuthTokenManager) :
        this(baseClient, prefs, authTokenManager, authTokenManager::signInAgain)

    private val baseUrl: String
        get() = resolveAnnouncementEndpoint(prefs).url.trimEnd('/')

    // Past any HTTP cache, which could answer the list's revalidation itself and hide the 304. No
    // redirect is followed, as by the course-change store: a 307 or 308 to another host would take
    // a POST's pairing code there. A 3xx fails.
    private val client = baseClient.newBuilder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("Accept", "application/json").build()) }
        .guardedBy(authTokenManager)
        .build()

    private val routes = BackendServices(PenPalRoutes::class.java, client)

    override suspend fun list(etag: String?, signIn: SignIn): ETagged<PenPalList>? {
        val sent = etag?.takeIf { it.isNotEmpty() }
        return session(signIn, { list(it, sent) }) { response ->
            if (sent != null && response.code == HTTP_NOT_MODIFIED) {
                null
            } else {
                ETagged(PenPalWire.list(answer(response, "pen pal list")), response.header("ETag")?.takeIf { it.isNotEmpty() })
            }
        }
    }

    override suspend fun classTable(id: String, signIn: SignIn): PenPalClassTable =
        byId(signIn, "pen pal class table", id, PenPalRoutes::classTable, PenPalWire::classTable)

    override suspend fun clubs(id: String, signIn: SignIn): PenPalClubs =
        byId(signIn, "pen pal clubs", id, PenPalRoutes::clubs, PenPalWire::clubs)

    override suspend fun assignments(id: String, signIn: SignIn): PenPalAssignments =
        byId(signIn, "pen pal assignments", id, PenPalRoutes::assignments, PenPalWire::assignments)

    override suspend fun allow(change: PenPalAllowChange, id: String, signIn: SignIn): ListedPenPal =
        byId(signIn, "pen pal switches", id, { auth, path -> allow(auth, path, PenPalWire.allowBody(change)) }, PenPalWire::penPal)

    override suspend fun end(id: String, blocking: Boolean, signIn: SignIn) =
        byId(signIn, "pen pal end", id, { auth, path -> end(auth, path, true.takeIf { blocking }, EmptyBody) }) { }

    override suspend fun link(signIn: SignIn): OwnPenPalLink =
        read(signIn, "pen pal link", { link(it) }, PenPalWire::ownLink)

    override suspend fun resetLink(signIn: SignIn): OwnPenPalLink =
        read(signIn, "pen pal link reset", { resetLink(it) }, PenPalWire::ownLink)

    override suspend fun requests(signIn: SignIn): PenPalRequestLists =
        read(signIn, "pen pal requests", { requests(it) }, PenPalWire::requests)

    override suspend fun request(studentId: String, signIn: SignIn): ListedPenPal? =
        read(signIn, "pen pal request", { request(it, PenPalWire.studentBody(studentId)) }, PenPalWire::sentRequest)

    override suspend fun withdrawRequest(studentId: String, signIn: SignIn) =
        read(signIn, "pen pal request withdraw", { withdrawRequest(it, PenPalWire.studentBody(studentId)) }) { }

    override suspend fun acceptRequest(id: String, signIn: SignIn): ListedPenPal =
        byId(signIn, "pen pal request accept", id, PenPalRoutes::acceptRequest, PenPalWire::penPal)

    override suspend fun refuseRequest(studentId: String, blocking: Boolean, signIn: SignIn) =
        read(signIn, "pen pal request refuse", { refuseRequest(it, PenPalWire.studentBody(studentId, blocking)) }) { }

    override suspend fun blocks(signIn: SignIn): List<PenPalBlock> =
        read(signIn, "pen pal blocks", { blocks(it) }, PenPalWire::blocks)

    override suspend fun unblock(studentId: String, signIn: SignIn) =
        read(signIn, "pen pal unblock", { unblock(it, PenPalWire.studentBody(studentId)) }) { }

    override suspend fun report(report: PenPalReport, signIn: SignIn) =
        read(signIn, "pen pal report", { report(it, PenPalWire.reportBody(report)) }) { }

    override suspend fun look(code: String, signIn: SignIn): PenPalCodeState =
        read(signIn, "pen pal code look", { look(it, PenPalWire.codeBody(code)) }, PenPalWire::codeState)

    override suspend fun ask(code: String, signIn: SignIn): PenPalCodeState =
        read(signIn, "pen pal code ask", { ask(it, PenPalWire.codeBody(code)) }, PenPalWire::codeState)

    override suspend fun withdraw(code: String, signIn: SignIn) =
        read(signIn, "pen pal code withdraw", { withdraw(it, PenPalWire.codeBody(code)) }) { }

    /** A request of [signIn]'s with its session's header, answered by [decode] of a 2xx body. */
    private suspend fun <T> read(
        signIn: SignIn,
        what: String,
        call: PenPalRoutes.(auth: String) -> Call,
        decode: (String) -> T,
    ): T = session(signIn, call) { response -> decode(answer(response, what)) }

    /** [read] of a route by [id], which is refused before anything is sent unless it is a UUID ([path]). */
    private suspend fun <T> byId(
        signIn: SignIn,
        what: String,
        id: String,
        call: PenPalRoutes.(auth: String, path: String) -> Call,
        decode: (String) -> T,
    ): T {
        val path = path(id)
        return read(signIn, what, { call(it, path) }, decode)
    }

    /** [call] with [signIn]'s session, once more after a refused session signs in again. */
    private suspend fun <T> session(signIn: SignIn, call: PenPalRoutes.(auth: String) -> Call, take: (Response) -> T): T =
        retryingAfterRelogin(signIn, relogin) { pinned ->
            withContext(Dispatchers.IO) {
                val request = routes.at(baseUrl).call(authTokenManager.requireAuthHeader(pinned))
                // Asked again once the header is on, with nothing left to suspend on before the
                // request goes, as a settings write does: a sign-out meanwhile sends nothing.
                if (!pinned.isCurrent) throw NotSignedInException()
                request.execute().use(take)
            }
        }

    private companion object {
        const val HTTP_NOT_MODIFIED = 304

        /**
         * An id as a path names it: lower case, as iOS sends a UUID; the backend matches any case.
         * Anything but a UUID, such as a pairing code passed by mistake, is refused before any
         * request, so a code never reaches an address; the message does not quote it.
         */
        fun path(id: String): String {
            require(PenPalWire.isId(id)) { "not a pen pal or request id" }
            return id.lowercase()
        }

        /** [response]'s body when it is a 2xx; else the refusal it carries, thrown. */
        fun answer(response: Response, what: String): String {
            if (!response.isSuccessful) throw refusal(response, what)
            return response.body.string()
        }

        /** The backend's refusal, by its code: one a screen tells apart, else its status and code. */
        fun refusal(response: Response, what: String): IOException {
            val error = BackendError.of(response)
            return PenPalRefusal.of(error.code)?.let { PenPalRefusedException(it, error.status) }
                ?: BackendException(error, "$what failed: HTTP ${response.code}")
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class PenPalBackendModule {
    @Binds
    abstract fun backend(client: PenPalClient): PenPalBackend
}
