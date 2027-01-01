package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.demo.DemoEvaluations
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/** The list page's model, one tap included, against a school that is a fake: nothing is posted anywhere. */
class CourseEvaluationsTest {

    /** The school as one tap meets it: every post goes into [posted], and [outcomes] answers each in turn. */
    private inner class FakeSite(override val signIn: SignIn, override val studentId: String = "B11015000") : EvaluationSite {
        override val english = false
        var shown = EvaluationFixtures.list()
        val posted = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val outcomes = ArrayDeque<EvaluationOutcome>()
        var captchas = 0
        var opens = 0

        /** While set, a read of the list waits for it, and answers the list as it was when the read began. */
        var readGate: CompletableDeferred<Unit>? = null

        override suspend fun openList(): EvaluationList {
            opens++
            val read = shown
            readGate?.await()
            return read
        }
        override suspend fun list(term: EvaluationTerm) = shown
        override suspend fun form(course: EvaluationCourse, list: EvaluationList) = formA.copy(courseNo = course.courseNo)
        override suspend fun forms(courses: List<EvaluationCourse>, list: EvaluationList) =
            courses.associate { it.courseNo to form(it, list) }

        /** While set, a captcha read waits for it. */
        var captchaGate: CompletableDeferred<Unit>? = null

        /** While set, every captcha read fails with it. */
        var captchaFailure: Exception? = null

        /** While set, a post waits for it, as one out on the network. */
        var postGate: CompletableDeferred<Unit>? = null

        /** Each captcha read's image is a new one, numbered, as the school's session holds only the last. */
        override suspend fun captcha(): ByteArray {
            captchaFailure?.let { throw it }
            captchas++
            val image = byteArrayOf(captchas.toByte())
            captchaGate?.await()
            return image
        }

        override suspend fun submit(body: String, form: EvaluationForm, before: EvaluationList): SubmitAnswer {
            postGate?.await()
            val outcome = outcomes.removeFirstOrNull() ?: EvaluationOutcome.Accepted
            // The site sends nothing when the course's mark did not reach disk.
            if (outcome == EvaluationOutcome.NotSent) return SubmitAnswer(outcome, null, 0L)
            posted += form.courseNo
            bodies += body
            if (outcome == EvaluationOutcome.Accepted) {
                shown = shown.copy(courses = shown.courses.map { if (it.courseNo == form.courseNo) it.copy(isDone = true, opening = null) else it })
            }
            return SubmitAnswer(outcome, shown, 0L)
        }
    }

    private class Reader(var code: String? = "1234") : EvaluationBackend {
        override suspend fun readCaptcha(png: ByteArray, signIn: SignIn) = code
        override suspend fun rules(base: String, etag: String?): RulesAnswer = error("not here")
        override suspend fun report(report: EvaluationReport, signIn: SignIn) = error("not here")
    }

    private val formA = EvaluationFixtures.form("CourseEvaluationFormA")
    private val series = SignInSeries()
    private val memory = EvaluationMemory(JvmContext())
    private val claims = EvaluationClaims()
    private val reader = Reader()
    private var site = FakeSite(series.current)
    private var demo: DemoEvaluations? = null

    /** While set, the page's read hands its list back only once it completes, as a retry's wait can hold it. */
    private var handBack: CompletableDeferred<Unit>? = null

    private fun TestScope.model(): CourseEvaluations {
        val reminder = EvaluationReminder(
            memory, claims, credentials = { null }, sites = { _, _, _ -> site }, mayStart = { true }, inDemo = { false },
            online = { true }, scope = backgroundScope,
        )
        return CourseEvaluations(
            EvaluationPorts(
                reminder = reminder, claims = claims, memory = memory, captchaReader = reader, sites = { _, _, _ -> site },
                demoList = { done -> demo?.list(done) }, demoForm = { demo!!.form(it) }, layoutsKnown = { true },
                retrying = { read -> read().also { handBack?.await() } }, sleep = {},
            ),
        )
    }

    private suspend fun CourseEvaluations.loaded() = also { load("B11015000", "not-a-password", series.current) }

