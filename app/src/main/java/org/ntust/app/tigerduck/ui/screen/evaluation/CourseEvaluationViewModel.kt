package org.ntust.app.tigerduck.ui.screen.evaluation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.demo.EvaluationDemo
import org.ntust.app.tigerduck.evaluation.CourseEvaluations
import org.ntust.app.tigerduck.evaluation.EvaluationBackend
import org.ntust.app.tigerduck.evaluation.EvaluationCheck
import org.ntust.app.tigerduck.evaluation.EvaluationClaims
import org.ntust.app.tigerduck.evaluation.EvaluationCourse
import org.ntust.app.tigerduck.evaluation.EvaluationDraft
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import org.ntust.app.tigerduck.evaluation.EvaluationPorts
import org.ntust.app.tigerduck.evaluation.EvaluationReminder
import org.ntust.app.tigerduck.evaluation.EvaluationRulesStore
import org.ntust.app.tigerduck.evaluation.EvaluationSection
import org.ntust.app.tigerduck.evaluation.EvaluationSites
import org.ntust.app.tigerduck.ui.component.RetryWaits
import org.ntust.app.tigerduck.ui.component.retryingTransient
import javax.inject.Inject

/**
 * The course evaluation page ([CourseEvaluationScreen]): the list model, the form opened over it,
 * and the page's own read state for its status dot. As the iPhone's `CourseEvaluationView`. A read
 * runs on the view model's scope, so leaving the page for a moment does not end it as a failure.
 */
@HiltViewModel
class CourseEvaluationViewModel @Inject constructor(
    private val authService: AuthService,
    private val sessions: AccountSessions,
    private val reminder: EvaluationReminder,
    memory: EvaluationMemory,
    claims: EvaluationClaims,
    backend: EvaluationBackend,
    sites: EvaluationSites,
    rules: EvaluationRulesStore,
    demo: EvaluationDemo,
) : ViewModel() {

    val model = CourseEvaluations(
        EvaluationPorts(
            reminder = reminder,
            claims = claims,
            memory = memory,
            captchaReader = backend,
            sites = sites::site,
            demoList = demo::list,
            demoForm = demo::form,
            layoutsKnown = { term -> !rules.current().rules.form.layouts[term.raw].isNullOrEmpty() },
            retrying = { read -> retryingTransient { read() } },
            sleep = { delay(it) },
        ),
    )

    val isLoggedIn: StateFlow<Boolean> = authService.authState
    val check: StateFlow<EvaluationCheck?> = memory.check
    val claimed: StateFlow<Set<String>> = claims.courses

    private val _isReading = MutableStateFlow(false)
    val isReading: StateFlow<Boolean> = _isReading.asStateFlow()

    private val _readFailed = MutableStateFlow(false)
    val readFailed: StateFlow<Boolean> = _readFailed.asStateFlow()

    private val _draft = MutableStateFlow<EvaluationDraft?>(null)

    /** The form opened over the list, or null. */
    val draft: StateFlow<EvaluationDraft?> = _draft.asStateFlow()

    private var read: Job? = null

    /** A read asked for while a post was under way, which goes once the post is done. */
    private var readOwed = false

    init {
        // A sign-out and sign-in, landing before this runs again, read the next student's list;
        // a form of the student before closes, and their list goes at once, though a post of theirs
        // may hold the claims, and so the next read, a while yet.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sessions.school.changes.drop(1).collect {
                _draft.value = null
                model.leaveAccount()
                _readFailed.value = false
                // A read for the student before lands nothing (CourseEvaluations.owns); the next one starts now.
                read?.cancel()
                load()
            }
        }
        viewModelScope.launch {
            claims.courses.collect { claimed ->
                if (claimed.isEmpty() && readOwed) load()
            }
        }
    }

    /**
     * Reads the list, or joins the read under way. While a post is under way, this one or another
     * page's, nothing is read: a read signs in and sets the site's cookies, which a post must not
     * meet. It is read once the post is done.
     */
    @OptIn(StartsAccountWork::class)
    fun load() {
        if (read?.isActive == true) return
        readOwed = model.isBusy
        if (readOwed) return
        val signIn = sessions.school.current
        _readFailed.value = false
        _isReading.value = true
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val mine = coroutineContext[Job]
            try {
                val succeeded = model.load(authService.storedStudentId, authService.storedPassword, signIn)
                if (read === mine) _readFailed.value = !succeeded
            } finally {
                // A read an account change cancelled leaves the next one's state alone.
                if (read === mine) _isReading.value = false
            }
        }
        read = job
        job.start()
    }

    fun refresh() {
        RetryWaits.hurry()
        load()
    }

    fun fillAll(section: EvaluationSection) {
        viewModelScope.launch { model.fillAll(section) }
    }

    fun open(course: EvaluationCourse) {
        val draft = EvaluationDraft(course, model)
        _draft.value = draft
        load(draft)
    }

    /** Reads [draft]'s form, as it opens and again from its Retry. */
    fun load(draft: EvaluationDraft) {
        viewModelScope.launch { draft.load() }
    }

    fun close() {
        _draft.value = null
    }

    /** Sends the form once; the page closes when the course is done or left for the student. */
    fun send(draft: EvaluationDraft) {
        viewModelScope.launch { if (draft.send() && _draft.value === draft) _draft.value = null }
    }

    fun newCaptchaImage(draft: EvaluationDraft) {
        viewModelScope.launch { draft.newCaptchaImage() }
    }

    fun newPromptImage() {
        viewModelScope.launch { model.newPromptImage() }
    }

    /** The page on screen: no automatic check reads the list meanwhile, and one tap may ask for a code. */
    fun appeared() {
        model.codeRequest.show()
        reminder.screenAppeared()
    }

    fun disappeared() {
        model.codeRequest.hide()
        reminder.screenDisappeared()
    }
}
