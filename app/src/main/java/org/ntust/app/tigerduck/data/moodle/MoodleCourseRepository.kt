package org.ntust.app.tigerduck.data.moodle

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.gson.JsonElement
import java.io.File
import java.lang.reflect.Type
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.auth.session.follow
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.demo.DemoAccount
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.MoodleCourseIds
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.moodle.LiveMoodleCourseApi
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.AcademicTerm

/**
 * The [MoodleCourseStore] of each course the signed-in account opens, shared by every Moodle
 * screen of that course for as long as the app runs, so a screen pushed from another finds what
 * that one fetched. A sign-out drops them all; the next account builds its own, over its own
 * cache folder. The demo account's stores answer from the bundled file, in the language the app
 * shows, and keep their copies in memory only, so a change of language reaches them.
 */
@Singleton
class MoodleCourseRepository internal constructor(
    private val signedIn: () -> Boolean,
    /** The account the stores are for; null with none. */
    private val account: () -> String?,
    /** The school's session, which says whether the stores are the demo's. */
    private val session: AccountSession,
    private val liveApi: MoodleCourseApi,
    private val demoApi: () -> MoodleCourseApi?,
    private val idMap: suspend () -> Map<String, Int>,
    /** The account's copies on the device, written under [SignIn], the sign-in they were fetched in. */
    private val cachePort: (account: String, signIn: SignIn) -> MoodleCachePort,
    private val picturesDir: (account: String) -> File?,
    /** The files downloaded on the device; null downloads nothing. */
    private val downloads: MoodleFileDownloads?,
    /** The account's folder of downloaded files, found off the main thread: it reads a salt from disk. */
    private val downloadsDir: (account: String) -> File?,
    private val decode: (ByteArray) -> ImageBitmap?,
    /** The school account's changes after the state it started in; each false is a sign-out. */
    accountChanges: Flow<Boolean>,
    appScope: CoroutineScope,
    private val newScope: () -> CoroutineScope = { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) },
    /** Fires when the language the app shows has changed, which the demo account's Moodle follows. */
    languageChanges: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
    /** The records of the account's last assignment round, read again after each round. */
    private val assignmentRecords: () -> Flow<List<MoodleAssignmentRecord>> = { kotlinx.coroutines.flow.emptyFlow() },
    /** Home's assignment rows, read again after each write. */
    private val listedAssignments: () -> Flow<List<Assignment>> = { kotlinx.coroutines.flow.emptyFlow() },
    /** Where a page's submission status goes, for the cached list; see [AssignmentStatusWriter]. */
    private val takeStatus: suspend (SubmissionStatusAnswer) -> Unit = {},
    /** The sign-in now, which a page's request goes out under. */
    private val currentSignIn: () -> SignIn = SignInSeries().let { series -> { series.current } },
    private val monotonicNowMs: () -> Long = SystemClock::elapsedRealtime,
    /** The account's own courses, which each member's courses in common are found among. */
    private val ownCourses: MoodleOwnCourses = MoodleOwnCourses.NONE,
) {
    @OptIn(StartsAccountWork::class)
    @Inject
    constructor(
        live: LiveMoodleCourseApi,
        demoAccount: DemoAccount,
        dataCache: DataCache,
        downloads: MoodleFileDownloads,
        authService: AuthService,
        uiLanguage: UiLanguageMonitor,
        statusWriter: AssignmentStatusWriter,
        sessions: AccountSessions,
        @ApplicationScope appScope: CoroutineScope,
    ) : this(
        signedIn = { authService.authState.value },
        // A demo session can present as signed in with no stored ID; its cache needs a folder all
        // the same.
        account = {
            authService.storedStudentId?.takeIf { it.isNotBlank() }
                ?: if (sessions.school.isDemo) DEMO_ACCOUNT else null
        },
        session = sessions.school,
        liveApi = live,
        demoApi = demoAccount::moodleApi,
        idMap = dataCache::loadMoodleCourseIds,
        cachePort = { account, signIn -> DataCachePort(dataCache, account, signIn) },
        picturesDir = { account -> File(dataCache.moodleFilesDir(account), "pictures") },
        downloads = downloads,
        downloadsDir = dataCache::moodleDownloadsDir,
        decode = ::decodeBitmap,
        accountChanges = sessions.school.changes.drop(1),
        appScope = appScope,
        languageChanges = uiLanguage.changes,
        assignmentRecords = { dataCache.assignmentRecordsVersion.map { dataCache.loadAssignmentRecords() } },
        listedAssignments = { dataCache.assignmentsVersion.map { dataCache.loadAssignments() } },
        takeStatus = { answer -> statusWriter.take(answer) },
        currentSignIn = { sessions.school.current },
        ownCourses = MoodleOwnCourses(dataCache::loadMoodleEnrolledCourseIds, dataCache::loadCourses, dataCache.coursesVersion),
    )

    private val lock = Mutex()
    private var stores = mutableMapOf<Pair<String, Int>, MoodleCourseStore>()
    private var assignments = mutableMapOf<String, MoodleAccountAssignments>()
    private var contexts = mutableMapOf<String, MoodleCacheContext>()
    private var scope = newScope()
    private var demo: SwitchableApi? = null
    /** The demo account's copies, held for the session; never written to the device. */
    private var demoCache = MemoryCachePort()

    init {
        appScope.follow(accountChanges) { signedIn -> if (!signedIn) clear() }
        appScope.launch {
            languageChanges.collect { reloadDemo() }
        }
    }

    /** The Moodle course of [courseNo] in [term], any term's; null for one not on Moodle. */
    suspend fun courseIdOf(term: String, courseNo: String): Int? {
        val idnumber = MoodleCourseIds.normalizedIdnumber((AcademicTerm.parse(term)?.code ?: term) + courseNo)
        // A map written before its keys were normalized still has Moodle's "114h".
        return idMap().entries.firstOrNull { MoodleCourseIds.normalizedIdnumber(it.key) == idnumber }?.value
    }

    /**
     * The store for Moodle course [courseId], built on first use; null when signed out. [courseNo]
     * is the class table's course number, which the summary is also checked against.
     */
    suspend fun store(courseId: Int, courseNo: String? = null): MoodleCourseStore? = lock.withLock {
        if (!signedIn()) return@withLock null
        val account = account() ?: return@withLock null
        stores[account to courseId]?.let { return@withLock it }
        val api = apiLocked() ?: return@withLock null
        val ids = idMap()
        val accountDownloads = downloads?.let { withContext(Dispatchers.IO) { downloadsDir(account) } }
        val filesDir = accountDownloads?.let { File(it, "${MoodleFileDownloads.FILES_DIR}/$courseId") }
        val context = contextLocked(account)
        MoodleCourseStore(
            courseId = courseId,
            termCourseIds = MoodleCourseStore.termCourseIds(courseId, ids),
            courseCodes = MoodleCourseStore.courseCodes(courseId, courseNo, ids),
            term = MoodleCourseStore.term(courseId, ids),
            api = api,
            context = context,
            scope = scope + context.calls,
            picturesDir = picturesDir(account),
            // Beside the course folders, which the downloads index by number, so none lists it.
            openedPicturesDir = accountDownloads?.let { File(it, MoodleFileDownloads.PICTURES_DIR) },
            downloads = downloads,
            filesDir = filesDir,
            decodePicture = decode,
            inlineImageDecoding = MoodleInlineImageDecoder,
            onOwnPictureChanged = { ownPictureChanged(account, courseId) },
            assignmentRecords = assignmentsLocked(account, api).records.map { it.orEmpty() },
            ownCourses = ownCourses,
        ).also { stores[account to courseId] = it }
    }

    /**
     * The account's assignments, for their pages and the courses' lists, built on first use;
     * null when signed out.
     */
    suspend fun assignments(): MoodleAccountAssignments? = lock.withLock {
        if (!signedIn()) return@withLock null
        val account = account() ?: return@withLock null
        assignmentsLocked(account, apiLocked() ?: return@withLock null)
    }

    private fun assignmentsLocked(account: String, api: MoodleCourseApi): MoodleAccountAssignments =
        assignments.getOrPut(account) {
            val context = contextLocked(account)
            MoodleAccountAssignments(
                api = api,
                context = context,
                scope = scope + context.calls,
                records = assignmentRecords(),
                listed = listedAssignments(),
                takeStatus = takeStatus,
                currentSignIn = currentSignIn,
                monotonicNowMs = monotonicNowMs,
            )
        }

    /** What [MoodleAhead] loads with; null when signed out and for the demo account. */
    internal suspend fun aheadSource(): AheadSource? = lock.withLock {
        val account = account()?.takeIf { signedIn() && apiLocked() === liveApi } ?: return@withLock null
        AheadSource(contextLocked(account), liveApi, idMap(), ownCourses.enrolledIds(), withContext(Dispatchers.IO) { downloadsDir(account) })
    }

    /** The Moodle the account's stores ask: the demo account's own, else the live site; null when the demo has none. */
    private fun apiLocked(): MoodleCourseApi? = if (session.isDemo) {
        demo ?: demoApi()?.let(::SwitchableApi)?.also { demo = it }
    } else {
        liveApi
    }

    /**
     * One per account and sign-in, shared by its stores and its assignments. A store holds the
     * sign-in it was built in, so one left on a page further down the back stack is not current
     * after signing back in, even as the same account: its scope was cancelled with the sign-out.
     */
    private fun contextLocked(account: String): MoodleCacheContext = contexts.getOrPut(account) {
        val signIn = currentSignIn()
        MoodleCacheContext(
            account = account,
            cache = GradeWatchingPort(if (session.isDemo) demoCache else cachePort(account, signIn)),
            isCurrent = { signIn.isCurrent && signedIn() && account() == account },
            signIn = signIn,
        )
    }

    private val _gradesVersion = MutableStateFlow(0)

    /** Moves as a course's grades are fetched, and as the account signs out: [gradeReports] reads anew. */
    val gradesVersion: StateFlow<Int> = _gradesVersion.asStateFlow()

    /**
     * The grades the phone holds of the account's courses, by Moodle course; asks Moodle nothing. The
     * demo's are in its file, so it holds every course's from the start.
     */
    internal suspend fun gradeReports(): Map<Int, AssignmentGrades.Report> {
        val (context, bundled) = lock.withLock {
            if (signedIn()) account()?.let { contextLocked(it) to apiLocked().takeIf { api -> api !== liveApi } } else null
        } ?: return emptyMap()
        val reports = idMap().values.distinct().mapNotNull { courseId ->
            context.cache.load<MoodleCourseGrades>(MoodleCourseGrades::class.java, MoodleCopyNames.grades(courseId))
                ?.let { (grades, fetchedAtMs) -> courseId to AssignmentGrades.Report(grades, fetchedAtMs) }
                ?: bundled?.let { courseId to AssignmentGrades.Report(MoodleCourseGrades(it.gradeItems(courseId)), AppClock.nowMillis()) }
        }
        return if (context.isCurrent()) reports.toMap() else emptyMap()
    }

    /**
     * Drops every store and stops what they were fetching and downloading, and deletes the
     * downloaded files once the downloads have wound down, so none of the account's is left to
     * the next; the cache wipe deletes the rest.
     */
    /** The account's picture changed in course [courseId]: its other courses' members show the old one. */
    private fun ownPictureChanged(account: String, courseId: Int) {
        scope.launch {
            lock.withLock {
                stores.filterKeys { (owner, course) -> owner == account && course != courseId }
                    .values.forEach { it.members.expire() }
            }
        }
    }

    private suspend fun clear() = lock.withLock {
        downloads?.clear()
        scope.cancel()
        scope = newScope()
        stores = mutableMapOf()
        assignments = mutableMapOf()
        contexts = mutableMapOf()
        demo = null
        demoCache = MemoryCachePort()
        _gradesVersion.update { it + 1 }
    }

    /**
     * Answers the demo account's stores, those built already included, from the bundled file in
     * the language the app shows now, and fetches what they show again in it.
     */
    private suspend fun reloadDemo() = lock.withLock {
        val switchable = demo ?: return@withLock
        if (!session.isDemo) return@withLock
        switchable.api = demoApi() ?: return@withLock
        stores.values.forEach { it.reloadAll() }
    }

    /** The demo account's Moodle, which a change of language swaps under the stores built on it. */
    private class SwitchableApi(@Volatile var api: MoodleCourseApi) : MoodleCourseApi {
        override suspend fun functions() = api.functions()
        override suspend fun forums(courseIds: List<Int>) = api.forums(courseIds)
        override suspend fun discussions(forumId: Int, page: Int) = api.discussions(forumId, page)
        override suspend fun posts(discussionId: Int) = api.posts(discussionId)
        override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = api.materials(courseId, shown)
        override suspend fun markMaterialViewed(material: MoodleMaterial, isCurrent: () -> Boolean) =
            api.markMaterialViewed(material, isCurrent)
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = api.markViewed(discussionId, isCurrent)
        override suspend fun members(courseId: Int) = api.members(courseId)
        override suspend fun picture(url: String) = api.picture(url)
        override suspend fun inlineImage(url: String, isCurrent: () -> Boolean) = api.inlineImage(url, isCurrent)
        override suspend fun gradeItems(courseId: Int) = api.gradeItems(courseId)
        override suspend fun summary(courseId: Int) = api.summary(courseId)
        override suspend fun submission(assignId: Int) = api.submission(assignId)
        override suspend fun comments(cmid: Int, submissionId: Int) = api.comments(cmid, submissionId)
        override suspend fun groups(courseId: Int) = api.groups(courseId)
        override suspend fun sharedCourses(userId: Int) = api.sharedCourses(userId)
        override suspend fun download(file: MoodleFile, target: File, maxBytes: Long, progress: (Float) -> Unit) =
            api.download(file, target, maxBytes, progress)
    }

    /** [port], moving [gradesVersion] once a course's grades are written to it, and writing one copy at a time. */
    private inner class GradeWatchingPort(private val port: MoodleCachePort) : MoodleCachePort by port {
        private val writing = Mutex()

        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = writing.withLock { write(value, fetchedAtMs, name) }

        override suspend fun saveUnlessNewer(value: Any, fetchedAtMs: Long, name: String, sinceMs: Long) = writing.withLock {
            val kept = port.load<JsonElement>(JsonElement::class.java, name)?.second
            if (kept == null || kept < sinceMs) write(value, fetchedAtMs, name)
        }

        private suspend fun write(value: Any, fetchedAtMs: Long, name: String) {
            port.save(value, fetchedAtMs, name)
            if (value is MoodleCourseGrades) _gradesVersion.update { it + 1 }
        }
    }

    private class MemoryCachePort : MoodleCachePort {
        private val copies = java.util.concurrent.ConcurrentHashMap<String, Pair<Any, Long>>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = copies[name] as Pair<T, Long>?

        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) {
            copies[name] = value to fetchedAtMs
        }
    }

    private class DataCachePort(
        private val dataCache: DataCache,
        private val account: String,
        private val signIn: SignIn,
    ) : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
            dataCache.loadMoodleData<T>(type, name, account)?.let { it.value to it.fetchedAtMs }

        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) =
            dataCache.saveMoodleData(value, fetchedAtMs, name, account, signIn)
    }

    private companion object {
        const val DEMO_ACCOUNT = "demo"

        fun decodeBitmap(bytes: ByteArray): ImageBitmap? =
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
    }
}
