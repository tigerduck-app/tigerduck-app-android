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
 * `CourseEvaluationCodeRequest`. Each prompt starts with an empty box; a new image's read empties it
 * at once, and nothing is typed or sent until the image has come. Send closes the prompt, so its
 * button is gone until the run asks again, as for a refused code.
 */
class EvaluationCodeRequest {
    private val _prompt = MutableStateFlow<ByteArray?>(null)

    /** The captcha's image while a code is asked, else null. */
    val prompt: StateFlow<ByteArray?> = _prompt.asStateFlow()

    private val _renewing = MutableStateFlow(false)

    /**
     * Whether a new image is being read for the prompt. That read replaces the code at the school,
     * so a code typed from the image still shown is not taken meanwhile: the prompt waits for the
     * new image and its code.
     */
    val renewing: StateFlow<Boolean> = _renewing.asStateFlow()

    private val _code = MutableStateFlow("")

    /** The code typed for the image shown. */
    val code: StateFlow<String> = _code.asStateFlow()

    /** Types [code] into the prompt shown; not while a new image is read. */
    fun type(code: String) {
        synchronized(this) {
            if (_prompt.value != null && !_renewing.value && CaptchaDigits.accepts(code)) _code.value = code
        }
    }

    /** Whether the code typed can be sent: four digits, for the image shown. */
    val canSend: Boolean get() = !_renewing.value && _code.value.length == CaptchaDigits.LENGTH

    /** Sends the code typed, once [canSend]. */
    fun send() {
        if (canSend) reply(_code.value)
    }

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
            _code.value = ""
            _prompt.value = image
        }
        return mine.await()
    }

    /** Starts reading a new image for the prompt shown; false while none is shown or one is read already. */
    fun beginNewImage(): Boolean = synchronized(this) {
        if (_prompt.value == null || _renewing.value) return false
        _renewing.value = true
        // The code typed is the old image's: it goes now, not once the new one has come.
        _code.value = ""
        true
    }

    /** Ends that read: [image], when it came, replaces the one shown, the old code no longer good. */
    fun endNewImage(image: ByteArray?) = synchronized(this) {
        if (image != null && _prompt.value != null) _prompt.value = image
        _renewing.value = false
    }

    /** The student's code, or null to stop. A code while a new image is read is for the one it replaces, and is not taken. */
    fun reply(code: String?) {
        synchronized(this) {
            if (code != null && _renewing.value) return
            _prompt.value = null
            _code.value = ""
            answer?.complete(code)
            answer = null
        }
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

    /** The code, or an image for the student. Throws when not even the first image came. */
    suspend fun solve(): Solved {
        var image = site.captcha()
        repeat(READS) { read ->
            val code = try {
                reader.readCaptcha(image, site.signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return Solved.Typed(image)
            }
            if (code != null) return Solved.Code(code)
            if (read < READS - 1) image = orNull { site.captcha() } ?: return Solved.Typed(image)
        }
        return Solved.Typed(image)
    }

    /** For one tap: a code the student types goes through [request], asked only while [owns] still holds. */
    suspend fun code(request: EvaluationCodeRequest, owns: () -> Boolean): Answer {
        val solved = orNull { solve() }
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
