package org.ntust.app.tigerduck.coursechanges

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.JvmContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/**
 * Ported from iOS `CourseChangeStoreTests` (the Play build's POST with the session) and its
 * `CourseChangesTests`' store cases (F-Droid's GET, which goes without one, plan Q3).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CourseChangeStoreTest {

    private val prefs = JvmContext().getSharedPreferences("course_changes_test", 0).also { it.edit().clear().commit() }
    private var base = "https://api.example.test/v4"
    private var onboarded = true
    private var list = CourseChangeList.of("1151", listOf("CS3001301", "EE1010002"), listOf(listOf("MA1010001")))
    private val requests = mutableListOf<Request>()
    private val bodies = mutableListOf<String?>()

    /** How often a store has read [list], as each refresh does before it joins or makes its request. */
    private val listReads = AtomicInteger()

    /** One answer of the server: a status, a body and an ETag, held until [gate] opens, if given. */
    private class Reply(val code: Int, val body: String, val etag: String? = null, val gate: CountDownLatch? = null)

    /** The answers for the next requests, in order; past them, [answer]. */
    private val replies = ArrayDeque<Reply>()

    /** When set, the answer to each request by its body, ahead of [replies]. */
    private var respond: ((String?) -> Reply)? = null
    private var answer = Reply(200, FEED, "W/\"1\"")

    /** Run as the server answers, as an endpoint change that comes while a request is out. */
    private var whileAnswering: () -> Unit = {}

    /** The call the server answered last, for a test to see whether it was cancelled. */
    @Volatile private var lastCall: okhttp3.Call? = null

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            // As OkHttp's own steps after this one: a call cancelled before it left never goes out.
            if (chain.call().isCanceled()) throw java.io.IOException("Canceled")
            val reply = synchronized(this) {
                lastCall = chain.call()
                requests += chain.request()
                val sent = chain.request().body?.let { body -> Buffer().also(body::writeTo).readUtf8() }
                bodies += sent
                respond?.invoke(sent) ?: replies.removeFirstOrNull() ?: answer
            }
            whileAnswering()
            // Past any wait of a test's own (waitFor), and never answered unreleased: a held answer
            // that let go by itself would let a test pass or fail on the race it holds off.
            check(reply.gate?.await(60, TimeUnit.SECONDS) != false) { "a held answer was never released" }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(reply.code)
                .message("answer")
                .apply { if (reply.etag != null) header("ETag", reply.etag) }
                .body(reply.body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private val series = SignInSeries()
    private val signIn get() = series.current
    private var header: () -> String = { "Bearer session" }
    private var relogins = 0
    private var relogin = false

    /** Whether a school account is signed in as a store first reads its copy, which keeps a 4.1.x one. */
    private var signedIn = false

    /** The Play build's store, which asks with the session. */
    private fun play() = CourseChangeStore(
        prefs, client, { base }, { onboarded }, { listReads.incrementAndGet(); list },
        CourseChangeStore.Session(header = { header() }, relogin = { relogins++; relogin }),
        signedIn = { signedIn },
    )

    /** F-Droid's, which never sends a session. */
    private fun fdroid() =
        CourseChangeStore(prefs, client, { base }, { onboarded }, { listReads.incrementAndGet(); list }, signedIn = { signedIn })

    private fun posted(rows: String, version: String, unchanged: Boolean = false) =
        """{"term":"1151","version":"$version","unchanged":$unchanged,"changes":[$rows]}"""

    private fun sent(index: Int) = JSONObject(bodies[index]!!)

    private fun storedIds(store: CourseChangeStore) = store.current().changes("CC900", THURSDAY).map { it.id }

    // ---- Play: the POST with the session

    @Test
    fun `a refresh posts the term, the kinds and the listed courses with the session, and keeps the answer`() = runTest {
        answer = Reply(200, posted(ROW_1, "a"))
        val store = play()

        assertTrue(store.refresh(signIn))

        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://api.example.test/v4/calendar/course-changes", request.url.toString())
        assertEquals("Bearer session", request.header("Authorization"))
        val body = sent(0)
        assertEquals("1151", body.getString("term"))
        assertEquals("""["assessment","online"]""", body.getJSONArray("kinds").toString())
        assertEquals("""["CS3001301","EE1010002","MA1010001"]""", body.getJSONArray("courses").toString())
        assertFalse("nothing held, no version", body.has("version"))
        assertEquals(listOf(1), storedIds(store))
        assertEquals("a", prefs.getString("version", null))
        assertEquals(list.key, prefs.getString("list", null))
        assertEquals("a new store reads the copy kept", listOf(1), storedIds(play()))
    }

    @Test
    fun `the version is named only for the term and the list it answers, and an unchanged answer keeps the copy`() = runTest {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        assertTrue(store.refresh(signIn))

        answer = Reply(200, posted("", "a", unchanged = true))
        assertTrue("answered", store.refresh(signIn))
        assertEquals(listOf(1), storedIds(store))

        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        answer = Reply(200, posted("", "b"))
        assertTrue(store.refresh(signIn))
        list = CourseChangeList.of("1152", listOf("EE1010002"), emptyList())
        answer = Reply(200, posted(ROW_2, "c"))
        assertTrue(store.refresh(signIn))

        assertEquals(listOf(null, "a", null, null), bodies.indices.map { sent(it).optString("version").ifEmpty { null } })
        assertEquals(listOf(2), store.current().changes("CC900", THURSDAY).map { it.id })
        assertEquals("c", prefs.getString("version", null))
    }

    @Test
    fun `a stored copy this build cannot read is asked for in full`() = runTest {
        prefs.edit().putString("payload", "not a feed").putString("account", "school").putString("endpoint", base)
            .putString("list", list.key).putString("version", "a").commit()
        answer = Reply(200, posted(ROW_1, "a"))
        val store = play()

        assertTrue(store.refresh(signIn))

        assertFalse(sent(0).has("version"))
        assertEquals(listOf(1), storedIds(store))
    }

    @Test
    fun `nothing is asked without a session, before onboarding ends or with no course to ask for`() = runTest {
        header = { throw NotSignedInException() }
        assertFalse(play().refresh(signIn))

        header = { "Bearer session" }
        onboarded = false
        assertFalse(play().refresh(signIn))

        onboarded = true
        list = CourseChangeList.of("1151", emptyList(), emptyList())
        assertFalse("signed out: no course, and nothing asked", play().refresh(signIn))
        assertFalse(fdroid().refresh(signIn))

        assertTrue(requests.isEmpty())
    }

    @Test
    fun `nothing is asked for a sign-in that ended`() = runTest {
        val ended = series.end()
        assertFalse(play().refresh(ended))
        assertFalse(fdroid().refresh(ended))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a second account starts without the first one's copy or version`() = runTest {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        assertTrue(store.refresh(signIn))

        store.forgetAccount()

        assertEquals(CourseChanges.EMPTY, store.current())
        assertEquals(CourseChanges.EMPTY, play().current())
        answer = Reply(200, posted("", "b"))
        store.refresh(signIn)
        assertFalse(sent(1).has("version"))
    }

    /** 4.1.x's copy: one for the device, of the whole term, whoever was signed in, with no account. */
    private fun oldBuildCopy(endpoint: String = base) {
        prefs.edit().clear().putString("payload", FEED).putString("etag", "W/\"old\"").putString("endpoint", endpoint)
            .putString("kinds", "assessment,online").commit()
    }

    /**
     * Upgraded in the background, nothing asks until the app opens: the widgets, the watch and the
     * Live Update read the copy 4.1.x kept meanwhile, the public feed of the whole term.
     */
    @Test
    fun `a copy kept with no account stays for the account signed in at the first read, until the first answer replaces it`() = runTest {
        oldBuildCopy()
        signedIn = true
        val store = play()

        assertEquals(CourseChanges.decode(FEED), store.current())
        assertEquals("theirs from now on", "school", prefs.getString("account", null))
        assertEquals("a new store reads it too", CourseChanges.decode(FEED), play().current())

        answer = Reply(200, posted(ROW_2, "a"))
        assertTrue(store.refresh(signIn))
        assertFalse("asked in full", sent(0).has("version"))
        assertEquals(listOf(2), storedIds(store))
        assertEquals(list.key, prefs.getString("list", null))
    }

    @Test
    fun `F-Droid keeps a copy with no account while signed in, and asks for the whole term without its ETag`() = runTest {
        oldBuildCopy()
        signedIn = true
        val store = fdroid()
        assertEquals(CourseChanges.decode(FEED), store.current())

        answer = Reply(200, OTHER_FEED, "W/\"2\"")
        assertTrue(store.refresh(signIn))

        assertNull("its ETag is not sent", requests.single().header("If-None-Match"))
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
    }

    @Test
    fun `a copy with no account kept for an account goes at its sign-out, and the next account never sees it`() = runTest {
        oldBuildCopy()
        signedIn = true
        val store = play()
        assertEquals(CourseChanges.decode(FEED), store.current())

        store.forgetAccount()

        assertEquals(CourseChanges.EMPTY, store.current())
        assertEquals("the next account signed in", CourseChanges.EMPTY, play().current())
        assertNull(prefs.getString("payload", null))
    }

    /** Nothing shows signed out, and whoever signs in next may be another student than 4.1.x's. */
    @Test
    fun `a copy kept with no account is dropped at the first read with nobody signed in`() = runTest {
        oldBuildCopy()

        assertEquals(CourseChanges.EMPTY, play().current())
        assertNull(prefs.getString("payload", null))
        assertNull(prefs.getString("etag", null))
        signedIn = true
        assertEquals("a sign-in after it finds nothing", CourseChanges.EMPTY, play().current())

        oldBuildCopy()
        signedIn = false
        assertEquals(CourseChanges.EMPTY, fdroid().current())
        assertNull(prefs.getString("payload", null))
    }

    /** A first read put off past a sign-in this process made would show 4.1.x's copy to a student it never showed it to. */
    @Test
    fun `a copy with no account is dropped when nobody was signed in as the store was built, whoever signs in before the first read`() = runTest {
        oldBuildCopy()
        val store = play()
        signedIn = true

        assertEquals(CourseChanges.EMPTY, store.current())
        assertNull(prefs.getString("payload", null))
    }

    /** Signed in as the app started, then signed out before the first read and before the store forgot the account. */
    @Test
    fun `a copy with no account is dropped when its account signed out before the first read`() = runTest {
        oldBuildCopy()
        signedIn = true
        val store = play()
        signedIn = false

        assertEquals(CourseChanges.EMPTY, store.current())
        assertNull(prefs.getString("payload", null))
    }

    @Test
    fun `another endpoint's copy with no account is dropped, signed in or not`() = runTest {
        oldBuildCopy(endpoint = "https://other.example.test/v4")
        signedIn = true

        assertEquals(CourseChanges.EMPTY, play().current())
        assertNull(prefs.getString("payload", null))
    }

    @Test
    fun `an answer for a list that changed while it was out is dropped, and the new list is asked`() = runBlocking {
        val store = play()
        val old = CountDownLatch(1)
        replies += Reply(200, posted(ROW_1, "a"), gate = old)
        replies += Reply(200, posted(ROW_2, "b"))

        val first = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        waitFor { requests.size == 1 }
        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        assertTrue(store.refresh(signIn))
        old.countDown()

        assertFalse(first.await())
        assertEquals(listOf(2), storedIds(store))
        assertEquals(list.key, prefs.getString("list", null))
    }

    @Test
    fun `an answer for a list that went back to the stored one while it was out is dropped`() = runBlocking {
        val store = play()
        val stored = list
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)
        val other = CountDownLatch(1)
        replies += Reply(200, posted(ROW_2, "b"), gate = other)

        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        val late = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        waitFor { requests.size == 2 }
        list = stored
        store.listChanged(signIn)
        other.countDown()
        late.await()

        assertEquals(2, requests.size)
        assertEquals(listOf(1), storedIds(store))
        assertEquals(stored.key, prefs.getString("list", null))
        assertEquals("a", prefs.getString("version", null))
    }

    /** iOS reads the list and registers its request in one step on the main actor; here a list read before another's must not ask after it. */
    @Test
    fun `a list read before a newer one never drops the newer one's request`() = runBlocking {
        val old = list
        val new = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        var reads = 0
        var headers = 0
        val store = CourseChangeStore(prefs, client, { base }, { onboarded }, {
            if (synchronized(this@CourseChangeStoreTest) { reads++ } == 0) {
                reading.countDown()
                release.await(5, TimeUnit.SECONDS)
                old
            } else {
                new
            }
        }, CourseChangeStore.Session(header = { synchronized(this@CourseChangeStoreTest) { headers++ }; header() }, relogin = { false }))
        // Every answer waits for both requests to be made; the new list's is its own.
        val both = CountDownLatch(1)
        respond = { body ->
            if ("\"EE1010002\"]" in body.orEmpty()) Reply(200, posted(ROW_2, "b"), gate = both) else Reply(200, posted(ROW_1, "a"), gate = both)
        }

        val stale = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        val newer = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        Thread.sleep(200)
        release.countDown()
        // Each made its request, and the newer one's went out; the older one's may have been
        // dropped before it left.
        waitFor { headers == 2 && bodies.any { "\"EE1010002\"]" in it.orEmpty() } }
        both.countDown()
        stale.await()
        newer.await()

        assertEquals(new.key, prefs.getString("list", null))
        assertEquals(listOf(2), storedIds(store))
    }

    /** iOS checks the list and keeps the answer in one step; a list put back between the two is asked again. */
    @Test
    fun `a list put back while an answer for another is being kept is asked again`() = runBlocking {
        val restored = list
        val other = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        var reads = 0
        var pauseAt = -1
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val store = CourseChangeStore(prefs, client, { base }, { onboarded }, {
            val read = synchronized(this@CourseChangeStoreTest) { reads++ }
            val now = list
            if (read == pauseAt) {
                paused.countDown()
                resume.await(5, TimeUnit.SECONDS)
            }
            now
        }, CourseChangeStore.Session(header = { header() }, relogin = { false }))
        replies += Reply(200, posted(ROW_1, "a"))
        replies += Reply(200, posted(ROW_2, "b"))
        replies += Reply(200, posted(ROW_1, "c"))
        store.refresh(signIn)

        // The other list's answer is checked against the list, which is still the other one, and
        // waits there while the list goes back.
        list = other
        pauseAt = reads + 1
        val keeping = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        assertTrue(paused.await(5, TimeUnit.SECONDS))
        list = restored
        val back = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        Thread.sleep(200)
        resume.countDown()
        keeping.await()
        back.await()

        assertEquals(restored.key, prefs.getString("list", null))
        assertEquals(3, requests.size)
    }

    /**
     * Runs the store's requests 300 ms late: a request's own steps after it was made, the clearing of
     * the request out among them, wait while a caller on another thread goes on.
     */
    private val late = object : CoroutineDispatcher() {
        val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            executor.schedule(block, 300, TimeUnit.MILLISECONDS)
        }
    }

    @After
    fun stopLate() = late.executor.shutdownNow().let { }

    @Test
    fun `a request its answer was turned down for is not joined by the list it asked for`() = runBlocking {
        val asked = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        val other = CourseChangeList.of("1151", listOf("MA1010001"), emptyList())
        var reads = 0
        var pauseAt = -1
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val store = CourseChangeStore(prefs, client, { base }, { onboarded }, {
            val read = synchronized(this@CourseChangeStoreTest) { reads++ }
            val now = list
            if (read == pauseAt) {
                paused.countDown()
                resume.await(5, TimeUnit.SECONDS)
            }
            now
        }, CourseChangeStore.Session(header = { header() }, relogin = { false }), CoroutineScope(SupervisorJob() + late))
        val out = CountDownLatch(1)
        replies += Reply(200, posted(ROW_1, "a"))
        replies += Reply(200, posted(ROW_2, "b"), gate = out)
        replies += Reply(200, posted(ROW_2, "c"))
        store.refresh(signIn)

        // The answer for the asked list is checked while the list is another one, and turned down.
        list = asked
        pauseAt = reads + 1
        val turnedDown = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        waitFor { requests.size == 2 }
        list = other
        out.countDown()
        assertTrue(paused.await(5, TimeUnit.SECONDS))
        // Back to the list it asked for, before that request has let go: a new request, not a join.
        list = asked
        val back = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        Thread.sleep(100)
        resume.countDown()
        turnedDown.await()
        back.await()

        assertEquals(3, requests.size)
        assertEquals(asked.key, prefs.getString("list", null))
    }

    @Test
    fun `F-Droid sends nothing for a sign-in that ended before its request left`() = runBlocking {
        val store = CourseChangeStore(prefs, client, { base }, { onboarded }, { list }, null, CoroutineScope(SupervisorJob() + late))

        val asking = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        Thread.sleep(50)
        series.end()

        assertFalse(asking.await())
        assertTrue(requests.isEmpty())
    }

    /** A pen pal's courses, say, dropped from the list while its request waited for the session, are not sent. */
    @Test
    fun `a list gone back to the stored one drops the request out for another before it is sent`() = runBlocking {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)
        val stored = list
        val waiting = CountDownLatch(1)
        val session = CountDownLatch(1)
        header = {
            waiting.countDown()
            session.await(5, TimeUnit.SECONDS)
            "Bearer session"
        }

        list = CourseChangeList.of("1151", listOf("CS3001301", "EE1010002", "MA1010001", "CH1010004"), emptyList())
        val obsolete = CoroutineScope(Dispatchers.IO).async { store.listChanged(signIn) }
        assertTrue(waiting.await(5, TimeUnit.SECONDS))
        list = stored
        store.listChanged(signIn)
        session.countDown()

        obsolete.await()
        assertEquals("only the stored list's request went", 1, requests.size)
        assertEquals(stored.key, prefs.getString("list", null))
    }

    @Test
    fun `a second refresh for the same sign-in and list joins the one already out`() = runBlocking {
        val store = play()
        val gate = CountDownLatch(1)
        replies += Reply(200, posted(ROW_1, "a"), gate = gate)

        val first = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        waitFor { requests.size == 1 }
        val joined = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        // The first answer is held until the second refresh has read the list, past which it
        // joins the request out without suspending. Let go sooner, the first could be done before
        // the second starts, which would then rightly ask again.
        waitFor { listReads.get() == 2 }
        gate.countDown()

        assertTrue(first.await())
        assertTrue(joined.await())
        assertEquals(1, requests.size)
    }

    @Test
    fun `an answer that lands after its sign-in ended is not kept`() = runBlocking {
        val store = play()
        val gate = CountDownLatch(1)
        replies += Reply(200, posted(ROW_1, "a"), gate = gate)

        val asking = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        waitFor { requests.size == 1 }
        series.end()
        gate.countDown()

        assertFalse(asking.await())
        assertEquals(CourseChanges.EMPTY, store.current())
        assertNull(prefs.getString("version", null))
    }

    @Test
    fun `a changed list asks again, and the list the copy answers does not`() = runTest {
        val store = play()
        answer = Reply(200, posted("", "a"))
        store.listChanged(signIn)
        store.listChanged(signIn)
        assertEquals(1, requests.size)

        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        answer = Reply(200, posted("", "b"))
        store.listChanged(signIn)
        assertEquals(2, requests.size)
    }

    /** api-v4 "Auth and refresh", as every client of the session does (PenPalClient). */
    @Test
    fun `a refused session signs in again once and the request goes again`() = runTest {
        replies += Reply(401, """{"error":"invalid_access_token"}""")
        answer = Reply(200, posted(ROW_1, "a"))
        relogin = true
        val store = play()

        assertTrue(store.refresh(signIn))

        assertEquals(1, relogins)
        assertEquals(2, requests.size)
        assertEquals(listOf(1), storedIds(store))
    }

    @Test
    fun `a session refused again keeps the copy`() = runTest {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)

        answer = Reply(401, """{"error":"session_revoked"}""")
        relogin = true
        assertFalse(store.refresh(signIn))
        relogin = false
        assertFalse(store.refresh(signIn))

        assertEquals(listOf(1), storedIds(store))
    }

    // ---- F-Droid: the plain GET, until it is refused

    @Test
    fun `F-Droid asks with the plain GET and no session, and a 401 drops the copy`() = runTest {
        val store = fdroid()
        assertTrue(store.refresh(signIn))
        val request = requests.single()
        assertEquals("GET", request.method)
        assertNull(request.header("Authorization"))
        assertEquals("https://api.example.test/v4/calendar/course-changes?kinds=assessment,online", request.url.toString())
        assertEquals(CourseChanges.decode(FEED), store.current())

        answer = Reply(401, """{"error":"missing_bearer_token"}""")
        assertFalse(store.refresh(signIn))

        assertEquals(CourseChanges.EMPTY, store.current())
        assertEquals("nothing kept on the device", CourseChanges.EMPTY, fdroid().current())
        answer = Reply(200, FEED, "W/\"1\"")
        store.refresh(signIn)
        assertNull("asked whole again", requests.last().header("If-None-Match"))
    }

    @Test
    fun `the store sends its ETag, keeps its copy on a 304 or a 404 and replaces it on a 200`() = runTest {
        val store = fdroid()
        assertTrue(store.refresh(signIn))
        assertNull("nothing stored, nothing to match", requests.last().header("If-None-Match"))
        val first = store.current()
        assertEquals(CourseChanges.decode(FEED), first)

        answer = Reply(304, "")
        assertTrue(store.refresh(signIn))
        assertEquals("W/\"1\"", requests.last().header("If-None-Match"))
        assertEquals(first, store.current())

        answer = Reply(404, """{"detail":"no current term"}""")
        assertFalse(store.refresh(signIn))
        assertEquals(first, store.current())

        answer = Reply(200, OTHER_FEED, "W/\"2\"")
        assertTrue(store.refresh(signIn))
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
        assertEquals("a new store reads the copy kept", CourseChanges.decode(OTHER_FEED), fdroid().current())
        fdroid().refresh(signIn)
        assertEquals("W/\"2\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `F-Droid asks again when the list changes, and the copy answers the new list after a 304`() = runTest {
        val store = fdroid()
        store.listChanged(signIn)
        store.listChanged(signIn)
        assertEquals(1, requests.size)

        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        answer = Reply(304, "")
        store.listChanged(signIn)
        store.listChanged(signIn)
        assertEquals(2, requests.size)
        assertEquals(list.key, prefs.getString("list", null))
    }

    /** openspec `course-change-assessments`, "First launch after the update" (ADR 0031). */
    @Test
    fun `a copy asked for without the kinds shows until the new kinds replace it, and its ETag is not sent`() = runTest {
        prefs.edit().putString("payload", NOTE_FEED).putString("etag", "W/\"old\"").putString("endpoint", base).putString("account", "school").commit()
        val store = fdroid()
        assertEquals("the notes still show", CourseChanges.decode(NOTE_FEED), store.current())

        answer = Reply(304, "")
        assertTrue(store.refresh(signIn))
        assertNull("a copy of other kinds is never revalidated", requests.last().header("If-None-Match"))

        answer = Reply(200, KINDS_FEED, "W/\"kinds\"")
        assertTrue(store.refresh(signIn))
        assertEquals(CourseChanges.decode(KINDS_FEED), store.current())
        fdroid().refresh(signIn)
        assertEquals("the new copy is revalidated", "W/\"kinds\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a feed that cannot be read keeps the copy before it`() = runTest {
        val store = fdroid()
        store.refresh(signIn)
        answer = Reply(200, "[]", "W/\"3\"")
        assertFalse(store.refresh(signIn))
        assertEquals(CourseChanges.decode(FEED), store.current())
        store.refresh(signIn)
        assertEquals("the copy's ETag stays", "W/\"1\"", requests.last().header("If-None-Match"))
    }

    @Test
    fun `a stored feed this build cannot read is fetched again`() = runTest {
        fdroid().refresh(signIn)
        prefs.edit().putString("payload", "{not json").commit()
        val store = fdroid()
        assertEquals(CourseChanges.EMPTY, store.current())
        answer = Reply(304, "")
        store.refresh(signIn)
        assertNull(requests.last().header("If-None-Match"))
    }

    @Test
    fun `another endpoint's copy is not shown, and is fetched again whole`() = runTest {
        fdroid().refresh(signIn)
        base = "https://other.example.test/v4"
        val store = fdroid()
        assertEquals(CourseChanges.EMPTY, store.current())
        answer = Reply(200, OTHER_FEED, "W/\"9\"")
        store.refresh(signIn)
        assertNull(requests.last().header("If-None-Match"))
        assertEquals("https://other.example.test/v4/calendar/course-changes?kinds=assessment,online", requests.last().url.toString())
        assertEquals(CourseChanges.decode(OTHER_FEED), store.current())
    }

    @Test
    fun `a running store drops its copy when the endpoint moves, before the new one answers`() = runTest {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)
        base = "https://other.example.test/v4"
        answer = Reply(500, "")
        store.refresh(signIn)
        assertEquals(CourseChanges.EMPTY, store.current())
        assertFalse("no version of the old backend's", sent(1).has("version"))
    }

    @Test
    fun `a move drops the copy at once and cancels the request still out at the old backend`() = runBlocking {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)
        val stalled = CountDownLatch(1)
        replies += Reply(200, posted(ROW_2, "b"), gate = stalled)
        val out = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        waitFor { requests.size == 2 }
        val call = lastCall!!

        base = "https://other.example.test/v4"
        store.endpointMoved()
        assertEquals("dropped before the old request ends", CourseChanges.EMPTY, store.current())
        assertTrue("the old request is cancelled", call.isCanceled())

        stalled.countDown()
        out.await()
        assertEquals(CourseChanges.EMPTY, store.current())
        answer = Reply(200, posted(ROW_2, "c"))
        store.refresh(signIn)
        assertEquals(listOf(2), storedIds(store))
    }

    @Test
    fun `a feed no server sent replaces the copy, a request out keeps nothing, and the next asks in full`() = runBlocking {
        val store = play()
        answer = Reply(200, posted(ROW_1, "a"))
        store.refresh(signIn)
        val stalled = CountDownLatch(1)
        replies += Reply(200, posted(ROW_2, "b"), gate = stalled)
        list = CourseChangeList.of("1151", listOf("EE1010002"), emptyList())
        val out = CoroutineScope(Dispatchers.IO).async { store.refresh(signIn) }
        waitFor { requests.size == 2 }

        store.replaceFeed(NOTE_FEED)
        assertEquals(CourseChanges.decode(NOTE_FEED), store.current())
        stalled.countDown()
        out.await()
        assertEquals("the answer to the request out is not kept", CourseChanges.decode(NOTE_FEED), store.current())
        assertEquals("kept on the device", CourseChanges.decode(NOTE_FEED), play().current())

        answer = Reply(500, "")
        store.refresh(signIn)
        assertFalse("no version of the copy before it", sent(2).has("version"))
        assertEquals("a failed refresh keeps it", CourseChanges.decode(NOTE_FEED), store.current())
    }

    @Test
    fun `replacing the feed with none drops it`() = runTest {
        val store = fdroid()
        store.replaceFeed(NOTE_FEED)
        store.replaceFeed(null)
        assertEquals(CourseChanges.EMPTY, store.current())
        assertEquals(CourseChanges.EMPTY, fdroid().current())
        store.refresh(signIn)
        assertNull(requests.last().header("If-None-Match"))
        assertEquals("the next refresh asks for the whole term", CourseChanges.decode(FEED), store.current())
    }

    @Test
    fun `an answer from an endpoint that moved while it was out is dropped`() = runTest {
        val store = fdroid()
        whileAnswering = { base = "https://other.example.test/v4" }
        assertFalse(store.refresh(signIn))
        assertEquals(CourseChanges.EMPTY, store.current())
        whileAnswering = {}
        store.refresh(signIn)
        assertNull("nothing was kept from the old endpoint", requests.last().header("If-None-Match"))
    }

    /** What publishes to the watch again on a new feed (TigerDuckApp); the launch publish sends the held one. */
    @Test
    fun `a new feed publishes to the watch again, the held copy, a 304 and the same feed do not`() = runTest {
        val store = fdroid()
        var publishes = 0
        backgroundScope.launch { store.onEachNewFeed { publishes++ } }
        runCurrent()
        assertEquals("the copy held at launch", 0, publishes)

        store.refresh(signIn)
        runCurrent()
        assertEquals(1, publishes)

        answer = Reply(304, "")
        store.refresh(signIn)
        runCurrent()
        answer = Reply(200, FEED, "W/\"3\"")
        store.refresh(signIn)
        runCurrent()
        assertEquals("a 304, and the same feed under another ETag", 1, publishes)

        answer = Reply(200, OTHER_FEED, "W/\"2\"")
        store.refresh(signIn)
        runCurrent()
        assertEquals(2, publishes)
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!synchronized(this) { condition() }) {
            check(System.nanoTime() < until) { "timed out" }
            Thread.sleep(5)
        }
    }

    private companion object {
        val THURSDAY: java.time.LocalDate = java.time.LocalDate.of(2026, 11, 5)
        const val ROW_1 = """{"id":1,"course_no":"CC900","kind":"cancelled","periods":null,"class_days":["2026-11-05"],"updated_at":"2026-10-30T00:00:00Z"}"""
        const val ROW_2 = """{"id":2,"course_no":"CC900","kind":"cancelled","periods":null,"class_days":["2026-11-05"],"updated_at":"2026-10-31T00:00:00Z"}"""
        val FEED = """
            {"term":"1151","changes":[
              {"id":1,"course_no":"CC900","kind":"cancelled","periods":null,"class_days":["2026-11-05"],
               "updated_at":"2026-10-30T00:00:00Z"}]}
        """.trimIndent()
        val NOTE_FEED = """
            {"term":"1151","changes":[
              {"id":14,"course_no":"CC900","kind":"note","note_zh":"期中考","note_en":"Midterm exam","periods":null,
               "class_days":["2026-11-05"],"updated_at":"2026-10-30T00:00:00Z"}]}
        """.trimIndent()
        val KINDS_FEED = """
            {"term":"1151","changes":[
              {"id":14,"course_no":"CC900","kind":"assessment","note_zh":"期中考","note_en":"Midterm exam","periods":null,
               "class_days":["2026-11-05"],"updated_at":"2026-11-21T00:00:00Z"}]}
        """.trimIndent()
        val OTHER_FEED = """
            {"term":"1151","changes":[
              {"id":2,"course_no":"CC900","kind":"room","room":"T4-502","periods":["3"],"class_days":["2026-11-12"],
               "updated_at":"2026-10-31T00:00:00Z"}]}
        """.trimIndent()
    }
}
