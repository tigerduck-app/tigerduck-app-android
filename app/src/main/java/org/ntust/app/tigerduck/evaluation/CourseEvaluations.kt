package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.shared.account.SignIn

/** What the evaluation page's list model works with, the app's in the app and fakes in tests. */
class EvaluationPorts(
    val reminder: EvaluationReminder,
    val claims: EvaluationClaims,
    val memory: EvaluationMemory,
    val captchaReader: EvaluationBackend,
    val sites: (studentId: String, password: String, signIn: SignIn) -> EvaluationSite,
    /** The demo's list with the courses given done, or null while the account is not the demo. */
    val demoList: (done: Set<String>) -> EvaluationList?,
    val demoForm: (EvaluationCourse) -> EvaluationForm,
    /** Whether the rules give [EvaluationTerm] any layout: one tap fills no form of a term without. */
    val layoutsKnown: (EvaluationTerm) -> Boolean,
    /** The page's read, asked again while it fails for a moment ([org.ntust.app.tigerduck.ui.component.retryingTransient]). */
    val retrying: suspend (suspend () -> EvaluationList?) -> EvaluationList?,
    val sleep: suspend (Long) -> Unit,
)

/**
 * The course evaluation page's list: the term's courses by section, each course's state, and one
 * tap ([fillAll]). As the iPhone's `CourseEvaluations`. Main-thread confined, as its page is.
 */
class CourseEvaluations(internal val ports: EvaluationPorts) {
    sealed interface Phase {
        data object Idle : Phase
        data object Loading : Phase
        data class Open(val list: EvaluationList) : Phase
        data object Closed : Phase
        data object Failed : Phase
    }

    enum class RowState { DONE, WITHDRAWN, PENDING, NEEDS_HAND, SENDING }

