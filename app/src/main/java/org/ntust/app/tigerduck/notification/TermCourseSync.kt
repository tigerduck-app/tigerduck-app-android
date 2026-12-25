// The background's fetch of one term's courses: the worker's refresh of the term in session, and
// the answer to the backend's request for a term's roster (`roster_requests`,
// tigerduck-app-android#595), which Home's full sync and the worker's both read. Out of the
// worker so the two run the one fetch, and so it can be driven in a test.

package org.ntust.app.tigerduck.notification

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.ntust.app.tigerduck.data.CourseRosterMerge
import org.ntust.app.tigerduck.data.PendingCourseAdds
import org.ntust.app.tigerduck.data.RecordedSelection
import org.ntust.app.tigerduck.data.TranscriptTerms
import org.ntust.app.tigerduck.data.WithdrawnCourses
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.ListedCourses
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.network.SemesterCatalog
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.push.CourseUpload
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.push.RosterRequestLog
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SchoolUploads
import org.ntust.app.tigerduck.sync.reconcile.uploadOwedWithdrawn
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableCourseMerge
import org.ntust.app.tigerduck.ui.screen.home.commitFetchedTerm
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TermCourseSync internal constructor(
    private val dataCache: DataCache,
    private val sources: Sources,
    private val uploader: Uploader,
    private val waitingAdds: suspend (semester: String) -> Set<String>,
    /** `PendingCourseAdds.uploading`: [block] run with no course taken off the backend meanwhile. */
    private val uploading: suspend (block: suspend () -> Unit) -> Unit,
    private val courseLocale: () -> String,
    private val uploadFailed: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** When a fetched term goes up: after this process's first pull in the app, at once unless a test says. */
    private val uploads: SchoolUploads = SchoolUploads.atOnce(dataCache),
    /** Sends a term withdrawn from whole, which no roster tells of (`uploadOwedWithdrawn`). */
    private val uploadOwedWithdrawn: suspend (semester: String, signIn: SignIn) -> Unit = { _, _ -> },
) {
    @Inject constructor(
        courseService: CourseService,
        moodleService: MoodleService,
        semesterCatalog: SemesterCatalog,
        dataCache: DataCache,
        pushApiClient: PushApiClient,
        pendingCourseAdds: PendingCourseAdds,
        prefs: AppPreferences,
        schoolUploads: SchoolUploads,
    ) : this(
        dataCache = dataCache,
        sources = object : Sources {
            // 選課 serves exactly one term and its 選課清單 page carries no term marker, so its
            // course numbers belong to whichever term the catalogue reports as open. That runs
            // ahead of the term in session, and filing them under it would put the next term's
            // enrolments in this term's cache.
            override fun servesSelection(semester: String) = semester == semesterCatalog.selectionSemesterCode()

            override suspend fun selection(studentId: String, password: String, semester: String, fresh: Boolean): ListedCourses {
                // A pull's reason too: what the school says now, not an answer a screen fetched a minute ago.
                if (fresh) courseService.expireSharedResults()
                return courseService.fetchEnrolledCourseNos(studentId, password, semester)
            }

            override suspend fun moodle(): List<MoodleEnrolledCourse> = moodleService.fetchEnrolledCourses()

            override suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course? =
                courseService.lookupOrFallback(semester, courseNo, moodle, kept = kept).course
        },
        uploader = Uploader { courses, semester, resend, rosterTerms, signIn ->
            pushApiClient.uploadCourses(courses, semester, signIn, resend = resend, rosterTerms = rosterTerms)
        },
        waitingAdds = pendingCourseAdds::waitingIn,
        uploading = { block -> pendingCourseAdds.uploading(block) },
        courseLocale = { AppLanguageManager.resolvedCourseApiLanguage(prefs.appLanguage) },
        uploadFailed = { prefs.setLastSyncSource(SyncSource.LOCAL) },
        uploads = schoolUploads,
        // No snapshot to read the backend's marks off here: the upload ledger holds back one sent already.
        uploadOwedWithdrawn = { semester, signIn -> pushApiClient.uploadOwedWithdrawn(dataCache, semester, rows = emptyList(), signIn) },
    )

    /** What a term's fetch reads from the school; the services in the app. */
    internal interface Sources {
        /** Whether course selection serves [semester]: its list page names no term of its own. */
        fun servesSelection(semester: String): Boolean

        /** Course selection's answer for [semester]; throws when it cannot be had. [fresh] asks the school, past a shared answer. */
        suspend fun selection(studentId: String, password: String, semester: String, fresh: Boolean): ListedCourses

        /** Moodle's enrolments, every term's; throws when it cannot be had. */
        suspend fun moodle(): List<MoodleEnrolledCourse>

        /** One course as the school has it, else [kept], else Moodle's stand-in; see `CourseService.lookupOrFallback`. */
        suspend fun lookUp(semester: String, courseNo: String, moodle: MoodleEnrolledCourse?, kept: Course?): Course?
    }

    /**
     * Uploads a term's courses, with the token of sign-in [signIn] alone; see
     * `PushApiClient.uploadCourses`.
     */
    internal fun interface Uploader {
        suspend fun upload(courses: List<Course>, semester: String, resend: Boolean, rosterTerms: List<String>, signIn: SignIn)
    }

    // One for the process, Home's full syncs and the worker's alike.
    private val rosterRequestLog = RosterRequestLog()

    /**
     * Answers a full sync's [requests], the terms the backend asks this account's roster of
     * (`roster_requests`), as [studentId]: each term [sync]ed as [rosterRequested], once per
     * request, and again only an hour on or for another account ([RosterRequestLog]). Returns
     * whether any went to the school, which may have changed the term's courses.
     *
     * [signIn] is the sign-in the requests came for: after a sign-out none is asked, and none
     * goes up as the account signed in since.
     */
    suspend fun answerRosterRequests(
        requests: List<String>,
        studentId: String,
        password: String,
        signIn: SignIn,
    ): Boolean {
        if (!signIn.isCurrent) return false
        val terms = rosterRequestLog.termsToAsk(requests, signIn, clock())
        for (term in terms) {
            Log.i(TAG, "roster requested for $term")
            sync(studentId, password, term, rosterRequested = true, signIn = signIn)
        }
        return terms.isNotEmpty()
    }

    /**
     * [semester]'s courses fetched, committed and uploaded. Course selection's answer when it
     * serves the term, else the transcript's classes added to the term (on disk: the background
     * never signs in to the score system), else the term stays as it is (tigerduck-app#890).
     * Moodle gives names and Moodle IDs only: it lists course sites and keeps a dropped class.
     * Returns false for a fetch to retry: course selection serves the term and could not be
     * reached, and nothing stands in for it.
     *
     * The upload goes as the term's roster when course selection answered it, and lists every
     * course of the answer that is not hidden here; see [CourseUpload.of]. It goes once this
     * process has pulled under [signIn], as everything a school fetch derives does, and waits
     * for that pull until then ([SchoolUploads.term]).
     *
     * [rosterRequested] is the answer to the backend's request for the term's roster: course
     * selection is asked afresh, and the upload goes past the ledger, as the backend asks
     * because none arrived for a week, unchanged or not. Course selection not serving the term,
     * or giving nothing, sends nothing. As iOS `AppServiceBridge.answerRosterRequests`
     * (tigerduck-app#914).
     *
     * [signIn], read before the fetch, is the sign-in the term is fetched for. The upload goes
     * with its token alone, and after a sign-out nothing is committed or sent: the next
     * account's token would take this roster as that account's and drop its courses.
     *
     * Course selection's answer, replaced by a newer one while the fetch ran, commits and sends
     * nothing ([DataCache.isLatestAnswer]): it would enroll again what the newer one dropped. Nor
     * one refused as it is recorded ([RecordedSelection.Refused]), which ends the fetch there.
     */
    suspend fun sync(
        studentId: String,
        password: String,
        semester: String,
        rosterRequested: Boolean = false,
        signIn: SignIn,
    ): Boolean {
        // A run that outlived its sign-in fetches nothing, and has nothing to retry.
        if (!signIn.isCurrent) return true
        val servesSelection = sources.servesSelection(semester)
        if (rosterRequested && !servesSelection) return true
        val startedAt = System.currentTimeMillis()
        val (listed, moodleAll) = coroutineScope {
            val selectionDef = async {
                if (!servesSelection) return@async ListedCourses(emptyList())
                try {
                    sources.selection(studentId, password, semester, fresh = rosterRequested)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to fetch enrolled course numbers: ${e.logSummary()}")
                    null
                }
            }
            val moodleDef = async {
                try {
                    sources.moodle()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to fetch Moodle enrolled courses: ${e.logSummary()}")
                    null
                }
            }
            selectionDef.await() to moodleDef.await()
        }
        // Courses withdrawn from leave the term, whatever else comes. The transcript on disk: the background never asks for one.
        val report = dataCache.loadScoreReport(studentId)?.report
        val answeredAt = listed?.readAtMs ?: startedAt
        val withdrawn = WithdrawnCourses.takeOff(dataCache, semester, listed, report, signIn, answeredAt) { waitingAdds(semester) }
        val selectionNos = listed?.enrolled.also { if (it.isNullOrEmpty()) sendOwedWithdrawn(semester, signIn) }
        // Nothing answered the request: the backend asks again until a roster arrives.
        if (rosterRequested && selectionNos.isNullOrEmpty()) return true

        // Before the merge below: see DataCache.recordSelectionRoster. A newer answer recorded meanwhile supersedes its rows.
        val recorded = selectionNos?.let { dataCache.recordSelectionRoster(semester, it, signIn, answeredAt) }
        // A newer answer's fetch, or a wipe, has the term already: nothing to commit, send or retry.
        if (recorded == RecordedSelection.Refused) return true
        val answer = recorded?.answer

        // Names and Moodle IDs only: Moodle keeps a dropped class, so it adds no course to the term.
        val moodleByNo = CourseRosterMerge.moodleCoursesFor(semester, moodleAll).associateBy { it.courseNo }
        // The list the merge below folds onto.
        val before = dataCache.loadCourses(semester)
        // Course selection's answer, else the transcript's classes added, else the term as it is (tigerduck-app#890).
        val term = TranscriptTerms.termFrom(selectionNos, report, semester, before, withdrawn)
            // Course selection serves the term and could not be reached,
            // and nothing stands in for it: retried.
            ?: return selectionNos != null
        // A course whose query fails, or brings no rows, keeps its row in the term: Moodle's
        // stand-in would take its times and room off every device (#417).
        val cachedByNo = before.associateBy { it.courseNo }
        val looked = coroutineScope {
            term.courseNos.map { courseNo ->
                async { sources.lookUp(semester, courseNo, moodleByNo[courseNo], kept = cachedByNo[courseNo]) }
            }.awaitAll().filterNotNull()
        }
        // A class the transcript adds joins with class times; course selection's all do.
        val fetched = TranscriptTerms.drawnCourses(looked, fromSelection = term.roster != null, cached = cachedByNo.keys)
        if (fetched.isEmpty()) return true

        // Through the class table's merge, onto the term as it is
        // now: user-picked colors, renames and manually-added courses
        // survive, and a course added here keeps having no Moodle ID.
        val unresolvedNos = term.courseNos.toSet() - fetched.mapTo(mutableSetOf()) { it.courseNo }
        // Committed, built and sent in the order a reset's DELETE runs in, as the class table's
        // fetch is, from what the reset left: a reset between the commit and the upload would be
        // undone by the list committed before it, its hand-added courses back on the backend.
        uploading {
            // Signed out during the fetch, or while the lock was waited for: the rows are the account's that left.
            if (!signIn.isCurrent) return@uploading
            // A reset takes the names of the term's courses with it.
            val names = dataCache.loadCourseCustomNames()
            val locale = courseLocale()
            // Uploaded as written: what the commit left out stays off the server too.
            val merged = commitFetchedTerm(
                dataCache, semester, fetched, term.onlyGains, answer, signIn,
                waitingAdds = { waitingAdds(semester) },
            ) { rows, current, hidden ->
                ClassTableCourseMerge.mergeFetched(
                    rows,
                    cached = current,
                    names = names,
                    locale = locale,
                    deletedNos = hidden,
                    // A term only gaining removes nothing, a course saved while
                    // these lookups ran included; otherwise a roster course a
                    // transient lookup failure left unresolved keeps its row.
                    alsoKeeps = { term.onlyGains || it.courseNo in unresolvedNos },
                )
            } ?: return@uploading
            // Superseded since the commit: the newer answer's fetch sends the term's roster.
            if (answer != null && !dataCache.isLatestAnswer(semester, answer)) return@uploading
            uploads.term(signIn, semester, merged, term.roster, uploading, requested = rosterRequested) { upload ->
                try {
                    // Past the ledger only as the roster asked for; anything less goes as any fetch's.
                    uploader.upload(upload.courses, semester, resend = rosterRequested && upload.rosterTerms.isNotEmpty(), upload.rosterTerms, signIn)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not the next account's sync state: its own sync has not failed.
                    if (signIn.isCurrent) uploadFailed()
                    Log.w(TAG, "uploadCourses failed (non-fatal): ${e.logSummary()}")
                }
            }
        }
        return true
    }

    // The fetch that names no course taken may be what emptied the term, after the run's pull looked. Once
    // this process has pulled, and under the lock a reset of the term runs in, as the roster's upload.
    private suspend fun sendOwedWithdrawn(semester: String, signIn: SignIn) {
        val send = suspend { uploading { if (signIn.isCurrent) uploadOwedWithdrawn(semester, signIn) } }
        uploads.afterFirstPull(signIn, "withdrawn/$semester", now = send, later = { send() })
    }

    private companion object {
        const val TAG = "BackgroundSyncWorker"
    }
}
