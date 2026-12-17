package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The courses a post is under way for, across every list: a page left and opened again gets a new
 * list while the earlier one may still be posting. As the iPhone's `CourseEvaluationClaims`.
 */
@Singleton
class EvaluationClaims @Inject constructor() {
    private val _courses = MutableStateFlow<Set<String>>(emptySet())
    val courses: StateFlow<Set<String>> = _courses.asStateFlow()

    /** Claims those of [courseNos] no post holds, and returns them. */
    fun claim(courseNos: Collection<String>): Set<String> {
        var taken = emptySet<String>()
        _courses.update { held ->
            taken = courseNos.toSet() - held
            held + taken
        }
        return taken
    }

    fun release(courseNos: Collection<String>) = _courses.update { it - courseNos.toSet() }
}

/**
 * The code a student types for one tap, asked through the page that shows it. As the iPhone's
 * `CourseEvaluationCodeRequest`.
 */
class EvaluationCodeRequest {
    private val _prompt = MutableStateFlow<ByteArray?>(null)

    /** The captcha's image while a code is asked, else null. */
    val prompt: StateFlow<ByteArray?> = _prompt.asStateFlow()

    private var answer: CompletableDeferred<String?>? = null

    /** While no page shows the prompt, a batch asking would wait on a sheet nobody sees and hold its claims for good. */
    @Volatile
    private var isShown = false

    /** The typed code, or null when the student cancels, a newer request replaces this one, or no page shows it. */
    suspend fun ask(image: ByteArray): String? {
        if (!isShown) return null
        val mine = CompletableDeferred<String?>()
        synchronized(this) {
            answer?.complete(null)
            answer = mine
            _prompt.value = image
        }
        return mine.await()
    }

    /** A new image for the prompt shown, the old code no longer good. */
    fun replaceImage(image: ByteArray) {
        if (_prompt.value != null) _prompt.value = image
    }

    fun reply(code: String?) = synchronized(this) {
        _prompt.value = null
        answer?.complete(code)
        answer = null
    }

    fun show() {
        isShown = true
    }

    fun hide() {
        isShown = false
        reply(null)
    }
}

/**
 * Reads the session's captcha through the backend, fetching a new one while the reader is not sure,
 * at most three times; past that, or when the backend reads nothing, the student types it. As the
 * iPhone's `CourseEvaluationCaptchaSolver`.
 */
class EvaluationCaptchaSolver(private val site: EvaluationSite, private val reader: EvaluationBackend) {
    sealed interface Solved {
        data class Code(val code: String) : Solved

        /** The student types the code [image] shows. */
        class Typed(val image: ByteArray) : Solved
    }

    sealed interface Answer {
        data class Code(val code: String) : Answer
        data object Cancelled : Answer
        data object Unavailable : Answer
    }

    /** The code, or an image for the student, or null when no captcha could be fetched. */
    suspend fun solve(): Solved? {
        var image: ByteArray? = null
        repeat(READS) {
            val png = orNull { site.captcha() } ?: return image?.let(Solved::Typed)
            image = png
            val code = try {
                reader.readCaptcha(png, site.signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return Solved.Typed(png)
            }
            if (code != null) return Solved.Code(code)
        }
        return image?.let(Solved::Typed)
    }

    /** For one tap: a code the student types goes through [request], asked only while [owns] still holds. */
    suspend fun code(request: EvaluationCodeRequest, owns: () -> Boolean): Answer {
        val solved = solve()
        if (!owns()) return Answer.Cancelled
        return when (solved) {
            is Solved.Code -> Answer.Code(solved.code)
            is Solved.Typed -> request.ask(solved.image)?.let(Answer::Code) ?: Answer.Cancelled
            null -> Answer.Unavailable
        }
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val READS = 3
    }
}

/** What the code box takes: up to four ASCII digits, nothing else, pasted or typed. */
object CaptchaDigits {
    const val LENGTH = 4

    fun accepts(text: String): Boolean = text.length <= LENGTH && text.all { it in '0'..'9' }
}
