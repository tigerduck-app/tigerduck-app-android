package org.ntust.app.tigerduck.coursechanges

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.auth.retryingAfterRelogin
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.coursechanges.CourseChangeAnswer as Answer
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The course changes of the courses the class tables show, from the backend, kept on the device so
 * the class table, the alarms, the widgets and the watch read them offline. As the iPhone's
 * `CourseChangeStore`, it is the signed-in account's: the Play build asks with the session, by a
 * POST that lists the courses ([CourseChangeList], `docs/api-v4.md` 28a), and the copy is kept
 * with that list, so a list that changes is asked again ([listChanged]). F-Droid never sends a
 * session on these feeds (plan Q3): it asks for the whole term as before, without one, until the
 * backend refuses that (`feeds_require_session`), and then drops its copy.
 *
 * Nothing is asked before onboarding ends or with no course to ask for, as while signed out. An
 * answer is kept only for the sign-in, the list and the endpoint it was asked for: a request for
 * another drops the one out, a sign-out drops the copy ([forgetAccount]), and the copy is kept
 * with the endpoint it came from. A failure keeps the copy. A copy kept with no account, as 4.1.x
 * kept one for the device, is dropped at the first read.
 */
@Singleton
class CourseChangeStore internal constructor(
    private val prefs: SharedPreferences,
    client: OkHttpClient,
    private val endpoint: () -> String,
    private val onboarded: () -> Boolean,
    /** The list as the stores hold it now ([CourseChangeLists.current]). */
    private val list: suspend () -> CourseChangeList = { CourseChangeList("", emptyList()) },
    /** The session the Play build asks with; null on F-Droid, which sends none. */
    private val session: Session? = null,
    /** Where a request runs, apart from its callers: one that goes away leaves it, and the others their answer. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AccountScoped {
    @Inject constructor(
        @ApplicationContext context: Context,
        baseClient: OkHttpClient,
        appPreferences: AppPreferences,
        lists: CourseChangeLists,
        authTokenManager: AuthTokenManager,
        policies: SyncPolicies,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        // The session guard sends the header only to the backend that issued it.
        baseClient.newBuilder().guardedBy(authTokenManager).build(),
        { resolveAnnouncementEndpoint(appPreferences).url },
        { appPreferences.hasCompletedOnboarding },
        lists::current,
        // The build with TigerSync is the Play build; F-Droid's has none.
        Session(authTokenManager::requireAuthHeader, authTokenManager::signInAgain)
            .takeIf { policies.current.flavorSyncs },
        scope,
    )

    /** A request's [header] for a sign-in, and [relogin], once after the backend refused the session. */
    internal class Session(val header: suspend (SignIn) -> String, val relogin: suspend (SignIn) -> Boolean)

    // Past any HTTP cache, which could answer from a copy the ETag no longer matches; the store
    // keeps its own copy and sends its own If-None-Match. No redirect is followed, as the club
    // client follows none: one to another host would take the POST's course numbers there, and
    // its answer would be kept as the backend's. A 3xx is a failed request, which keeps the copy.
    private val api = BackendServices(
        CourseChangeApi::class.java,
        client.newBuilder().cache(null).followRedirects(false).followSslRedirects(false).build(),
    )

    // Guards the stored copy and the request out: a request is registered, a drop cancels it, and
    // an answer is kept, each whole under it, so none lands between another's steps.
    private val lock = Any()

    /**
     * Held while the list is read and its request made, so the requests go in the order their lists
     * were read: one read before another's, made after it, would drop it, and its own answer, for a
     * list no longer held, would be dropped too, leaving neither kept. Held too while an answer is
     * checked against the list and kept, as iOS does both in one step.
     */
    private val listing = Mutex()

    /** The request out now, for a later one to join or drop. */
    private var asking: Asking? = null

    /** Bumped at each drop; an answer to a request made before the last is not kept. */
    private var requestNumber = 0

    // Lazy, so injecting the store on the app's start costs no disk read.
    private val _changes: MutableStateFlow<CourseChanges> by lazy { MutableStateFlow(loadFromDisk()) }

    /** The stored feed; [CourseChanges.EMPTY] before the first answer, when every screen looks as before. */
    val changes: StateFlow<CourseChanges> get() = _changes.asStateFlow()

    /** The stored feed, for callers with no coroutine to collect [changes] in (alarms, widgets). */
    fun current(): CourseChanges = _changes.value

    /**
     * Runs [action] for each feed after the one held when this starts, until cancelled: the
     * caller has already used the held one, as the watch publish at launch has. A feed equal to
     * the last, as after a 304, runs nothing; conflated, as only the last of a burst matters.
     */
    suspend fun onEachNewFeed(action: suspend () -> Unit) {
        changes.drop(1).conflate().collect { action() }
    }

    /**
     * Asks for the changes of the courses the list holds now, for [signIn]. One out for the same
     * sign-in and list is joined; one for another is dropped. Returns whether the backend answered
     * and its answer was kept, an unchanged one included.
     */
    suspend fun refresh(signIn: SignIn): Boolean {
        if (!onboarded()) return false
        val asked = listing.withLock { asking(signIn, list()) } ?: return false
        return asked.task.await()
    }

    /** Asks again when the list is not the one the stored copy answers: a course or a class table came or went. */
    suspend fun listChanged(signIn: SignIn) {
        if (!onboarded()) return
        val asked = listing.withLock {
            val list = list()
            val stored = synchronized(lock) {
                held()
                prefs.getString(KEY_LIST, null)
            }
            if (list.key == stored) null else asking(signIn, list)
        } ?: return
        asked.task.await()
    }

    /**
     * The request for [list] under [signIn]: the one out, when it is for both, else a new one, which
     * drops it. Null with no course to ask for, as while signed out: the backend has nothing to say.
     * Null too once [signIn] has ended, asked under the lock: a refresh that waited past its sign-out
     * must not drop the next account's request.
     */
    private fun asking(signIn: SignIn, list: CourseChangeList): Asking? {
        if (list.courses.isEmpty()) return null
        return synchronized(lock) {
            if (!signIn.isCurrent) return@synchronized null
            asking?.takeIf { it.signIn === signIn && it.list == list }?.let { return@synchronized it }
            dropRequest()
            val base = endpoint()
            held()
            if (hasCopy() && prefs.getString(KEY_ENDPOINT, null) != base) forget()
            Asking(signIn, list, requestNumber, base).also { asked ->
                asking = asked
                // Dispatched, so it takes the lock once this is done with it.
                asked.task = scope.async { ask(asked) }
            }
        }
    }

    /**
     * Sends [asked] and keeps its answer if it still counts, letting go of it as its outcome settles:
     * one let go later could be joined by a caller for the same list, and answer it with its failure.
     */
    private suspend fun ask(asked: Asking): Boolean = withContext(Dispatchers.IO) {
        try {
            sendAndKeep(asked)
        } finally {
            letGo(asked)
        }
    }

    private suspend fun sendAndKeep(asked: Asking): Boolean {
        val answer = try {
            if (session != null) post(asked, session) else get(asked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotSignedInException) {
            return false
        } catch (e: Exception) {
            // A request dropped for a newer one ends here too, as cancelled, which is no failure.
            val dropped = synchronized(lock) { asked.call?.isCanceled() == true }
            if (!dropped) Log.w(TAG, "course changes refresh failed: ${e.logSummary()}")
            return false
        }
        if (answer == Answer.Failed) return false
        // An answer for a list no longer held, as one gone back to the stored copy's, is not kept;
        // and a list put back meanwhile waits for it to be kept, then finds it is not its own.
        return listing.withLock {
            try {
                if (answer != Answer.Refused && list() != asked.list) return@withLock false
                asked.signIn.ifCurrent {
                    synchronized(lock) { asked.number == requestNumber && endpoint() == asked.base && take(answer, asked) }
                } ?: false
            } finally {
                letGo(asked)
            }
        }
    }

    /** No longer the request a caller joins. */
    private fun letGo(asked: Asking) = synchronized(lock) { if (asking === asked) asking = null }

    /** The Play build's POST of the courses with the session, sent once more after a refused one signs in again. */
    private suspend fun post(asked: Asking, session: Session): Answer {
        val version = synchronized(lock) {
            held()
            prefs.getString(KEY_VERSION, null)?.takeIf {
                it.isNotEmpty() && hasCopy() && prefs.getString(KEY_LIST, null) == asked.list.key
            }
        }
        val body = Answer.body(asked.list, version)
        return retryingAfterRelogin(asked.signIn, session.relogin) { pinned ->
            val call = api.at(asked.base).listed(session.header(pinned), "application/json", body)
            // Asked again once the header is on, with nothing left to suspend on before the request
            // goes: a sign-out meanwhile sends nothing.
            if (!pinned.isCurrent) throw NotSignedInException()
            sending(asked, call)
            call.execute().use(Answer::posted)
        }
    }

    /** F-Droid's GET of the whole term, without a session, with the ETag of a copy of the same kinds. */
    private fun get(asked: Asking): Answer {
        val etag = synchronized(lock) {
            held()
            // Read after the copy, so one this build cannot read is dropped with its ETag rather
            // than kept behind a 304.
            prefs.getString(KEY_ETAG, null)
                ?.takeIf { it.isNotEmpty() && hasCopy() && prefs.getString(KEY_KINDS, null) == KINDS }
        }
        val call = api.at(asked.base).courseChanges(KINDS, "application/json", etag)
        // As the POST: a sign-out since it was asked for sends nothing.
        if (!asked.signIn.isCurrent) throw NotSignedInException()
        sending(asked, call)
        return call.execute().use(Answer::got)
    }

    /** Registers [call] as [asked]'s, cancelled at once when [asked] was dropped meanwhile. */
    private fun sending(asked: Asking, call: Call) = synchronized(lock) {
        asked.call = call
        if (asked.number != requestNumber) call.cancel()
    }

    // Under the lock, with [asked] still the request that counts.
    private fun take(answer: Answer, asked: Asking): Boolean = when (answer) {
        Answer.Same -> {
            if (hasCopy()) prefs.edit().putString(KEY_LIST, asked.list.key).apply()
            true
        }
        is Answer.Feed -> {
            val edit = prefs.edit()
                .putString(KEY_PAYLOAD, answer.body)
                .putString(KEY_ACCOUNT, ACCOUNT)
                .putString(KEY_ENDPOINT, asked.base)
                .putString(KEY_LIST, asked.list.key)
            if (answer.etag == null) {
                edit.remove(KEY_ETAG).remove(KEY_KINDS)
            } else {
                edit.putString(KEY_ETAG, answer.etag).putString(KEY_KINDS, KINDS)
            }
            if (answer.version != null) edit.putString(KEY_VERSION, answer.version) else edit.remove(KEY_VERSION)
            edit.apply()
            _changes.value = answer.read
            true
        }
        Answer.Refused -> {
            forget()
            false
        }
        Answer.Failed -> false
    }

    /**
     * For a move to another backend: drops the stored feed at once and cancels a request still
     * out at the old one, which would keep the next refresh waiting behind it.
     */
    fun endpointMoved() = synchronized(lock) {
        dropRequest()
        forget()
    }

    /** At the school's sign-out: the copy, with its list, version and ETag, and the request out. */
    override fun forgetAccount() = endpointMoved()

    /**
     * Takes [body] in place of the stored copy, as the demo account's feed, which no server sends;
     * null drops the copy. A request still out is cancelled and its answer not kept, and the copy's
     * ETag, list and version go, so the next refresh asks in full.
     */
    fun replaceFeed(body: String?) = synchronized(lock) {
        dropRequest()
        val read = body?.let { runCatching { CourseChanges.decode(it) }.getOrNull() } ?: return@synchronized forget()
        prefs.edit()
            .clear()
            .putString(KEY_PAYLOAD, body)
            .putString(KEY_ACCOUNT, ACCOUNT)
            .putString(KEY_ENDPOINT, endpoint())
            .putString(KEY_KINDS, KINDS)
            .apply()
        _changes.value = read
    }

    // Under the lock: the request out is not kept, and is cancelled.
    private fun dropRequest() {
        requestNumber++
        asking?.call?.cancel()
        asking = null
    }

    /** Reads the copy off the disk, if this process has not yet, so a copy it cannot keep is gone first. */
    private fun held() {
        _changes.value
    }

    private fun hasCopy() = prefs.getString(KEY_PAYLOAD, null) != null

    /** Drops the stored feed and all kept with it. */
    private fun forget() {
        clearFile()
        _changes.value = CourseChanges.EMPTY
    }

    private fun clearFile() {
        prefs.edit().clear().apply()
    }

    private fun loadFromDisk(): CourseChanges {
        val raw = prefs.getString(KEY_PAYLOAD, null) ?: return CourseChanges.EMPTY
        // A copy with no account was a build before 4.2.0's, the device's, whoever signed in; and
        // another endpoint's is not shown. Each is dropped.
        if (prefs.getString(KEY_ACCOUNT, null) != ACCOUNT || prefs.getString(KEY_ENDPOINT, null) != endpoint()) {
            clearFile()
            return CourseChanges.EMPTY
        }
        return runCatching { CourseChanges.decode(raw) }.getOrElse {
            // A feed this build cannot read would stay forever behind its ETag or version: dropped,
            // the next refresh asks for it whole.
            Log.w(TAG, "stored course changes unreadable; discarding: ${it.logSummary()}")
            clearFile()
            CourseChanges.EMPTY
        }
    }

    /** A request: for whom, which list, its [number], to which backend, and its answer. */
    private class Asking(val signIn: SignIn, val list: CourseChangeList, val number: Int, val base: String) {
        lateinit var task: Deferred<Boolean>

        /** Under the lock. */
        var call: Call? = null
    }

    companion object {
        /** The kinds beyond `cancelled`, `room`, `start`, `end` and `note` this build reads. */
        internal const val KINDS = "assessment,online"

        private const val TAG = "CourseChanges"
        private const val PREFS_NAME = "course_changes"
        private const val KEY_PAYLOAD = "payload"

        /** Whose copy it is: always the school account's, which a build before 4.2.0's copy lacks. */
        private const val KEY_ACCOUNT = "account"
        private const val ACCOUNT = "school"
        private const val KEY_ENDPOINT = "endpoint"

        /** The [CourseChangeList.key] of the list the copy answers. */
        private const val KEY_LIST = "list"

        /** The POST's version of the copy, which covers the term, the kinds and the list. */
        private const val KEY_VERSION = "version"

        /** The GET's ETag of the copy, and the kinds it was asked for. */
        private const val KEY_ETAG = "etag"
        private const val KEY_KINDS = "kinds"
    }
}