    data class State(
        val phase: Phase = Phase.Idle,
        val needsHand: Set<String> = emptySet(),
        val unsure: Set<String> = emptySet(),
        /** How many one tap sent, once it left courses for the student; null when there is nothing to say. */
        val batchSent: Int? = null,
        /** One tap stopped at a post that never left: this phone could not save that it was about to. */
        val notSent: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val codeRequest = EvaluationCodeRequest()

    private var source: EvaluationSite? = null
    private var demo = false
    private var studentId: String? = null
    private var demoDone: Set<String> = emptySet()

    /**
     * How many lists [apply] has shown. The page's read shows its list only if none was shown since
     * it began: one that began before a post, and ends after a retry's wait, must not replace the
     * newer lists the post showed.
     */
    private var shown = 0L

    val site: EvaluationSite? get() = source

    val inDemo: Boolean get() = demo

    val list: EvaluationList? get() = (_state.value.phase as? Phase.Open)?.list

    val isBusy: Boolean get() = ports.claims.courses.value.isNotEmpty()

    fun courses(section: EvaluationSection): List<EvaluationCourse> = list?.courses?.filter { it.section == section }.orEmpty()

    fun state(course: EvaluationCourse): RowState = when {
        course.isDone -> RowState.DONE
        course.isWithdrawn -> RowState.WITHDRAWN
        course.courseNo in ports.claims.courses.value -> RowState.SENDING
        course.courseNo in _state.value.needsHand || course.courseNo in _state.value.unsure -> RowState.NEEDS_HAND
        else -> RowState.PENDING
    }

    fun fillable(section: EvaluationSection): List<EvaluationCourse> {
        val term = list?.term ?: return emptyList()
        if (!ports.layoutsKnown(term)) return emptyList()
        return courses(section).filter { state(it) == RowState.PENDING }
    }

    /**
     * Reads the list for [studentId]; null credentials mean no stored sign-in. False when the read
     * failed, so the page can show it while it keeps the list it has. Nothing is read while a post
     * is under way ([isBusy]); a post waits for a read under way ([EvaluationReminder.posting]), and
     * a list shown meanwhile is newer than this read's, which then shows nothing.
     */
    suspend fun load(studentId: String?, password: String?, signIn: SignIn): Boolean {
        if (studentId == null || password == null) {
            reset(null)
            return true
        }
        reset(studentId)
        if (source?.signIn?.isCurrent == false) codeRequest.reply(null)
        ports.demoList(demoDone)?.let { demoList ->
            demo = true
            source = null
            _state.update { it.copy(phase = Phase.Open(demoList)) }
            return true
        }
        // A read signs in, sets the language cookie and may drop the service's cookies: none goes
        // out under a post. The page reads again once the post is done.
        if (isBusy) return true
        val site = ports.sites(studentId, password, signIn)
        source = site
        if (list == null) _state.update { it.copy(phase = Phase.Loading) }
        val seen = shown
        return try {
            val opened = ports.retrying { ports.reminder.openList(site) }
            if (owns(site) && shown == seen) {
                if (opened != null) apply(opened) else _state.update { it.copy(phase = Phase.Closed) }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (owns(site) && list == null) _state.update { it.copy(phase = Phase.Failed) }
            !owns(site)
        }
    }

    /**
     * Forgets what the page shows, at once, as the account changes. A post of the account before may
     * hold its claims a while yet, and no read starts until it ends, but its list must not stay on
     * the next student's page. The post lands nothing here, as its sign-in ended ([owns]), and one
     * tap's code request is answered with nothing, so its run lets go.
     */
    fun leaveAccount() = clear(null)

    fun apply(list: EvaluationList) {
        shown++
        source?.signIn?.let { ports.memory.settleUnsure(list, it) }
        val done = list.courses.filter { it.isDone }.map { it.courseNo }.toSet()
        _state.update { it.copy(phase = Phase.Open(list), needsHand = it.needsHand - done, unsure = ports.memory.unsure.value) }
    }

    fun markNeedsHand(courseNo: String) {
        _state.update { it.copy(needsHand = it.needsHand + courseNo, unsure = ports.memory.unsure.value) }
    }

    internal fun leaveForStudent(courseNos: Set<String>, sent: Int?) {
        _state.update { it.copy(needsHand = it.needsHand + courseNos, unsure = ports.memory.unsure.value, batchSent = sent ?: it.batchSent) }
    }

    fun dismissBatchResult() = _state.update { it.copy(batchSent = null) }

    /** Says one tap's post never left, on the page of [site]'s student alone, while their sign-in stands. */
    internal fun showNotSent(site: EvaluationSite) {
        if (owns(site)) _state.update { it.copy(notSent = true) }
    }

    fun dismissNotSent() = _state.update { it.copy(notSent = false) }

    fun markDoneInDemo(courseNo: String) {
        demoDone = demoDone + courseNo
        ports.demoList(demoDone)?.let { list -> _state.update { it.copy(phase = Phase.Open(list)) } }
    }

    /**
     * Sends every pending course of [section] with the best answers, one after another, each
     * confirmed on the list before the next. A course whose form this app does not know, or whose
     * post is not confirmed, is left for the student.
     */
    suspend fun fillAll(section: EvaluationSection) {
        val targets = fillable(section)
        val term = list?.term
        if (targets.isEmpty() || isBusy || term == null) return
        val claimed = ports.claims.claim(targets.map { it.courseNo })
        try {
            val site = source
            if (site == null) {
                ports.sleep(DEMO_SEND_MS)
                if (demo) targets.forEach { markDoneInDemo(it.courseNo) }
                return
            }
            ports.reminder.posting { posting -> OneTap(this, site, term, claimed, posting).run(targets) }
        } finally {
            ports.claims.release(claimed)
        }
    }

    /** False while any post is under way, from this list or another. */
    fun hold(courseNo: String): Boolean = !isBusy && ports.claims.claim(listOf(courseNo)).isNotEmpty()

    fun release(courseNo: String) = ports.claims.release(listOf(courseNo))

    fun owns(site: EvaluationSite): Boolean = site.signIn.isCurrent && studentId == site.studentId

    fun isPending(courseNo: String, list: EvaluationList): Boolean = list.courses.any { it.courseNo == courseNo && it.isPending }

    /** A new image for one tap's code prompt; no code is taken until it has come ([EvaluationCodeRequest.renewing]). */
    suspend fun newPromptImage() {
        val site = source ?: return
        if (!codeRequest.beginNewImage()) return
        var image: ByteArray? = null
        try {
            image = site.captcha()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The image shown stays, and its code may still be good; a code refused is asked again.
        } finally {
            codeRequest.endNewImage(image)
        }
    }

    private fun reset(studentId: String?) {
        if (studentId != this.studentId) clear(studentId)
    }

    private fun clear(studentId: String?) {
        this.studentId = studentId
        _state.value = State()
        demoDone = emptySet()
        demo = false
        source = null
        codeRequest.reply(null)
    }

    private companion object {
        const val DEMO_SEND_MS = 1_000L
    }
}
