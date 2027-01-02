package org.ntust.app.tigerduck.data.moodle

import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodlePublicPicture
import org.ntust.app.tigerduck.network.moodle.MoodleWebservice
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The pictures pen pals uploaded to Moodle, which it sends to anyone ([MoodlePublicPicture]), kept
 * with the account's other member pictures. Ported from iOS `PenPalPictures`.
 */
@Singleton
class PenPalPictures internal constructor(
    /** The signed-in student's ID; null with nobody signed in, and in the demo, whose pen pals are made up. */
    private val account: () -> String?,
    private val picturesDir: (account: String) -> File,
    /** The folder of pictures a viewer may open; it reads a salt from disk. */
    private val openedPicturesDir: (account: String) -> File,
    /** The Moodle users by student ID in the members the phone holds of the account's courses. */
    private val coursemates: suspend (account: String) -> Map<String, Int>,
    /** A Moodle user's picture, the 512 px size when asked for; throws [MoodlePublicPicture.NoOwnPicture] for none. */
    private val fetch: suspend (userId: Int, large: Boolean, signIn: SignIn) -> ByteArray,
    private val decode: (ByteArray) -> ImageBitmap?,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(authService: AuthService, dataCache: DataCache, webservice: MoodleWebservice, @IoDispatcher io: CoroutineDispatcher) : this(
        account = { authService.storedStudentId?.takeIf { it.isNotBlank() && authService.canAskSchool } },
        picturesDir = { File(dataCache.moodleFilesDir(it), "pictures") },
        openedPicturesDir = { File(dataCache.moodleDownloadsDir(it), MoodleFileDownloads.PICTURES_DIR) },
        coursemates = { account -> dataCache.coursemates(account) },
        fetch = { userId, large, signIn -> MoodlePublicPicture.load(webservice.httpClient(), userId, large) { signIn.isCurrent } },
        decode = { bytes -> runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() },
        io = io,
    )

    /** Whose picture: the student of [studentId], and their Moodle user when the backend knows it. */
    data class Student(val studentId: String, val moodleUserId: Int?)

    /** What the rows of one list share: Moodle is asked for one picture at a time, in the order they ask, and the course members are read once. */
    class Visit {
        internal val turn = Mutex()
        private val reading = Mutex()
        private var coursemates: Map<String, Int>? = null

        internal suspend fun coursemates(read: suspend () -> Map<String, Int>): Map<String, Int> =
            reading.withLock { coursemates ?: read().also { coursemates = it } }
    }

    /**
     * [student]'s picture: the phone's copy at once, then Moodle's, asked for once per collection, in
     * its turn among those of [visit], and not at all unless [isWanted] when it comes. Null for one
     * without a picture of their own, and until either is there.
     */
    fun of(student: Student, signIn: SignIn, visit: Visit = Visit(), isWanted: () -> Boolean = { true }): Flow<ImageBitmap?> = flow {
        val files = filesOf(student, signIn, visit) ?: return@flow
        val kept = files.readShown()
        kept?.let(decode)?.let { emit(it) }
        val bytes = try {
            visit.turn.withLock {
                if (!signIn.isCurrent || !isWanted()) return@flow
                fetch(files.userId, false, signIn)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: MoodlePublicPicture.NoOwnPicture) {
            settle(files, null, signIn) ?: return@flow
            emit(null)
            return@flow
        } catch (e: Exception) {
            Log.w(TAG, "pen pal's picture not downloaded: ${e.logSummary()}")
            return@flow
        }
        val isNew = kept == null || !bytes.contentEquals(kept)
        val image = if (isNew) decode(bytes) ?: return@flow else null
        settle(files, bytes, signIn) ?: return@flow
        if (isNew) emit(image)
    }.flowOn(io)

    /**
     * [student]'s picture as a file named for them ([name]), which a viewer opens full screen: the
     * 512 px size, downloaded on the first open and kept, else the one the page shows, and the next
     * open tries again. Null while neither is there, or after a sign-out meanwhile. The file stays as
     * it is while the app runs, whatever the picture becomes: a viewer may be reading it.
     */
    suspend fun open(student: Student, name: String, signIn: SignIn): MoodleOpenedPicture? = withContext(io) {
        val files = filesOf(student, signIn, Visit()) ?: return@withContext null
        val shown = files.readShown()
        val revision = shown?.let(::revisionOf)
        if (revision != null) handOver(signIn) { keptOpenedPicture(files.opened(revision)) }?.let { return@withContext it }
        val large = try {
            fetch(files.userId, true, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pen pal's large picture not downloaded: ${e.logSummary()}")
            null
        }
        val bytes = large ?: shown ?: return@withContext null
        val folder = files.opened(revision ?: revisionOf(bytes), isLarge = large != null)
        // Another open may have kept it meanwhile, and its viewer be reading it.
        handOver(signIn) { keptOpenedPicture(folder) ?: keepOpenedPicture(folder, name, bytes) { signIn.isCurrent } }
    }

    /** Held while the copies to open are written, handed over or deleted. */
    private val opening = Any()

    /** The folders whose picture a viewer was given since the app started. */
    private val handedOver = SignInBound<Set<File>>(emptySet())

    private fun handOver(signIn: SignIn, find: () -> MoodleOpenedPicture?): MoodleOpenedPicture? = synchronized(opening) {
        find()?.takeIf { signIn.isCurrent }?.also { given -> handedOver.set(handedOver.value + listOfNotNull(given.file.parentFile), signIn) }
    }

    /**
     * Keeps [bytes] as the picture [files] shows, null for none, and deletes the copies to open of the
     * ones before it, but for those handed to a viewer: a later start's. Null once [signIn] has ended.
     */
    private fun settle(files: Files, bytes: ByteArray?, signIn: SignIn): Unit? = synchronized(opening) {
        signIn.ifCurrent {
            files.show(bytes)
            files.openedBut(bytes?.let(::revisionOf)).filter { it !in handedOver.value }.forEach { it.deleteRecursively() }
        }
    }

    /** Null for a student no Moodle user is known of, and for everyone once [signIn] has ended. */
    private suspend fun filesOf(student: Student, signIn: SignIn, visit: Visit): Files? {
        if (!signIn.isCurrent) return null
        val account = account() ?: return null
        val userId = student.moodleUserId ?: visit.coursemates { coursemates(account) }[student.studentId] ?: return null
        return Files(userId, picturesDir(account), openedPicturesDir(account))
    }

    /**
     * Where a pen pal's copies are, under names no course member's has, which start with the member's
     * number. The ones to open are in a folder for each revision, the shown picture's own ([revisionOf]).
     */
    private class Files(val userId: Int, shownDir: File, private val openedDir: File) {
        private val shown = File(shownDir, "penpal-$userId")
        private val openedPrefix = "penpal-$userId-"

        fun readShown(): ByteArray? = runCatching { shown.takeIf { it.exists() }?.readBytes() }.getOrNull()

        fun show(bytes: ByteArray?) {
            if (bytes != null && readShown()?.contentEquals(bytes) == true) return
            shown.delete()
            if (bytes == null) return
            runCatching {
                shown.parentFile?.mkdirs()
                writeWhole(bytes, shown)
            }.onFailure { Log.w(TAG, "pen pal's picture not kept: ${it.logSummary()}") }
        }

        /** The folder of [revision]'s copy to open, apart from the large one's when the small one stands in for it. */
        fun opened(revision: String, isLarge: Boolean = true) = File(openedDir, openedPrefix + revision + if (isLarge) "" else "-shown")

        /** Every folder but [revision]'s own. */
        fun openedBut(revision: String?): List<File> = openedDir.listFiles().orEmpty()
            .filter { it.name.startsWith(openedPrefix) && (revision == null || !it.name.startsWith(openedPrefix + revision)) }
    }

    private companion object {
        const val TAG = "PenPalPictures"

        /** Which picture [bytes] are, as the public address names no revision. */
        fun revisionOf(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }

        suspend fun DataCache.coursemates(account: String): Map<String, Int> = buildMap {
            for (courseId in loadMoodleEnrolledCourseIds()) {
                val list = loadMoodleData<MoodleMemberList>(MoodleMemberList::class.java, MoodleCopyNames.members(courseId), account)
                list?.value?.members?.forEach { member -> member.studentId?.let { put(it, member.id) } }
            }
        }
    }
}
