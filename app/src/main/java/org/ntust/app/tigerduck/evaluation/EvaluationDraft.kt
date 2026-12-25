package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.network.isOffline

/**
 * One course's form page: the form read, the student's answers, and the one post. As the iPhone's
 * `CourseEvaluationDraft`. Main-thread confined, as its page is.
 */
class EvaluationDraft(val course: EvaluationCourse, private val owner: CourseEvaluations) {
    sealed interface Phase {
        data object Loading : Phase
        data class Ready(val form: EvaluationForm) : Phase
        data object Failed : Phase
    }

    data class State(
        val phase: Phase = Phase.Loading,
        val answers: EvaluationAnswers = EvaluationAnswers(),
        val isSending: Boolean = false,
        /** Shown once the backend could not read the captcha: the student types it. */
        val captchaImage: ByteArray? = null,
        val captchaCode: String = "",
        /** The last send never left: this phone could not save that it was about to. */
        val notSent: Boolean = false,
        /** Why the last send sent nothing: no captcha came. The answers stay for another send. */
        val sendFailure: SendFailure? = null,
        /** A new captcha image is being read: its code is cleared at once, and is the new image's to type. */
        val renewing: Boolean = false,
    ) {
        /**
         * Whether the captcha's code can be typed and a new image asked for: not while one is read,
         * nor from Send's tap until the send is over, which has read the code it sends.
         */
        val captchaEditable: Boolean get() = !isSending && !renewing

        val form: EvaluationForm? get() = (phase as? Phase.Ready)?.form

        val canSend: Boolean
            get() {
                val form = form ?: return false
                return captchaEditable && form.isComplete(answers) && (captchaImage == null || captchaCode.length == CaptchaDigits.LENGTH)
            }

        val canFillBest: Boolean get() = form?.hasBestAnswers == true

        /** Whether the wand would change an answer the student already chose or typed: it asks first then. */
        val fillBestReplacesAnswers: Boolean get() = bestAnswers?.let(answers::isReplacedBy) == true

        /** The best answers, and `無` (`None` on an English form) in each comment box, on a known form. */
        internal val bestAnswers: EvaluationAnswers?
            get() = form?.let { it.bestAnswers(if (it.isEnglish) "None" else "無", answers) }
    }

    /** Why no captcha came, so nothing was sent. */
    enum class SendFailure { OFFLINE, NOT_LOADED }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The site the form was opened for; a post goes only to it. */
    private var site: EvaluationSite? = null

    /**
     * Held by a captcha read and by a send. A read replaces the school's code: Send is off while one
     * runs ([State.renewing]), a send that got past that waits for it and then sends no code typed
     * for the image it replaced, and no read starts during a send.
     */
    private val captchaTurn = Mutex()

    suspend fun load() {
        if (_state.value.form != null) return
        _state.update { it.copy(phase = Phase.Loading) }
        val site = owner.site
        if (site == null) {
            _state.update { it.copy(phase = if (owner.inDemo) Phase.Ready(owner.ports.demoForm(course)) else Phase.Failed) }
            return
        }
        this.site = site
        val current = owner.list
        val form = current?.let { list -> orNull { owner.ports.reminder.form(course, list, site) } }
        _state.update { it.copy(phase = if (form != null && owner.owns(site)) Phase.Ready(form) else Phase.Failed) }
    }

    fun answer(change: (EvaluationAnswers) -> EvaluationAnswers) = _state.update { it.copy(answers = change(it.answers)) }

    fun dismissNotSent() = _state.update { it.copy(notSent = false) }

    fun dismissSendFailure() = _state.update { it.copy(sendFailure = null) }

    /** The code the student types; none while a new image is read or a send is under way ([State.captchaEditable]). */
    fun typeCode(code: String) {
        if (_state.value.captchaEditable && CaptchaDigits.accepts(code)) _state.update { it.copy(captchaCode = code) }
    }

    /** Fills [State.bestAnswers]. The page asks first when that replaces answers ([State.fillBestReplacesAnswers]). */
    fun fillBest() = _state.update { state -> state.bestAnswers?.let { state.copy(answers = it) } ?: state }

