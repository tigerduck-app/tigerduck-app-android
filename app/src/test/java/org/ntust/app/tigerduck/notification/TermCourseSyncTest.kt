package org.ntust.app.tigerduck.notification

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.CourseUploader
import org.ntust.app.tigerduck.data.PendingCourseAdds
import org.ntust.app.tigerduck.data.PendingCourseOverrides
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.CreditSummary
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.CourseSelectionLists
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.RosterRequestLog
import org.ntust.app.tigerduck.push.WriteAnswer
import org.ntust.app.tigerduck.push.parseFullSync
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.sync.reconcile.uploadOwedWithdrawn
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermReset
import org.ntust.app.tigerduck.ui.screen.home.CourseMembership
import org.ntust.app.tigerduck.ui.screen.home.CourseSyncReconciler
import org.ntust.app.tigerduck.ui.screen.home.commitReconciledTerm
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The background's fetch of a term, the worker's and a roster request's, against a backend that
 * reads `roster_terms` (3.10.1, tigerduck-app-android#595): course selection's answer goes up as
 * the term's roster, and a roster the backend asks for goes again even unchanged, past the upload
 * ledger, while one course selection does not answer sends nothing. As the iPhone's
 * `CourseRefreshUploadTests.requestedRosterResendsOnlyARoster` and
 * `UnchangedUploadTests.requestedRosterGoesAgainUnchanged` (tigerduck-app#914). Made-up course
 * numbers and account.
 */
class TermCourseSyncTest {

    private val context = JvmContext()
    private val backend = ScriptedBackend(under = "/v4")
    private lateinit var cache: DataCache
    private lateinit var api: PushApiClient
    private lateinit var tokens: V3TokenStore
    private lateinit var auth: AuthTokenManager
    private lateinit var prefs: AppPreferences

    /** What course selection answers, or null for a fetch that fails. */
    private var answer: List<String>? = listOf(CS1, CS2)
    /** What it lists as withdrawn from, beside [answer]. */
    private var withdrawn = emptySet<String>()
    private val selectionAsks = mutableListOf<Boolean>()
    private var selectionTerm = TERM
    private var now = 1_800_000_000_000L
    private var uploadFailures = 0

    private val sources = object : TermCourseSync.Sources {
        override fun servesSelection(semester: String) = semester == selectionTerm

        override suspend fun selection(studentId: String, password: String, semester: String, fresh: Boolean): ListedCourses {
            selectionAsks += fresh
            return ListedCourses(answer ?: error("course selection is down"), withdrawn)
        }

        override suspend fun moodle(): List<MoodleEnrolledCourse> = emptyList()

        override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course =
            Course.fromSchedule(courseNo, courseNo, classroom = "IB-202", schedule = mapOf(2 to listOf("5")), moodleIdNumber = "$semester$courseNo")
    }

    private lateinit var sync: TermCourseSync

    private val signIn get() = auth.session.signIns.current

    // Only its locks are used here: no add waits.
    private val adds by lazy { PendingCourseAdds(cache, CourseUploader { _, _, _, _, _ -> null }) }

    @Before
    fun setUp() {
        prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
        // Never the real backend, even past the scripted one.
        assumeTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        // TigerSync is off for good on F-Droid, where no upload goes out at all.
        assumeTrue(prefs.cloudSyncEnabled)
        tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-term-course-sync-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        auth = AuthTokenManager(tokens, backend.client, prefs, "device-1")
        cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))
        api = PushApiClient(backend.client, prefs, auth, dataCache = cache)
        sync = termSync(sources)
    }

    /** The app's wiring of [TermCourseSync] but its [sources]: the upload, as the app's, pinned to the sign-in. */
    private fun termSync(
        sources: TermCourseSync.Sources,
        uploader: TermCourseSync.Uploader = TermCourseSync.Uploader { courses, semester, resend, rosterTerms, signIn ->
            api.uploadCourses(courses, semester, signIn, resend = resend, rosterTerms = rosterTerms)
        },
        uploading: suspend (suspend () -> Unit) -> Unit = { block -> adds.uploading(block) },
    ) = TermCourseSync(
        cache, sources,
        uploader = uploader,
        waitingAdds = { emptySet() },
        uploading = uploading,
        courseLocale = { "zh" },
        uploadFailed = { uploadFailures++ },
        clock = { now },
    )

    /** Each upload's courses and `roster_terms`, in order. */
    private fun uploads() = backend.received(UPLOAD).map { request ->
        val body = JSONObject(request.body)
        val courses = body.getJSONArray("courses")
        val terms = body.optJSONArray("roster_terms")
        List(courses.length()) { courses.getJSONObject(it).getString("course_no") } to
            terms?.let { List(it.length()) { i -> it.getString(i) } }
    }

    @Test
    fun `course selection's answer goes up as the term's roster, and an unchanged one only once`() = runTest {
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(listOf(listOf(CS1, CS2) to listOf(TERM)), uploads())
        assertEquals(listOf(CS1, CS2), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(false, false), selectionAsks)
    }

    @Test
    fun `a roster the backend asks for is fetched afresh and goes again unchanged, roster_terms and all`() = runTest {
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        sync.sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn)

        assertEquals(listOf(listOf(CS1, CS2) to listOf(TERM), listOf(CS1, CS2) to listOf(TERM)), uploads())
        assertEquals(listOf(false, true), selectionAsks)
    }

    /**
     * The transcript on disk lists the term, which a fetch course selection does not answer adds
     * to the term and uploads, as no roster. A roster request is no reason for that upload.
     */
    @Test
    fun `a roster request course selection does not answer sends nothing`() = runTest {
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1)), TERM, testSignIn())
        cache.saveScoreReport(transcriptListing(CS2), STUDENT, testSignIn())
        for (failed in listOf(null, emptyList<String>())) {
            answer = failed
            sync.sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn)
        }
        // A term course selection does not serve is not even asked.
        selectionTerm = OTHER_TERM
        answer = listOf(CS1)
        sync.sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn)

        assertEquals(emptyList<Any>(), uploads())
        assertEquals(listOf(true, true), selectionAsks)
        assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })
    }

    @Test
    fun `a term course selection does not answer goes up as no roster`() = runTest {
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1)), TERM, testSignIn())
        cache.saveScoreReport(transcriptListing(CS2), STUDENT, testSignIn())
        // Not served: the term only gains the transcript's class.
        selectionTerm = OTHER_TERM
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals(listOf(listOf(CS2, CS1) to null), uploads())
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1)), TERM, testSignIn())

        // Served, but one course's lookup has nothing to stand in for it: no roster may drop it.
        selectionTerm = TERM
        answer = listOf(CS1, CS2)
        val failing = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? =
                if (courseNo == CS2) kept else sources.lookUp(semester, courseNo, moodle, kept)
        }
        termSync(failing).sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn)

        assertEquals(listOf(CS1) to null, uploads().last())
    }

    @Test
    fun `each roster request goes to the school once per request, and again an hour on`() = runTest {
        val requests = listOf(TERM, TERM)

        val asked = listOf(
            sync.answerRosterRequests(requests, STUDENT, PASSWORD, signIn),
            sync.answerRosterRequests(requests, STUDENT, PASSWORD, signIn),
            sync.answerRosterRequests(requests, STUDENT, PASSWORD, signIn).also { now += RosterRequestLog.RETRY_INTERVAL_MS },
            sync.answerRosterRequests(requests, STUDENT, PASSWORD, signIn),
            sync.answerRosterRequests(emptyList(), STUDENT, PASSWORD, signIn),
        )

        assertEquals(listOf(true, false, false, true, false), asked)

        assertEquals(listOf(true, true), selectionAsks)
        assertEquals(2, uploads().size)
    }

    /**
     * Home answers a roster request on the application scope, so the account can sign out while
     * the school is asked, and another sign in. The answer is the first account's: none of it
     * goes up, and nothing goes with the next account's token, whose roster it would take.
     */
    @Test
    fun `a sign-out and another sign-in during the lookups upload nothing`() = runTest {
        var switched = false
        val switching = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                if (!switched) {
                    switched = true
                    auth.logout()
                    tokens.save("access-b", "refresh-b", Long.MAX_VALUE)
                }
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }
        termSync(switching).sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn)

        assertTrue(switched)
        assertEquals(emptyList<Any>(), uploads())
        assertEquals(emptyList<String?>(), backend.received(UPLOAD).map { it.authorization })
    }

    /**
     * The background worker checks the account after each phase by student ID, which a sign-in as the
     * same student passes. What keeps the old run's rows out of the new session is the pin of its
     * writes to the sign-in and the cache's generation, so that is what is driven here: the fetch
     * is held at its lookups, the account signs out (wiping the cache, which the test does by
     * calling clearAllUserData by hand, as the app's sign-out does) and signs in as the same
     * student, who saves a course, and the old run then finishes. The term is one course selection
     * does not serve, so the run's rows come from the transcript read before the lookups, and
     * nothing but the sign-in check in the commit keeps them out: the wipe also takes the
     * selection answers, which would stop a served term's commit by another road.
     */
    @Test
    fun `a sign-out and sign-in as the same student during a background sync writes nothing from the old run`() = runTest {
        cache.saveScoreReport(transcriptListing(CS2), STUDENT, testSignIn())
        selectionTerm = OTHER_TERM
        var switched = false
        val switching = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                if (!switched) {
                    switched = true
                    auth.logout()
                    cache.clearAllUserData()
                    tokens.save("access-b", "refresh-b", Long.MAX_VALUE)
                    cache.saveCourses(listOf(Course(courseNo = HAND, courseName = HAND)), TERM, testSignIn())
                }
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }
        termSync(switching).sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertTrue(switched)
        assertEquals(listOf(HAND), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(emptyList<Any>(), uploads())
    }

    /** Runs a term's sync with its upload held until the same student has signed out and back in. */
    private suspend fun uploadAcrossSameStudentSignIn(answer: Int) = coroutineScope {
        val held = backend.hold(UPLOAD)
        val run = async(Dispatchers.Default) { sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn) }
        held.arrived.await()
        auth.logout()
        cache.clearAllUserData()
        auth.session.open()
        tokens.save("access-b", "refresh-b", Long.MAX_VALUE)
        held.release(answer)
        run.await()
    }

    /** What the upload's answer stamps is the old run's: none of it dates the new session's list. */
    @Test
    fun `the old run's stamps land nowhere`() = runTest {
        uploadAcrossSameStudentSignIn(answer = 200)

        assertEquals(1, uploads().size)
        assertNull(prefs.coursesUploadFingerprint(TERM))
        assertNull(prefs.coursesUploadRoster(TERM))
    }

    /** Not the new session's sync state: its own sync has not failed. */
    @Test
    fun `an old run's refused upload marks nothing as failed`() = runTest {
        uploadAcrossSameStudentSignIn(answer = 500)

        assertEquals(0, uploadFailures)
    }

    /**
     * The worker passes the sign-in it began under. One that has moved on before the fetch starts,
     * the catalog refresh before it having waited across a sign-out and sign-in, would otherwise
     * adopt the new sign-in and write its rows.
     */
    @Test
    fun `a sync begun under an old sign-in fetches and writes nothing`() = runTest {
        val old = signIn
        auth.logout()
        tokens.save("access-b", "refresh-b", Long.MAX_VALUE)

        assertTrue(sync.sync(STUDENT, PASSWORD, TERM, signIn = old))

        assertEquals(emptyList<Boolean>(), selectionAsks)
        assertEquals(emptyList<String>(), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(emptyList<Any>(), uploads())
    }

    /** A full sync's roster requests, answered once its account has signed out and another signed in. */
    @Test
    fun `roster requests of a sign-in that has ended ask nothing and upload nothing`() = runTest {
        val requestedIn = signIn
        auth.logout()
        tokens.save("access-b", "refresh-b", Long.MAX_VALUE)

        assertFalse(sync.answerRosterRequests(listOf(TERM), STUDENT, PASSWORD, signIn = requestedIn))

        assertEquals(emptyList<Boolean>(), selectionAsks)
        assertEquals(emptyList<Any>(), uploads())
    }

    /**
     * This phone's roster listed a course another device's roster has since dropped on the
     * server, as a full sync here found. The same answer again is no unchanged list: the backend
     * keeps the course dropped, and its reminders off, until a roster lists it again. A drop of
     * a course the roster did not list leaves the ledger as it is.
     */
    @Test
    fun `a roster listing a course the server dropped since goes again unchanged`() = runTest {
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        api.serverDropped(TERM, setOf(CS3))
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals(1, uploads().size)

        api.serverDropped(TERM, setOf(CS2))
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(List(2) { listOf(CS1, CS2) to listOf(TERM) }, uploads())
    }

    /**
     * A roster request reads [CS1, CS2] off course selection and waits on CS2's lookup while a
     * newer fetch reads [CS1], drops CS2 and uploads that roster. The older answer is no longer
     * the term's: committed and sent as its roster, it would enroll CS2 on the backend again.
     */
    @Test
    fun `a roster read before a newer course selection answer commits and uploads nothing`() = runTest {
        cache.saveCourses(listOf(CS1, CS2).map { Course(courseNo = it, courseName = it) }, TERM, testSignIn())
        val waiting = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        val holding = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                if (courseNo == CS2 && waiting.complete(Unit)) goOn.await()
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }
        val sync = termSync(holding)

        val older = async { sync.sync(STUDENT, PASSWORD, TERM, rosterRequested = true, signIn = signIn) }
        waiting.await()
        answer = listOf(CS1)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        goOn.complete(Unit)
        older.await()

        assertEquals(listOf(listOf(CS1) to listOf(TERM)), uploads())
        assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })
    }

    /**
     * A newer fetch's answer, [CS1, CS2], reached the lock first, and this sync's older [CS1]
     * comes to it after: DataCache refuses it. The sync stops there, as no fetch to retry: its
     * roster, committed and sent, would drop CS2 here and take it off the backend.
     */
    @Test
    fun `a roster refused for an answer kept newer commits and uploads nothing`() = runTest {
        cache.saveCourses(listOf(CS1, CS2).map { Course(courseNo = it, courseName = it) }, TERM, testSignIn())
        cache.recordSelectionRoster(TERM, listOf(CS1, CS2), testSignIn(), answeredAt = System.currentTimeMillis() + 3_600_000L)
        answer = listOf(CS1)

        assertTrue(sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn))

        assertEquals(listOf(CS1, CS2), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(emptyList<Any>(), uploads())
    }

    /**
     * A term reset on the class table takes the term off the backend and then this phone's copy
     * of it, a course added here by hand included, while the fetch's lookups run. The fetch
     * commits and uploads after it, onto the term as the reset left it: the list it began from
     * would put the hand-added course back on the backend, past the reset.
     */
    @Test
    fun `a reset during the fetch leaves its hand-added course gone`() = runTest {
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1), Course(courseNo = HAND, courseName = HAND, isManual = true)), TERM, testSignIn())
        answer = listOf(CS1)
        // The backend's requests in order: "DELETE" for the reset, else an upload's course numbers.
        val sent = mutableListOf<Any>()
        val resetHolds = CompletableDeferred<Unit>()
        // The fetch waits for the commit lock, or else has its upload ready: the reset goes on then.
        val fetchReady = CompletableDeferred<Unit>()
        var reset: Job? = null
        val resetting = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                if (reset == null) {
                    reset = launch {
                        adds.removing {
                            resetHolds.complete(Unit)
                            fetchReady.await()
                            ClassTableTermReset(cache).run(TERM, testSignIn()) { sent.add("DELETE") }
                        }
                    }
                    resetHolds.await()
                }
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }
        val sync = termSync(
            resetting,
            uploader = { courses, _, _, _, _ ->
                fetchReady.complete(Unit)
                reset?.join()
                sent.add(courses.map { it.courseNo })
            },
            uploading = { block ->
                fetchReady.complete(Unit)
                adds.uploading(block)
            },
        )

        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(listOf("DELETE", listOf(CS1)), sent)
        assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })
    }

    /**
     * A term course selection does not serve only gains from the transcript on disk, and its
     * fetch draws the transcript's class and the cached course. While the lookups ran, a full
     * sync found one dropped on the server, and the drop list here names the other: neither is
     * saved or uploaded, the term's own copy included, and the course added here stays. As the
     * iPhone's `savedCoursesSkipServerDrops` (tigerduck-app#918).
     */
    @Test
    fun `a term only gaining whose every drawn course was dropped during its lookups saves and uploads none of them`() = runTest {
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1), Course(courseNo = HAND, courseName = HAND, isManual = true)), TERM, testSignIn())
        cache.saveScoreReport(transcriptListing(CS2), STUDENT, testSignIn())
        selectionTerm = OTHER_TERM
        var dropped = false
        val dropping = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                if (!dropped) {
                    dropped = true
                    cache.recordServerDrops(TERM, mapOf(CS1 to null), testSignIn())
                    cache.saveSelectionDroppedNos(mapOf(TERM to listOf(CS2)), testSignIn())
                }
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }

        termSync(dropping).sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertTrue(dropped)
        assertEquals(listOf(HAND), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(listOf(HAND) to null), uploads())
    }

    /**
     * Course selection's list split on 2026-12-21 (CourseSelectionLists): a build before it read
     * D01, which now lists the term in session, for the term selection is open for, and filed the
     * one term's courses under the other, here and on the backend. A refresh of the open term now
     * reads D03, whose link D01's menu names with that term: the term is D03's courses, the ones
     * filed under it before are dropped here, so the backend's copies are not merged back, and
     * only D03's go up, as the term's roster, which takes the others off the backend.
     */
    @Test
    fun `a refresh of the term D03 lists replaces the courses D01 filed under it and sends only D03's`() = runTest {
        selectionTerm = OTHER_TERM
        // What a build before the fix left: D01's courses kept as the open term's answer, and saved under it.
        cache.recordSelectionRoster(OTHER_TERM, listOf(CS1, CS2), testSignIn())
        cache.saveCourses(listOf(CS1, CS2).map { Course(courseNo = it, courseName = it, moodleIdNumber = "$OTHER_TERM$it") }, OTHER_TERM, testSignIn())

        termSync(split(d01 = listPage(OTHER_TERM, CS1, CS2), d03 = listPage(OTHER_TERM, CS3))).sync(STUDENT, PASSWORD, OTHER_TERM, signIn = signIn)

        assertEquals(listOf(CS3), cache.loadCourses(OTHER_TERM).map { it.courseNo })
        assertEquals(listOf(listOf(CS3) to listOf(OTHER_TERM)), uploads())
        assertEquals(setOf(CS1, CS2), cache.loadSelectionDroppedNos()[OTHER_TERM].orEmpty().toSet())
        assertEquals(listOf(CourseSelectionLists.CURRENT_LIST_URL, CourseSelectionLists.NEXT_LIST_URL), listsAsked)
    }

    /**
     * A term neither list holds (D03 lists another term) is an empty answer, as iOS's `([], false)`:
     * no failure to retry, no answer kept, and the term's courses stay as they are, nothing sent,
     * the roster the backend asks for neither.
     */
    @Test
    fun `a term neither list holds keeps its courses, sends nothing and is no failure`() = runTest {
        selectionTerm = OTHER_TERM
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1)), OTHER_TERM, testSignIn())
        val neither = split(d01 = listPage("1162", CS2), d03 = listPage("1162", CS3))

        assertTrue(termSync(neither).sync(STUDENT, PASSWORD, OTHER_TERM, signIn = signIn))
        assertTrue(termSync(neither).sync(STUDENT, PASSWORD, OTHER_TERM, rosterRequested = true, signIn = signIn))

        assertEquals(listOf(CS1), cache.loadCourses(OTHER_TERM).map { it.courseNo })
        assertEquals(emptyList<Any>(), uploads())
        assertNull(cache.selectionAnswerIn(OTHER_TERM))
        assertEquals(0, uploadFailures)
        assertEquals(listOf(CourseSelectionLists.CURRENT_LIST_URL, CourseSelectionLists.CURRENT_LIST_URL), listsAsked)
    }

    /**
     * A menu that links D03 but gives it no term to read is no answer, as on iOS: not D01's
     * courses, which may be either term's. The fetch fails, to be retried, and nothing changes.
     */
    @Test
    fun `a D03 link with no term to read is a failure that reads neither list and changes nothing`() = runTest {
        selectionTerm = OTHER_TERM
        cache.saveCourses(listOf(Course(courseNo = CS1, courseName = CS1)), OTHER_TERM, testSignIn())
        val unreadable = split(d01 = listPage("", CS2), d03 = listPage("", CS3))

        assertFalse(termSync(unreadable).sync(STUDENT, PASSWORD, OTHER_TERM, signIn = signIn))

        assertEquals(listOf(CS1), cache.loadCourses(OTHER_TERM).map { it.courseNo })
        assertEquals(emptyList<Any>(), uploads())
        assertNull(cache.selectionAnswerIn(OTHER_TERM))
        assertEquals(listOf(CourseSelectionLists.CURRENT_LIST_URL), listsAsked)
    }

    /**
     * The backend's cleanup (tigerduck-backend#399) replaces each wrong copy with a hide tombstone,
     * `user_added` and `deleted_by_reset` false and no device, which a v4 snapshot sends as
     * `kind: "hide"`. A pull hides the course here and takes it off the term, and it stays hidden
     * though course selection's answer goes on listing it: no fetch shows it, and no upload, the
     * roster included, sends it. As iOS.
     */
    @Test
    fun `a course the backend hid stays hidden and goes in no upload though course selection lists it`() = runTest {
        selectionTerm = OTHER_TERM
        cache.saveCourses(listOf(CS1, CS2).map { Course(courseNo = it, courseName = it, moodleIdNumber = "$OTHER_TERM$it") }, OTHER_TERM, testSignIn())

        pullHiding(CS1)
        assertEquals(listOf(CS2), cache.loadCourses(OTHER_TERM).map { it.courseNo })

        val listingIt = split(d01 = listPage(OTHER_TERM, CS2), d03 = listPage(OTHER_TERM, CS1, CS3))
        termSync(listingIt).sync(STUDENT, PASSWORD, OTHER_TERM, signIn = signIn)
        termSync(listingIt).sync(STUDENT, PASSWORD, OTHER_TERM, rosterRequested = true, signIn = signIn)

        assertEquals(listOf(CS3), cache.loadCourses(OTHER_TERM).map { it.courseNo })
        assertEquals(listOf(listOf(CS3) to listOf(OTHER_TERM), listOf(CS3) to listOf(OTHER_TERM)), uploads())
        assertTrue(CS1 in CourseTombstoneKeys.hiddenIn(OTHER_TERM, cache.loadDeletedCourseNos()))
    }

    /** Still on the list with its note: the roster goes up without it, which drops it elsewhere. */
    @Test
    fun `a course the list says was withdrawn from leaves the term and the roster`() = runTest {
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        answer = listOf(CS1)
        withdrawn = setOf(CS2)

        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(listOf(CS1) to listOf(TERM)), uploads())
        assertEquals(mapOf(TERM to listOf(CS2)), cache.loadSelectionDroppedNos())
    }

    /**
     * The backend hears of a withdrawal only once the user shows them, and of none, said so, until then:
     * a roster without the field reads as an older app's, whose list takes no mark back.
     */
    @Test
    fun `an upload says what was withdrawn from only while the class table shows it`() = runTest {
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        answer = listOf(CS1)
        withdrawn = setOf(CS2)
        fun said() = backend.received(UPLOAD).map { request ->
            JSONObject(request.body).optJSONArray("withdrawn_courses")?.let { list -> List(list.length()) { list.getJSONObject(it).getString("course_no") } }
        }

        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals(listOf(emptyList<String>()), said())

        prefs.showWithdrawnCourses.value = true
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals("once, and never among the term's courses", listOf(emptyList(), listOf(CS2)), said())
        assertEquals(List(2) { listOf(CS1) to listOf(TERM) }, uploads())

        prefs.showWithdrawnCourses.value = false
        backend.answer(UPLOAD, 503)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals("the next fetch says so, the list otherwise unchanged", listOf(emptyList(), listOf(CS2), emptyList<String>()), said())
        // Past the pause a refusal makes, which ends with the process: never taken for sent.
        api = PushApiClient(backend.client, prefs, auth, dataCache = cache)
        sync = termSync(sources)
        repeat(2) { sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn) }
        assertEquals(listOf(emptyList(), listOf(CS2), emptyList(), emptyList<String>()), said())
    }

    /** A term withdrawn from whole goes in no fetch's upload, so a pull tells of it. */
    @Test
    fun `a pull owes the backend such a term only while the setting is on and no mark there tells it`() = runTest {
        cache.saveCourses(listOf(fetchedRow(CS2)), TERM, testSignIn())
        val _ = org.ntust.app.tigerduck.data.WithdrawnCourses.takeOff(cache, TERM, ListedCourses(emptyList(), setOf(CS2)), null, signIn, System.currentTimeMillis()) { emptySet() }

        api.uploadOwedWithdrawn(cache, TERM, emptyList(), signIn)
        assertEquals(0, backend.received(UPLOAD).size)

        prefs.showWithdrawnCourses.value = true
        val marked = org.ntust.app.tigerduck.push.parseServerCourse(
            JSONObject().put("id", 1).put("semester", TERM).put("course_key", "client:$TERM:$CS2").put("course_no", CS2).put("course_name", CS2)
                .put("enrollment_status", "dropped").put("withdrawn", true),
        )
        api.uploadOwedWithdrawn(cache, TERM, listOf(checkNotNull(marked)), signIn)
        assertEquals("told already", 0, backend.received(UPLOAD).size)
        api.uploadOwedWithdrawn(cache, TERM, emptyList(), signIn)
        assertEquals(CS2, JSONObject(backend.received(UPLOAD).single().body).getJSONArray("withdrawn_courses").getJSONObject(0).getString("course_no"))
    }

    /** The switch may turn while an upload waits behind another of its term. */
    @Test
    fun `an upload says what the setting is as it goes, and is taken for that`() = kotlinx.coroutines.runBlocking {
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        val at = System.currentTimeMillis()
        val _ = org.ntust.app.tigerduck.data.WithdrawnCourses.takeOff(cache, TERM, ListedCourses(listOf(CS1), setOf(CS2)), null, signIn, at) { emptySet() }
        fun said(index: Int) = JSONObject(backend.received(UPLOAD)[index].body).getJSONArray("withdrawn_courses").length()
        suspend fun send(resend: Boolean = false) = api.uploadCourses(listOf(fetchedRow(CS1)), TERM, signIn, resend = resend, rosterTerms = listOf(TERM))
        val held = backend.hold(UPLOAD)
        val first = launch(kotlinx.coroutines.Dispatchers.IO) { val _ = send() }
        while (backend.received(UPLOAD).isEmpty()) kotlinx.coroutines.delay(5)

        prefs.showWithdrawnCourses.value = true
        val second = launch(kotlinx.coroutines.Dispatchers.IO) { val _ = send() }
        // Long enough for it to come to the term's ledger; it says the same however long it takes.
        kotlinx.coroutines.delay(300)
        prefs.showWithdrawnCourses.value = false
        held.release(200)
        first.join()
        second.join()
        assertEquals(listOf(0, 0), listOf(said(0), said(1)))

        prefs.showWithdrawnCourses.value = true
        val _ = send()
        assertEquals("not taken for the list that went", 3, backend.received(UPLOAD).size)
        assertEquals(1, said(2))
    }

    /** The mark an earlier upload left goes: the backend enrolls the course again. */
    @Test
    fun `a course taken again goes among the term's, with none withdrawn from, setting on or off`() = runTest {
        for (shows in listOf(true, false)) {
            prefs.showWithdrawnCourses.value = shows
            cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
            answer = listOf(CS1)
            withdrawn = setOf(CS2)
            sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
            answer = listOf(CS1, CS2)
            withdrawn = emptySet()
            sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

            assertEquals(listOf(CS1, CS2) to listOf(TERM), uploads().last())
            assertEquals(0, JSONObject(backend.received(UPLOAD).last().body).getJSONArray("withdrawn_courses").length())
        }
    }

    @Test
    fun `with class table sync off nothing is said of a withdrawal`() = runTest {
        prefs.showWithdrawnCourses.value = true
        prefs.syncCourses = false
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        answer = listOf(CS1)
        withdrawn = setOf(CS2)

        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(0, backend.received(UPLOAD).size)
    }

    /** A kept transcript is older than the list. */
    @Test
    fun `a list that names a course decides alone, whatever the transcript says`() = runTest {
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        cache.saveScoreReport(transcriptWithdrawn(CS2), STUDENT, testSignIn())

        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(listOf(CS1, CS2), cache.loadCourses(TERM).map { it.courseNo })
        assertEquals(listOf(listOf(CS1, CS2) to listOf(TERM)), uploads())
        assertEquals(emptyMap<String, List<String>>(), cache.loadSelectionDroppedNos())
    }

    /** The transcript on disk still says 成績未到 of it, and the answer kept from before lists it. */
    @Test
    fun `the term's only course goes once the list says it was withdrawn from, and stays gone`() = runTest {
        answer = listOf(CS2)
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals(listOf(CS2), cache.loadCourses(TERM).map { it.courseNo })
        cache.saveScoreReport(transcriptListing(CS2), STUDENT, testSignIn())

        answer = emptyList()
        withdrawn = setOf(CS2)
        assertTrue(sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn))
        assertEquals(emptyList<String>(), cache.loadCourses(TERM).map { it.courseNo })
        assertNull("the kept answer", cache.selectionAnswerIn(TERM))

        // The site down since, the old transcript does not bring it back.
        answer = null
        sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
        assertEquals(emptyList<String>(), cache.loadCourses(TERM).map { it.courseNo })
    }

    /** 1151 since the lists split: course selection serves 1152, and the term only gains. */
    @Test
    fun `a term course selection no longer serves loses its withdrawn courses, the last one too`() = runTest {
        selectionTerm = OTHER_TERM
        cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
        cache.saveScoreReport(transcriptWithdrawn(CS2), STUDENT, testSignIn())
        assertTrue(sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn))
        assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })

        cache.saveScoreReport(transcriptWithdrawn(CS1, CS2), STUDENT, testSignIn())
        assertTrue(sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn))
        assertEquals(emptyList<String>(), cache.loadCourses(TERM).map { it.courseNo })
    }

    /** A failed or empty page alone clears nothing; what the transcript says goes all the same. */
    @Test
    fun `with no answer from course selection only the withdrawn course goes`() = runTest {
        for (none in listOf(null, emptyList<String>())) {
            answer = none
            cache.invalidateScoreReport(STUDENT)
            cache.saveCourses(listOf(fetchedRow(CS1), fetchedRow(CS2)), TERM, testSignIn())
            sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
            assertEquals(listOf(CS1, CS2), cache.loadCourses(TERM).map { it.courseNo })

            cache.saveScoreReport(transcriptWithdrawn(CS2), STUDENT, testSignIn())
            sync.sync(STUDENT, PASSWORD, TERM, signIn = signIn)
            assertEquals(listOf(CS1), cache.loadCourses(TERM).map { it.courseNo })
        }
    }

    /** The transcript on disk is from before the withdrawal, and the list cannot be read. */
    @Test
    fun `with no list the transcript looks up and adds no course recorded as dropped`() = runTest {
        cache.saveCourses(listOf(fetchedRow(CS1)), TERM, testSignIn())
        cache.saveSelectionDroppedNos(mapOf(TERM to listOf(CS2)), testSignIn())
        cache.saveScoreReport(transcriptListing(CS1, CS2, CS3), STUDENT, testSignIn())
        val lookedUp = mutableListOf<String>()
        val counting = object : TermCourseSync.Sources by sources {
            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? {
                lookedUp += courseNo
                return sources.lookUp(semester, courseNo, moodle, kept)
            }
        }
        answer = null

        termSync(counting).sync(STUDENT, PASSWORD, TERM, signIn = signIn)

        assertEquals(listOf(CS1, CS3), lookedUp.sorted())
        assertEquals(listOf(CS1, CS3), cache.loadCourses(TERM).map { it.courseNo }.sorted())
    }

    private fun fetchedRow(courseNo: String) = Course(courseNo = courseNo, courseName = courseNo)

    private fun transcriptWithdrawn(vararg codes: String) =
        transcriptListing(*codes).let { report -> report.copy(courses = report.courses.map { it.copy(status = GradeStatus.WITHDREW) }) }

    /** The pages course selection's answer was read from, in order. */
    private val listsAsked = mutableListOf<String>()

    /** [sources] but course selection, read through CourseSelectionLists off [d01] and [d03]. */
    private fun split(d01: String, d03: String) = object : TermCourseSync.Sources by sources {
        override suspend fun selection(studentId: String, password: String, semester: String, fresh: Boolean): ListedCourses =
            CourseSelectionLists.courseNosFor(semester) { url ->
                listsAsked += url
                CourseSelectionLists.ListAnswer(url.toHttpUrl(), if (url == CourseSelectionLists.NEXT_LIST_URL) d03 else d01)
            }
    }

    /** A 選課清單 page listing [courseNos], whose menu, as the site's, names [nextTerm] as D03's, or no term when empty. */
    private fun listPage(nextTerm: String, vararg courseNos: String) = """
        <li> <a Style="font-size:18px;" href="/ChooseList/D01/D01">選課清單</a></li>
        <li> <a Style="font-size:18px;" href="/ChooseList/D03/D03">選課清單${if (nextTerm.isEmpty()) "" else "($nextTerm)"}</a></li>
        <table><tr><th>課程代碼</th></tr>${courseNos.joinToString("") { "<tr><td>$it</td><td>$it</td></tr>" }}</table>
    """.trimIndent()

    /**
     * A full sync whose snapshot holds the backend's hide of [courseNo] in [OTHER_TERM] and no row
     * of it, reconciled and committed as HomeBackendSync does.
     */
    private suspend fun pullHiding(courseNo: String) {
        val snapshot = parseFullSync(JSONObject(
            """{"current_revision": 2, "assignments": [], "courses": [], "course_tombstones": [{"course_key": "client:$OTHER_TERM:$courseNo",
            "course_no": "$courseNo", "semester": "$OTHER_TERM", "deleted_at": "2026-12-21T08:00:00+00:00", "hlc": 1798790400000000, "kind": "hide"}]}""",
        ))
        val overrides = PendingCourseOverrides(cache, { _, _, _, _, _ -> WriteAnswer.NOT_SENT }, records = { true }, sends = { false })
        val courseSync = cache.beginCourseSync()
        courseSync.fetching()
        try {
            val local = cache.loadCourses(OTHER_TERM)
            val read = cache.loadDeletedCourseNos()
            val membership = CourseMembership.reconcileTerm(OTHER_TERM, local, snapshot.serverCourses, snapshot.tombstones, read, keeps = { false })
            val outcome = membership.outcome
            commitReconciledTerm(
                cache, courseSync, OTHER_TERM, read, outcome.tombstones, CourseSyncReconciler.tombstoneNosFor(OTHER_TERM, snapshot.tombstones),
                local, CourseSyncReconciler.pruneHidden(OTHER_TERM, local, outcome.tombstones), outcome.left, outcome.droppedOnServer,
                outcome.merged, outcome.handAddedNos, overrides, testSignIn(), membership.gone,
            )
        } finally {
            cache.endCourseSync(courseSync)
        }
    }

    /** A running term's transcript: [TERM] is the newest it lists, so the term only gains from it. */
    private fun transcriptListing(vararg codes: String) = ScoreReport(
        student = "", currentTerm = "", rankings = emptyList(),
        courses = codes.map { CourseGrade(term = TERM, code = it, name = it, status = GradeStatus.PENDING) },
        creditSummary = CreditSummary.EMPTY,
    )

    private companion object {
        const val UPLOAD = "POST /sync/courses/upload"
        const val TERM = "1151"
        const val OTHER_TERM = "1152"
        const val STUDENT = "B00000000"
        const val PASSWORD = "not-a-password"
        const val CS1 = "XA0000001"
        const val CS2 = "XB0000002"
        const val CS3 = "XC0000003"
        const val HAND = "XH0000008"
    }
}
