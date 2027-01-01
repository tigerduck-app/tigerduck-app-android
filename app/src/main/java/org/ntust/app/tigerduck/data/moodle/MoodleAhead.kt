package org.ntust.app.tigerduck.data.moodle

import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.network.moodle.MoodleTraffic
import org.ntust.app.tigerduck.network.moodle.StoredTokenOnly
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What the signed-in account's copies are loaded from and kept in. */
internal class AheadSource(
    val context: MoodleCacheContext,
    val api: MoodleCourseApi,
    /** Every course by its Moodle idnumber. */
    val idMap: Map<String, Int>,
    val enrolled: Set<Int>,
    /** The account's folder of downloaded files. */
    val downloadsDir: File?,
)

/**
 * Loads the data behind the course pages slowly in the background, so that a page opened for the first
 * time has something to show: only while the app is in front, [QUIET_MS] after every other Moodle
 * load has ended, one request at a time, and not while the phone saves data or power. It goes with
 * the tokens the phone holds and renews none, so it never posts the password. Behind the backend's
 * `background_cache` flag. As iOS (tigerduck-app#1348).
 */
@Singleton
class MoodleAhead @Inject constructor(
    @param:ApplicationContext private val app: Context,
    private val repository: MoodleCourseRepository,
    private val network: NetworkChecker,
    private val backend: PushApiClient,
    private val inbox: InboxStore,
    private val dataCache: DataCache,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private var running: Pair<SignIn, Job>? = null
    private var answer: FlagAnswer? = null

    private class FlagAnswer(val signIn: SignIn, val isOn: Boolean, val askedAtMs: Long)

    /** A round for [signIn], unless one is under way. */
    @Synchronized
    fun start(signIn: SignIn) {
        // One that has ended is not to stop the round of the one after it.
        if (!signIn.isCurrent) return
        running?.let { (its, job) ->
            if (its == signIn && job.isActive) return
            job.cancel()
        }
        running = signIn to scope.launch {
            try {
                run(signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "nothing loaded ahead: ${e.logSummary()}")
            }
        }
    }

    private suspend fun run(signIn: SignIn) {
        if (!mayRun(signIn) || !isOn(signIn)) return
        val source = repository.aheadSource()?.takeIf { it.context.isCurrent() } ?: return
        MoodleAheadRound(
            cache = source.context.cache,
            entries = moodleCopiesAhead(source, dataCache.currentSemesterCode(), ::gradedAtMs) { mayRun(signIn) },
            mayLoad = {
                MoodleTraffic.shared.awaitIdle(QUIET_MS)
                mayRun(signIn) && isOn(signIn)
            },
            isOnline = network::isAvailable,
        ).run()
    }

    private fun mayRun(signIn: SignIn): Boolean =
        signIn.isCurrent && ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            !network.savesData() && !app.getSystemService(PowerManager::class.java).isPowerSaveMode

    /** Whether the backend has this on, asked again after half an hour; off while it cannot be asked. */
    private suspend fun isOn(signIn: SignIn): Boolean {
        val now = System.currentTimeMillis()
        answer?.takeIf { it.signIn == signIn && now - it.askedAtMs in 0 until FLAG_LIFETIME_MS }?.let { return it.isOn }
        if (!backend.moodleReports.canGo(signIn)) return false
        return backend.moodleReports.isOn("background_cache", signIn).also { answer = FlagAnswer(signIn, it, now) }
    }

    /** When the inbox last heard of a grade in [courseId]. */
    private fun gradedAtMs(courseId: Int): Long? = inbox.document.value.items
        .filter { it.content is InboxContent.Graded && it.course?.moodleId == courseId }.maxOfOrNull { it.atMs }

    private companion object {
        const val TAG = "MoodleAhead"
        const val QUIET_MS = 10_000L
        const val FLAG_LIFETIME_MS = 30 * 60_000L
    }
}

/**
 * The copies, the most often opened first. A course with downloaded files keeps its materials until its
 * page asks again: a newer list no longer opens a file the teacher has replaced.
 */
internal fun moodleCopiesAhead(source: AheadSource, currentTerm: String, gradedAtMs: (Int) -> Long?, mayAsk: () -> Boolean): List<AheadCopies> {
    val current = source.enrolled
        .filter { currentTerm in MoodleCourseStore.term(it, source.idMap).orEmpty().split("-") }.sorted()
    val past = (source.enrolled - current.toSet()).sortedDescending()
    fun copies(
        name: String,
        days: Int?,
        courses: List<Int>,
        cacheName: (Int) -> String,
        isKept: suspend (Int) -> Boolean = { false },
        newsAtMs: (Int) -> Long? = { null },
        load: suspend MoodleCourseStore.() -> MoodleFeed<*>,
    ) = AheadCopies(name, days?.let { it * MoodleAheadRound.DAY_MS }, courses, cacheName, isKept, newsAtMs) { source.load(it, mayAsk, load) }
    return listOf(
        copies("members", 14, current, MoodleCopyNames::members) { refreshMembers(); members },
        // One copy for the whole term.
        copies("forums", 7, current.take(1), { MoodleCopyNames.forums(it, MoodleCourseStore.term(it, source.idMap)) }) { refreshForums(); forums },
        copies("materials", 7, current, MoodleCopyNames::materials, isKept = source::hasDownloads) { refreshMaterials(); materials },
        copies("grades", 7, current, MoodleCopyNames::grades, newsAtMs = gradedAtMs) { refreshGrades(); grades },
        copies("summary", 30, current, MoodleCopyNames::summary) { refreshSummary(); summary },
        copies("past_members", null, past, MoodleCopyNames::members) { refreshMembers(); members },
    )
}

/**
 * Runs [load] on a store of its own, which goes once it is done, and answers the feed's failure. An
 * answer a page got while this one was on its way stays.
 */
private suspend fun AheadSource.load(
    courseId: Int,
    mayAsk: () -> Boolean,
    load: suspend MoodleCourseStore.() -> MoodleFeed<*>,
): Throwable? = coroutineScope {
    val askedAtMs = context.now()
    val cache = object : MoodleCachePort by context.cache {
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) =
            context.cache.saveUnlessNewer(value, fetchedAtMs, name, askedAtMs)
    }
    val store = MoodleCourseStore(
        courseId = courseId,
        termCourseIds = MoodleCourseStore.termCourseIds(courseId, idMap),
        courseCodes = emptyList(),
        api = api,
        context = MoodleCacheContext(context.account, cache, context.isCurrent, context.now),
        scope = CoroutineScope(coroutineContext + context.calls + StoredTokenOnly(mayAsk)),
        term = MoodleCourseStore.term(courseId, idMap),
    )
    try {
        store.load().state.value.failure
    } finally {
        // What a store follows for its screens never ends by itself.
        coroutineContext.cancelChildren()
    }
}

private suspend fun AheadSource.hasDownloads(courseId: Int): Boolean = withContext(Dispatchers.IO) {
    downloadsDir?.let { File(it, "${MoodleFileDownloads.FILES_DIR}/$courseId").list()?.isNotEmpty() } == true
}