    @Test
    fun `one tap posts every pending course of the section once, each confirmed before the next`() = runTest {
        val model = model().loaded()
        assertEquals(9, model.fillable(EvaluationSection.GENERAL).size)
        model.fillAll(EvaluationSection.GENERAL)
        assertEquals(EvaluationFixtures.list().courses.map { it.courseNo }, site.posted)
        assertTrue(model.courses(EvaluationSection.GENERAL).all { it.isDone })
        assertNull(model.state.value.batchSent)
        assertFalse(model.isBusy)
        assertEquals(1, site.captchas)
    }

    @Test
    fun `an unclear outcome stops one tap, and the rest are left for the student`() = runTest {
        val model = model().loaded()
        site.outcomes += EvaluationOutcome.Accepted
        site.outcomes += EvaluationOutcome.Unknown
        model.fillAll(EvaluationSection.GENERAL)
        assertEquals(2, site.posted.size)
        assertEquals(1, model.state.value.batchSent)
        val left = model.courses(EvaluationSection.GENERAL).filter { !it.isDone }
        assertEquals(8, left.size)
        assertTrue(left.all { model.state(it) == CourseEvaluations.RowState.NEEDS_HAND })
        assertFalse(model.isBusy)
    }

    @Test
    fun `a post that never left, its mark refused by the disk, stops one tap and leaves the rest pending`() = runTest {
        val model = model().loaded()
        site.outcomes += EvaluationOutcome.Accepted
        site.outcomes += EvaluationOutcome.NotSent
        model.fillAll(EvaluationSection.GENERAL)
        assertEquals(1, site.posted.size)
        val left = model.courses(EvaluationSection.GENERAL).filter { !it.isDone }
        assertEquals(8, left.size)
        // Nothing unclear happened: they are pending as before, for one tap or the student to send again.
        assertTrue(left.all { model.state(it) == CourseEvaluations.RowState.PENDING })
        assertTrue(model.state.value.notSent)
        assertNull(model.state.value.batchSent)
        assertFalse(model.isBusy)
        model.dismissNotSent()
        assertFalse(model.state.value.notSent)
    }

    @Test
    fun `a sign-out as one tap posts shows no not-sent dialog, on the page or after it is cleared`() = runTest {
        val model = model().loaded()
        site.outcomes += EvaluationOutcome.NotSent
        val sending = CompletableDeferred<Unit>().also { site.postGate = it }
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        series.end()
        sending.complete(Unit)
        run.await()
        assertFalse(model.state.value.notSent)
        // Nor can a run whose sign-in ended raise it, from wherever it is asked.
        model.showNotSent(site)
        assertFalse(model.state.value.notSent)
    }

    @Test
    fun `a sign-out as a send goes shows no not-sent dialog on its form`() = runTest {
        val model = model().loaded()
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        draft.load()
        draft.fillBest()
        site.outcomes += EvaluationOutcome.NotSent
        val sending = CompletableDeferred<Unit>().also { site.postGate = it }
        val send = async { draft.send() }
        runCurrent()
        series.end()
        sending.complete(Unit)
        send.await()
        assertFalse(draft.state.value.notSent)
    }

    @Test
    fun `a send whose mark the disk refused keeps the form and its answers open, and says nothing was sent`() = runTest {
        val model = model().loaded()
        val course = model.fillable(EvaluationSection.GENERAL).first()
        site.outcomes += EvaluationOutcome.NotSent
        val draft = EvaluationDraft(course, model)
        draft.load()
        draft.fillBest()
        val answers = draft.state.value.answers
        assertFalse(draft.send())
        assertTrue(site.posted.isEmpty())
        assertTrue(draft.state.value.notSent)
        assertEquals(answers, draft.state.value.answers)
        assertEquals(CourseEvaluations.RowState.PENDING, model.state(course))
        assertFalse(model.isBusy)
        draft.dismissNotSent()
        assertFalse(draft.state.value.notSent)
        assertTrue(draft.send())
        assertEquals(listOf(course.courseNo), site.posted)
    }

