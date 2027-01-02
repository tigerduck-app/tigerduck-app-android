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
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodlePublicPicture
import org.ntust.app.tigerduck.network.moodle.MoodleWebservice
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.logSummary
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The pictures pen pals uploaded to Moodle, which it sends to anyone ([MoodlePublicPicture]), kept
 * with the account's other member pictures. Ported from iOS `PenPalPictures`.
 */
@Singleton
class PenPalPictures internal constructor(
    /** The signed-in student's ID; null with nobody signed in. */
    private val account: () -> String?,
    private val picturesDir: (account: String) -> File,
    /** The folder of pictures a viewer may open; it reads a salt from disk. */
    private val openedPicturesDir: (account: String) -> File,
    /** The Moodle user of the student of that ID in the members the phone holds of the account's courses. */
    private val coursemate: suspend (account: String, studentId: String) -> Int?,
    /** A Moodle user's picture, the 512 px size when asked for; throws [MoodlePublicPicture.NoOwnPicture] for none. */
    private val fetch: suspend (userId: Int, large: Boolean, signIn: SignIn) -> ByteArray,
    private val decode: (ByteArray) -> ImageBitmap?,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(authService: AuthService, dataCache: DataCache, webservice: MoodleWebservice, @IoDispatcher io: CoroutineDispatcher) : this(
        account = { authService.storedStudentId?.takeIf { it.isNotBlank() } },
        picturesDir = { File(dataCache.moodleFilesDir(it), "pictures") },
        openedPicturesDir = { File(dataCache.moodleDownloadsDir(it), MoodleFileDownloads.PICTURES_DIR) },
        coursemate = { account, studentId -> dataCache.coursemate(account, studentId) },
        fetch = { userId, large, signIn -> MoodlePublicPicture.load(webservice.httpClient(), userId, large) { signIn.isCurrent } },
        decode = { bytes -> runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() },
        io = io,
    )

    /** Whose picture: the student of [studentId], and their Moodle user when the backend knows it. */
    data class Student(val studentId: String, val moodleUserId: Int?)

    /**
     * [student]'s picture: the phone's copy at once, then Moodle's, asked for once per collection. Null
     * for one without a picture of their own, and until either is there.
     */
    fun of(student: Student, signIn: SignIn): Flow<ImageBitmap?> = flow {
        val files = filesOf(student) ?: return@flow
        val kept = runCatching { files.shown.takeIf { it.exists() }?.readBytes() }.getOrNull()
        kept?.let(decode)?.let { emit(it) }
        val bytes = try {
            fetch(files.userId, false, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MoodlePublicPicture.NoOwnPicture) {
            signIn.ifCurrent { files.delete() } ?: return@flow
            emit(null)
            return@flow
        } catch (e: Exception) {
            Log.w(TAG, "pen pal's picture not downloaded: ${e.logSummary()}")
            return@flow
        }
        if (kept != null && bytes.contentEquals(kept)) return@flow
        val image = decode(bytes) ?: return@flow
        // The large copy of the picture before goes with it.
        signIn.ifCurrent { files.delete(); files.keep(bytes) } ?: return@flow
        emit(image)
    }.flowOn(io)

    /**
     * [student]'s picture as a file named for them ([name]), which a viewer opens full screen: the
     * 512 px size, downloaded on the first open and kept, else the one the page shows, and the next
     * open tries again. Null while neither is there, or after a sign-out meanwhile.
     */
    suspend fun open(student: Student, name: String, signIn: SignIn): MoodleOpenedPicture? = withContext(io) {
        val files = filesOf(student) ?: return@withContext null
        keptOpenedPicture(files.opened)?.let { kept -> return@withContext kept.takeIf { signIn.isCurrent } }
        val large = try {
            fetch(files.userId, true, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pen pal's large picture not downloaded: ${e.logSummary()}")
            null
        }
        if (large != null) return@withContext keepOpenedPicture(files.opened, name, large) { signIn.isCurrent }
        val shown = runCatching { files.shown.readBytes() }.getOrNull() ?: return@withContext null
        keepOpenedPicture(files.openedSmall, name, shown) { signIn.isCurrent }
    }

    private suspend fun filesOf(student: Student): Files? {
        val account = account() ?: return null
        val userId = student.moodleUserId ?: coursemate(account, student.studentId) ?: return null
        return Files(userId, picturesDir(account), openedPicturesDir(account))
    }

    /** Where a pen pal's copies are, under names no course member's has, which start with the member's number. */
    private class Files(val userId: Int, shownDir: File, openedDir: File) {
        val shown = File(shownDir, "penpal-$userId")
        val opened = File(openedDir, "penpal-$userId")
        val openedSmall = File(openedDir, "penpal-$userId-shown")

        fun delete() {
            shown.delete()
            opened.deleteRecursively()
            openedSmall.deleteRecursively()
        }

        fun keep(bytes: ByteArray) {
            runCatching {
                shown.parentFile?.mkdirs()
                writeWhole(bytes, shown)
            }.onFailure { Log.w(TAG, "pen pal's picture not kept: ${it.logSummary()}") }
        }
    }

    private companion object {
        const val TAG = "PenPalPictures"

        suspend fun DataCache.coursemate(account: String, studentId: String): Int? = loadMoodleEnrolledCourseIds().firstNotNullOfOrNull { courseId ->
            loadMoodleData<MoodleMemberList>(MoodleMemberList::class.java, MoodleCopyNames.members(courseId), account)
                ?.value?.members?.firstOrNull { it.studentId == studentId }?.id
        }
    }
}