    /**
     * Sends the answers once. True when the course is done or left for the student and the page can
     * close; false while a typed code is still needed, or when nothing was sent ([State.notSent],
     * [State.sendFailure]).
     */
    suspend fun send(): Boolean {
        val form = _state.value.form
        if (form == null || !_state.value.canSend || !owner.hold(course.courseNo)) return false
        _state.update { it.copy(isSending = true, notSent = false, sendFailure = null) }
        try {
            val site = site
            if (site == null) {
                if (owner.inDemo) owner.markDoneInDemo(course.courseNo)
                return true
            }
            return captchaTurn.withLock {
                // Read once a captcha read under way has ended: a new image it brought is yet to be typed.
                val typed = _state.value.captchaImage?.let { _state.value.captchaCode }
                if (typed != null && typed.length != CaptchaDigits.LENGTH) return@withLock false
                owner.ports.reminder.posting { posting -> post(site, form, typed, posting) }
            }
        } finally {
            _state.update { it.copy(isSending = false) }
            owner.release(course.courseNo)
        }
    }

    /** [typed], the code the student typed for the image shown, or null while the backend reads it. */
    private suspend fun post(site: EvaluationSite, form: EvaluationForm, typed: String?, posting: EvaluationReminder.Posting): Boolean {
        if (!owner.owns(site)) return true
        val before = orNull { posting.list(form.term, site) }
        if (!owner.owns(site)) return true
        if (before == null) {
            owner.markNeedsHand(course.courseNo)
            return true
        }
        owner.apply(before)
        if (!owner.isPending(course.courseNo, before)) return true
        var code: String? = null
        if (form.hasCaptcha) {
            if (typed != null) {
                code = typed
            } else {
                val solved = try {
                    EvaluationCaptchaSolver(site, owner.ports.captchaReader).solve()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!owner.owns(site)) return true
                    _state.update { it.copy(sendFailure = if (isOffline(e)) SendFailure.OFFLINE else SendFailure.NOT_LOADED) }
                    return false
                }
                if (!owner.owns(site)) return true
                when (solved) {
                    is EvaluationCaptchaSolver.Solved.Code -> code = solved.code
                    is EvaluationCaptchaSolver.Solved.Typed -> {
                        // The backend could not read it: the student types it, and sends again.
                        _state.update { it.copy(captchaImage = solved.image) }
                        return false
                    }
                }
            }
        }
        val body = if (owner.owns(site)) form.body(_state.value.answers, code) else null
        if (body == null) return false
        val answer = posting.submit(body, form, before, site)
        if (!owner.owns(site)) return true
        answer.list?.let(owner::apply)
        return when (val outcome = answer.outcome) {
            EvaluationOutcome.Accepted -> true
            is EvaluationOutcome.Rejected -> if (outcome.captcha) {
                // The code refused goes as the new image's read starts.
                _state.update { it.copy(captchaCode = "") }
                val image = orNull { site.captcha() }
                _state.update { it.copy(captchaImage = image) }
                if (image == null && owner.owns(site)) owner.markNeedsHand(course.courseNo)
                image == null
            } else {
                owner.markNeedsHand(course.courseNo)
                true
            }
            EvaluationOutcome.Unknown -> {
                owner.markNeedsHand(course.courseNo)
                true
            }
            // Nothing left the phone: the form stays open with its answers, to send again, and says
            // so while its student's sign-in stands.
            EvaluationOutcome.NotSent -> {
                if (owner.owns(site)) _state.update { it.copy(notSent = true) }
                false
            }
        }
    }

    /**
     * A new captcha for the student to type; none while a send or another read is under way. The
     * code goes as the read starts, and nothing is typed or sent until it ends ([State.renewing]).
     */
    suspend fun newCaptchaImage() {
        val site = site ?: return
        if (!owner.owns(site) || !captchaTurn.tryLock()) return
        try {
            _state.update { it.copy(renewing = true, captchaCode = "") }
            val image = orNull { site.captcha() } ?: return
            // Shown before a send waiting for this read goes on.
            if (owner.owns(site)) _state.update { it.copy(captchaImage = image) }
        } finally {
            _state.update { it.copy(renewing = false) }
            captchaTurn.unlock()
        }
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