    @Test
    fun `a send whose first captcha never comes sends nothing, says why, and keeps the form for another send`() = runTest {
        val failures = listOf(
            CourseEvaluationError.InvalidResponse() to EvaluationDraft.SendFailure.NOT_LOADED,
            java.net.UnknownHostException("no name") to EvaluationDraft.SendFailure.OFFLINE,
        )
        val model = model().loaded()
        val course = model.fillable(EvaluationSection.GENERAL).first()
        val draft = EvaluationDraft(course, model)
        draft.load()
        draft.fillBest()
        val answers = draft.state.value.answers
        for ((failure, said) in failures) {
            site.captchaFailure = failure
            assertFalse(draft.send())
            assertEquals(said, draft.state.value.sendFailure)
            assertEquals(answers, draft.state.value.answers)
            assertNull(draft.state.value.captchaImage)
            assertTrue(draft.state.value.canSend)
            assertFalse(model.isBusy)
            assertTrue(site.posted.isEmpty())
            draft.dismissSendFailure()
            assertNull(draft.state.value.sendFailure)
        }
        site.captchaFailure = null
        assertTrue(draft.send())
        assertEquals(listOf(course.courseNo), site.posted)
    }

    @Test
    fun `a sign-out as the first captcha fails says nothing on the form`() = runTest {
        val model = model().loaded()
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        draft.load()
        draft.fillBest()
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val send = async { draft.send() }
        runCurrent()
        series.end()
        reading.completeExceptionally(CourseEvaluationError.InvalidResponse())
        assertTrue(send.await())
        assertNull(draft.state.value.sendFailure)
    }

    @Test
    fun `a captcha refused is read again at most twice`() = runTest {
        val model = model().loaded()
        repeat(3) { site.outcomes += EvaluationOutcome.Rejected(captcha = true) }
        model.fillAll(EvaluationSection.GENERAL)
        assertEquals(3, site.posted.size)
        assertEquals(setOf("CC9901101"), site.posted.toSet())
        assertEquals(0, model.state.value.batchSent)
    }

