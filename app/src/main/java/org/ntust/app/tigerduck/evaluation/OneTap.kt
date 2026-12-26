package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException

/**
 * One tap's run over a section's pending courses, as the iPhone's `CourseEvaluations.fillAll`:
 *
 * 1. the list read again, and each still pending course's form opened;
 * 2. only a form whose every question and scale the rules know is posted; the rest are left;
 * 3. the captcha read once (typed by the student when the backend cannot read it), and the list
 *    read again, since typing can take long enough for a course to be done in a browser meanwhile;
 * 4. each course posted once and confirmed on the list after it before the next; a course done
 *    elsewhere meanwhile, or marked unsure, is skipped. A captcha refused is read again at most
 *    twice; any other refusal leaves the course for the student, and an unclear outcome stops the
 *    run, leaving the course unsure and never sending it again by itself. A post that never left,
 *    its unsure mark refused by the disk, stops the run too, the course and the rest left pending.
 *
 * Whatever is left is marked for the student, with how many were sent.
 */
internal class OneTap(
    private val owner: CourseEvaluations,
    private val site: EvaluationSite,
    private val term: EvaluationTerm,
    private val claimed: Set<String>,
    /** The post this run is, which its reads and sends go through. */
    private val posting: EvaluationReminder.Posting,
) {
    private val ports = owner.ports
    private var sent = 0
    private val leftOver = mutableSetOf<String>()
    private var stopped = false

    suspend fun run(targets: List<EvaluationCourse>) {
        try {
            post(targets)
        } finally {
            if (owner.owns(site)) owner.leaveForStudent(leftOver, if (leftOver.isNotEmpty() && !stopped) sent else null)
        }
    }

    private suspend fun post(targets: List<EvaluationCourse>) {
        var current = read() ?: return leave(claimed)
        // Unsure is read again by apply: another list may have posted since this one showed.
        val pending = targets.filter { owner.isPending(it.courseNo, current) && it.courseNo !in owner.state.value.unsure }
        val forms = site.forms(pending, current)
        if (!owner.owns(site)) return
        val ready = pending.filter { forms[it.courseNo]?.hasBestAnswers == true }
        val readyNos = ready.map { it.courseNo }.toSet()
        leftOver += pending.map { it.courseNo }.toSet() - readyNos
        ports.claims.release(claimed - readyNos)
        if (ready.isEmpty()) return
        var code: String? = null
        if (ready.any { forms[it.courseNo]?.hasCaptcha == true }) {
            when (val answer = captcha()) {
                is EvaluationCaptchaSolver.Answer.Code -> code = answer.code
                EvaluationCaptchaSolver.Answer.Cancelled -> return run { stopped = true }
                EvaluationCaptchaSolver.Answer.Unavailable -> return leave(readyNos)
            }
        }
        current = read() ?: return leave(readyNos)
        postEach(ArrayDeque(ready), forms, current, code)
    }

    private suspend fun postEach(queue: ArrayDeque<EvaluationCourse>, forms: Map<String, EvaluationForm>, first: EvaluationList, firstCode: String?) {
        var current = first
        var code = firstCode
        var captchaRetries = 0
        while (true) {
            val course = queue.firstOrNull() ?: return
            val form = forms[course.courseNo] ?: return
            val body = if (owner.owns(site)) form.body(form.bestAnswers(comment = ""), code) else null
            if (body == null) return leave(queue.map { it.courseNo })
            // Done elsewhere since the batch began, such as in a browser.
            if (!owner.isPending(course.courseNo, current) || course.courseNo in owner.state.value.unsure) {
                ports.claims.release(listOf(course.courseNo))
                queue.removeFirst()
                continue
            }
            val answer = posting.submit(body, form, current, site)
            if (!owner.owns(site)) return
            answer.list?.let {
                current = it
                owner.apply(it)
            }
            when (val outcome = answer.outcome) {
                EvaluationOutcome.Accepted -> {
                    sent++
                    ports.claims.release(listOf(course.courseNo))
                    queue.removeFirst()
                }
                is EvaluationOutcome.Rejected -> if (outcome.captcha) {
                    captchaRetries++
                    val next = if (captchaRetries <= MAX_CAPTCHA_RETRIES) captcha() as? EvaluationCaptchaSolver.Answer.Code else null
                    val read = next?.let { read() }
                    if (read == null) return leave(queue.map { it.courseNo })
                    code = next.code
                    current = read
                } else {
                    leftOver += course.courseNo
                    ports.claims.release(listOf(course.courseNo))
                    queue.removeFirst()
                }
                EvaluationOutcome.Unknown -> return leave(queue.map { it.courseNo })
                // Nothing left the phone: the course and the rest stay pending, and the page says why.
                EvaluationOutcome.NotSent -> return run {
                    stopped = true
                    owner.showNotSent(site)
                }
            }
        }
    }

    /** Leaves [courseNos] for the student, and ends the run where it is called from. */
    private fun leave(courseNos: Collection<String>) {
        leftOver += courseNos
    }

    /** The list read and shown, or null when it failed or the page no longer belongs to the site's student. */
    private suspend fun read(): EvaluationList? {
        val list = try {
            posting.list(term, site)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (list == null || !owner.owns(site)) return null
        owner.apply(list)
        return list
    }

    private suspend fun captcha(): EvaluationCaptchaSolver.Answer =
        EvaluationCaptchaSolver(site, ports.captchaReader).code(owner.codeRequest) { owner.owns(site) }

    private companion object {
        const val MAX_CAPTCHA_RETRIES = 2
    }
}