    @Test
    fun `a captcha the backend cannot read is asked of the student, and a cancel stops one tap with nothing to report`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        assertTrue(model.codeRequest.prompt.value != null)
        model.codeRequest.reply(null)
        run.await()
        assertTrue(site.posted.isEmpty())
        assertNull(model.state.value.batchSent)
        assertFalse(model.isBusy)
    }

    @Test
    fun `a course posted with no known outcome is held from one tap until the list shows it done`() = runTest {
        memory.markUnsure("CC9901101", series.current)
        val model = model().loaded()
        val course = model.courses(EvaluationSection.GENERAL).first()
        assertEquals(CourseEvaluations.RowState.NEEDS_HAND, model.state(course))
        model.fillAll(EvaluationSection.GENERAL)
        assertFalse("CC9901101" in site.posted)
        assertEquals(8, site.posted.size)
    }

    @Test
    fun `a load while a post is under way reads nothing, and the next one reads again`() = runTest {
        val model = model().loaded()
        assertEquals(1, site.opens)
        val first = model.fillable(EvaluationSection.GENERAL).first()
        assertTrue(model.hold(first.courseNo))
        assertTrue(model.load("B11015000", "not-a-password", series.current))
        assertEquals(1, site.opens)
        model.release(first.courseNo)
        model.load("B11015000", "not-a-password", series.current)
        assertEquals(2, site.opens)
    }

    @Test
    fun `a refresh under way holds one tap until it ends`() = runTest {
        val model = model().loaded()
        val read = CompletableDeferred<Unit>().also { site.readGate = it }
        val refresh = async { model.load("B11015000", "not-a-password", series.current) }
        runCurrent()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        assertTrue("no post beside a read", site.posted.isEmpty())
        read.complete(Unit)
        refresh.await()
        run.await()
        assertEquals(9, site.posted.size)
        assertTrue(model.courses(EvaluationSection.GENERAL).all { it.isDone })
    }

    @Test
    fun `a list read before a post never replaces the one the post showed`() = runTest {
        val model = model().loaded()
        val late = CompletableDeferred<Unit>().also { handBack = it }
        // The read is done, its list not yet shown, when one tap begins.
        val refresh = async { model.load("B11015000", "not-a-password", series.current) }
        runCurrent()
        handBack = null
        model.fillAll(EvaluationSection.GENERAL)
        assertEquals(9, site.posted.size)
        late.complete(Unit)
        assertTrue(refresh.await())
        assertTrue(model.courses(EvaluationSection.GENERAL).all { it.isDone })
    }

    @Test
    fun `an account change clears the page at once, and a post of the account before lands nothing on it`() = runTest {
        val model = model().loaded()
        val sending = CompletableDeferred<Unit>().also { site.postGate = it }
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        assertTrue(model.isBusy)
        series.end()
        model.leaveAccount()
        assertNull(model.list)
        assertEquals(CourseEvaluations.State(), model.state.value)
        // Its answer comes back after the change, with a list of the student before.
        sending.complete(Unit)
        run.await()
        assertEquals(1, site.posted.size)
        assertEquals(CourseEvaluations.State(), model.state.value)
        assertFalse(model.isBusy)

        series.open()
        site = FakeSite(series.current, studentId = "B11015001")
        model.load("B11015001", "not-a-password", series.current)
        assertEquals(site.shown, model.list)
    }

    @Test
    fun `an account change ends one tap's code request, so the post of the student before lets go`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        assertTrue(model.codeRequest.prompt.value != null)
        series.end()
        model.leaveAccount()
        assertNull(model.codeRequest.prompt.value)
        run.await()
        assertTrue(site.posted.isEmpty())
        assertFalse(model.isBusy)
    }

    /** A draft of the first pending course whose captcha the student types, with [code] typed. */
    private suspend fun typedDraft(model: CourseEvaluations, code: String = "1234"): EvaluationDraft {
        reader.code = null
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        draft.load()
        draft.fillBest()
        assertFalse(draft.send())
        assertTrue(draft.state.value.captchaImage != null)
        draft.typeCode(code)
        assertTrue(draft.state.value.canSend)
        return draft
    }

    @Test
    fun `a send while a captcha read is under way sends nothing, and no code typed for the image it replaced ever goes`() = runTest {
        val model = model().loaded()
        val draft = typedDraft(model)
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val refresh = async { draft.newCaptchaImage() }
        runCurrent()
        val send = async { draft.send() }
        runCurrent()
        assertTrue("no post beside a captcha read", site.posted.isEmpty())
        reading.complete(Unit)
        refresh.await()
        assertFalse(send.await())
        assertTrue(site.posted.isEmpty())
        assertEquals("", draft.state.value.captchaCode)
        assertTrue(draft.state.value.captchaImage.contentEquals(byteArrayOf(site.captchas.toByte())))

        site.captchaGate = null
        draft.typeCode("5678")
        assertTrue(draft.send())
        assertEquals(1, site.posted.size)
    }

    @Test
    fun `a new image clears the form's code at once, and nothing is typed, sent or asked again until it comes`() = runTest {
        val model = model().loaded()
        val draft = typedDraft(model)
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val refresh = async { draft.newCaptchaImage() }
        runCurrent()
        val loading = draft.state.value
        assertEquals("", loading.captchaCode)
        assertTrue(loading.renewing)
        assertFalse(loading.canSend)
        assertFalse(loading.captchaEditable)
        draft.typeCode("5678")
        assertEquals("", draft.state.value.captchaCode)
        reading.complete(Unit)
        refresh.await()
        assertFalse(draft.state.value.renewing)
        assertTrue(draft.state.value.captchaEditable)
        draft.typeCode("5678")
        assertTrue(draft.state.value.canSend)
    }

    @Test
    fun `no captcha read starts and no code is typed while a send is under way`() = runTest {
        val model = model().loaded()
        val draft = typedDraft(model)
        val reads = site.captchas
        val sending = CompletableDeferred<Unit>().also { site.postGate = it }
        val send = async { draft.send() }
        runCurrent()
        assertTrue(draft.state.value.isSending)
        // Send, the new-image button and the box stay off from the tap until the send is over.
        assertFalse(draft.state.value.canSend)
        assertFalse(draft.state.value.captchaEditable)
        draft.newCaptchaImage()
        draft.typeCode("9999")
        assertEquals(reads, site.captchas)
        assertEquals("1234", draft.state.value.captchaCode)
        sending.complete(Unit)
        assertTrue(send.await())
        assertEquals(1, site.posted.size)
    }

    @Test
    fun `a withdrawn course is listed, dimmed and never filled`() = runTest {
        val withdrawn = EvaluationCourse("CC9901199", "", "", EvaluationSection.GENERAL, isDone = false, opening = null)
        val model = model()
        model.apply(EvaluationList(EvaluationTerm.FINAL, listOf(withdrawn), "t"))
        assertEquals(CourseEvaluations.RowState.WITHDRAWN, model.state(withdrawn))
        assertTrue(model.fillable(EvaluationSection.GENERAL).isEmpty())
    }

    @Test
    fun `one post at a time, a course held for its form keeps one tap out until released`() = runTest {
        val model = model().loaded()
        val first = model.fillable(EvaluationSection.GENERAL).first()
        assertTrue(model.hold(first.courseNo))
        assertFalse(model.hold(first.courseNo))
        assertEquals(CourseEvaluations.RowState.SENDING, model.state(first))
        model.fillAll(EvaluationSection.GENERAL)
        assertTrue(site.posted.isEmpty())
        model.release(first.courseNo)
        assertFalse(model.isBusy)
    }

    @Test
    fun `the demo lists made-up courses, and its one tap and its form mark them done on the device alone`() = runTest {
        demo = DemoEvaluations.parse(DEMO, "zh")
        val model = model().loaded()
        assertTrue(model.inDemo)
        assertEquals(3, model.courses(EvaluationSection.GENERAL).size)
        assertEquals(2, model.fillable(EvaluationSection.GENERAL).size)
        val course = model.fillable(EvaluationSection.GENERAL).first()
        val draft = EvaluationDraft(course, model)
        draft.load()
        assertFalse(draft.state.value.canSend)
        assertTrue(draft.state.value.canFillBest)
        draft.fillBest()
        assertTrue(draft.state.value.canSend)
        assertTrue(draft.send())
        assertEquals(CourseEvaluations.RowState.DONE, model.state(model.courses(EvaluationSection.GENERAL).first { it.courseNo == course.courseNo }))
        model.fillAll(EvaluationSection.GENERAL)
        assertTrue(model.courses(EvaluationSection.GENERAL).all { it.isDone })
        assertTrue(site.posted.isEmpty())
    }

    @Test
    fun `the shipped demo has its evaluation in either language`() {
        val shipped = java.io.File("src/main/assets/demo.json").readText()
        for (lang in listOf("zh", "en")) {
            val demo = DemoEvaluations.parse(shipped, lang)!!
            assertEquals(9, demo.courses.size)
            assertEquals(3, demo.courses.count { it.done })
            assertEquals(listOf("BA4409701"), demo.list(emptySet()).courses.filter { it.isWithdrawn }.map { it.courseNo })
            val form = demo.form(demo.list(emptySet()).courses.first())
            assertTrue(form.hasBestAnswers && form.unknown.isEmpty())
        }
    }

    @Test
    fun `one tap takes no code while a new image is read, and goes on with the code typed for the new one`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        assertTrue(model.codeRequest.prompt.value != null)
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val refresh = async { model.newPromptImage() }
        runCurrent()
        assertTrue(model.codeRequest.renewing.value)
        // Typed from the image still shown, which the read under way replaces at the school.
        model.codeRequest.reply("1234")
        runCurrent()
        assertTrue("the prompt waits for the new image's code", model.codeRequest.prompt.value != null)
        assertTrue(site.posted.isEmpty())
        reading.complete(Unit)
        refresh.await()
        assertFalse(model.codeRequest.renewing.value)
        assertTrue(model.codeRequest.prompt.value.contentEquals(byteArrayOf(site.captchas.toByte())))
        model.codeRequest.reply("5678")
        run.await()
        assertEquals(9, site.posted.size)
        assertTrue(site.bodies.all { "5678" in it })
    }

    @Test
    fun `a new prompt image clears the typed code at once, and nothing is typed or sent until it comes`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        model.codeRequest.type("1234")
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val refresh = async { model.newPromptImage() }
        runCurrent()
        assertEquals("", model.codeRequest.code.value)
        model.codeRequest.type("5678")
        model.codeRequest.send()
        runCurrent()
        assertEquals("", model.codeRequest.code.value)
        assertTrue(site.posted.isEmpty())
        reading.complete(Unit)
        refresh.await()
        model.codeRequest.type("5678")
        model.codeRequest.send()
        run.await()
        assertEquals(9, site.posted.size)
        assertTrue(site.bodies.all { "5678" in it })
    }

    @Test
    fun `a prompt asked again for a refused code starts empty, with nothing loading`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        site.outcomes += EvaluationOutcome.Rejected(captcha = true)
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        val first = model.codeRequest.prompt.value
        model.codeRequest.type("1234")
        model.codeRequest.send()
        runCurrent()
        val again = model.codeRequest.prompt.value
        assertTrue(again != null && !again.contentEquals(first))
        assertEquals("", model.codeRequest.code.value)
        assertFalse(model.codeRequest.renewing.value)
        model.codeRequest.type("5678")
        model.codeRequest.send()
        run.await()
        assertEquals(10, site.posted.size)
    }

    @Test
    fun `a cancel while a new image is read still stops one tap`() = runTest {
        reader.code = null
        val model = model().loaded()
        model.codeRequest.show()
        val run = async { model.fillAll(EvaluationSection.GENERAL) }
        runCurrent()
        val reading = CompletableDeferred<Unit>().also { site.captchaGate = it }
        val refresh = async { model.newPromptImage() }
        runCurrent()
        model.codeRequest.reply(null)
        run.await()
        assertTrue(site.posted.isEmpty())
        assertFalse(model.isBusy)
        reading.complete(Unit)
        refresh.await()
        assertNull(model.codeRequest.prompt.value)
        assertFalse(model.codeRequest.renewing.value)
    }

    @Test
    fun `the shipped demo asks the school's own form, word for word, in either language`() {
        val shipped = java.io.File("src/main/assets/demo.json").readText()
        // Form B in Chinese is read for its own course, as served; the English one names none.
        val schoolForms = mapOf(
            "zh" to EvaluationFixtures.form("CourseEvaluationFormB"),
            "en" to EvaluationFormPage.parse(
                EvaluationFixtures.page("CourseEvaluationFormBEnglish"), EvaluationTerm.FINAL, EvaluationFixtures.course(), true,
                BuiltInEvaluationRules.rules,
            ),
        )
        for ((lang, school) in schoolForms) {
            val english = lang == "en"
            val demo = DemoEvaluations.parse(shipped, lang)!!
            val form = demo.form(demo.list(emptySet()).courses.first())
            fun EvaluationForm.asked() = questions.map { listOf(it.section, it.title, it.kind.name) + it.options.map { o -> o.label } }
            assertEquals(lang, school.asked(), form.asked())
            assertEquals(lang, english, form.isEnglish)
        }
    }

    @Test
    fun `the English demo's wand writes None in its comment box`() = runTest {
        demo = DemoEvaluations.parse(java.io.File("src/main/assets/demo.json").readText(), "en")
        val model = model().loaded()
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        draft.load()
        draft.fillBest()
        assertTrue(draft.state.value.canSend)
        assertEquals(listOf("None"), draft.state.value.answers.texts.values.toList())
    }

    @Test
    fun `the wand asks first only when it would change a choice or text the student gave`() = runTest {
        demo = DemoEvaluations.parse(DEMO, "zh")
        val model = model().loaded()
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        draft.load()
        val form = draft.state.value.form!!
        val single = form.questions.first { it.kind == EvaluationForm.Kind.SINGLE }
        val text = form.questions.first { it.kind == EvaluationForm.Kind.TEXT }
        fun asks() = draft.state.value.fillBestReplacesAnswers
        assertFalse(asks())
        draft.answer { it.writing(text.index, "  ") }
        assertFalse(asks())
        draft.fillBest()
        val best = draft.state.value.answers
        assertFalse(asks())

        val bestChoice = best.choices.getValue(single.index)
        draft.answer { EvaluationAnswers(choices = mapOf(single.index to bestChoice)) }
        assertFalse(asks())
        // The `無` the wand writes, typed by hand, is no answer it would change.
        draft.answer { EvaluationAnswers(texts = mapOf(text.index to "無")) }
        assertFalse(asks())
        draft.answer { it.choosing(single.index, single.options.indices.first { position -> position != bestChoice }) }
        assertTrue(asks())
        draft.answer { EvaluationAnswers(texts = mapOf(text.index to "Clear slides")) }
        assertTrue(asks())
        draft.fillBest()
        assertEquals(best, draft.state.value.answers)
        assertFalse(asks())
    }

    @Test
    fun `answers count as replaced when a choice, a checked set or a text given is changed or dropped`() {
        val given = EvaluationAnswers(
            choices = mapOf(0 to 1), checked = mapOf(1 to setOf(0, 2), 2 to emptySet()), texts = mapOf(3 to "Clear", 4 to "  "),
        )
        assertFalse(given.isReplacedBy(given))
        val filled = given.copy(choices = given.choices + (5 to 0), checked = given.checked + (2 to setOf(1)), texts = given.texts + (4 to "無"))
        assertFalse(given.isReplacedBy(filled))
        val changes = listOf<(EvaluationAnswers) -> EvaluationAnswers>(
            { it.choosing(0, null) }, { it.choosing(0, 2) }, { it.copy(checked = it.checked + (1 to setOf(0))) },
            { it.copy(checked = it.checked - 1) }, { it.writing(3, "無") },
        )
        changes.forEachIndexed { n, change -> assertTrue("change $n", given.isReplacedBy(change(given))) }
    }

    @Test
    fun `a demo question's words, each a string or a pair, are read in the language asked, or else the other`() {
        val json = """
            {"courseEvaluations": {"courses": [], "questions": [
              {"section": {"zh": "一、課程", "en": "Part I"}, "title": {"zh": "1. 題目"}, "options": [{"zh": "優", "en": "5(Agree)"}, "4"]}
            ]}}
        """.trimIndent()
        assertEquals(DemoEvaluations.Question("Part I", "1. 題目", listOf("5(Agree)", "4")), DemoEvaluations.parse(json, "en")!!.questions.single())
        assertEquals(DemoEvaluations.Question("一、課程", "1. 題目", listOf("優", "4")), DemoEvaluations.parse(json, "zh")!!.questions.single())
    }

    @Test
    fun `a newer code request answers the earlier one with nothing, and a hidden page ends the one it showed`() = runTest {
        val request = EvaluationCodeRequest()
        assertNull(request.ask(byteArrayOf(0)))
        request.show()
        val first = async { request.ask(byteArrayOf(1)) }
        runCurrent()
        val second = async { request.ask(byteArrayOf(2)) }
        runCurrent()
        assertNull(first.await())
        request.reply("1234")
        assertEquals("1234", second.await())
        val third = async { request.ask(byteArrayOf(3)) }
        runCurrent()
        request.hide()
        assertNull(third.await())
        assertNull(request.prompt.value)
    }

    @Test
    fun `the code box takes four digits and nothing else`() {
        assertTrue(CaptchaDigits.accepts("1234"))
        assertTrue(CaptchaDigits.accepts(""))
        for (refused in listOf("12345", "a", "-", " ", "５", "١", "1.", "+1")) assertFalse(refused, CaptchaDigits.accepts(refused))
    }

    private companion object {
        val DEMO = """
            {"courseEvaluations": {
              "courses": [
                {"courseNo": "CS2008302", "name": {"zh": "計算機組織與結構", "en": "Computer Organization"}, "teacher": "林建宏"},
                {"courseNo": "CS3014301", "name": "Python", "teacher": "張雅婷"},
                {"courseNo": "GE3601301", "name": "科技與社會", "teacher": "陳思妤", "done": true}
              ],
              "questions": [
                {"section": "一、課程與教學", "title": "1. 教師授課準備充分。", "options": ["優", "良", "可", "不佳", "差"]},
                {"section": "二、建議", "title": "請寫下您對這門課的建議。"}
              ]
            }}
        """.trimIndent()
    }
}
