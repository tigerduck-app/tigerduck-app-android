package org.ntust.app.tigerduck.emptyclassroom

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.emptyclassroom.ClassroomPageFixtures as Pages
import org.ntust.app.tigerduck.network.lockedUnlessStale
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The cour01 client against made-up pages: the sign-in, the campus and date postbacks, the pages
 * of a day, the kept days, and what a sign-out leaves behind.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClassroomUsageServiceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private class Harness(
        var nowMs: Long = 1_000_000L,
        demo: (LocalDate) -> CampusUsage? = { null },
        files: ClassroomUsageFiles? = null,
    ) {
        val transport = FakeCour01Transport()
        var signIns = 0
        var signInAttempts = 0
        var drops = 0

        /** The SSO login's lock, which a test holds to stand for another login in progress. */
        val ssoLock = Mutex()
        val service = ClassroomUsageService(
            transport = transport,
            // Through the same lock gate as SsoLoginService's: a login no longer wanted is refused.
            signIn = { _, isStillWanted ->
                signInAttempts++
                ssoLock.lockedUnlessStale(isStillWanted, stale = false) {
                    signIns++
                    true
                }
            },
            dropSessionCookies = { drops++ },
            demo = demo,
            nowMs = { nowMs },
            parsing = Dispatchers.Unconfined,
            files = files,
        )

        fun serve(html: String?, gate: CompletableDeferred<Unit>? = null) = transport.serve(html, gate)

        /** The query page, and both pages of 2026-10-14 after a postback of the campus and the date. */
        fun serveFirstDay() {
            serve(Pages.page(rows = null, campus = "", viewState = "query"))
            serve(
                Pages.page(
                    rows = listOf(Pages.row("E1-306", "cccc.........."), Pages.row("IB-508", "..............")),
                    pager = Pages.firstOfTwoPages,
                    viewState = "first",
                ),
            )
            serve(Pages.page(rows = listOf(Pages.row("TR-617", "cc............")), pager = Pages.secondOfTwoPages, viewState = "second"))
        }

        val methods get() = transport.sent.map { it.method }

        fun form(index: Int) = transport.sent[index].fields

        val series = SignInSeries()

        suspend fun usage(day: LocalDate, isToday: Boolean = false, force: Boolean = false) =
            service.usage(day, isToday, force, credentials, series.current)

        /** What a sign-out does to the service: the sign-in ends first, then what it read goes. */
        fun signOut() {
            series.end()
            service.forget()
            series.open()
        }
    }

    private companion object {
        val credentials = ClassroomUsageService.Credentials("B00000000", "not-a-password")
        val wednesday: LocalDate = LocalDate.of(2026, 10, 14)
        val thursday: LocalDate = LocalDate.of(2026, 10, 15)
    }

    private suspend inline fun <reified T : Throwable> assertThrows(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("expected ${T::class.simpleName}, got $e", e)
        }
        fail("expected ${T::class.simpleName}")
        throw IllegalStateException()
    }

    @Test
    fun `a day is read from the campus page through every page of the grid, then kept`() = runTest {
        val harness = Harness()
        harness.serveFirstDay()

        val usage = harness.usage(wednesday).usage

        assertEquals(listOf("E1-306", "IB-508", "TR-617"), usage.rooms.map { it.room })
        assertEquals("研揚大樓", usage.buildingNames["TR"])
        assertEquals(listOf("GET", "POST", "POST"), harness.methods)
        assertEquals(0, harness.signIns)
        // The campus goes with the date, as the query page opens on another.
        assertEquals("date_cal", harness.form(1)["__EVENTTARGET"])
        assertEquals("9783", harness.form(1)["__EVENTARGUMENT"])
        assertEquals("HQ", harness.form(1)["DropdownCampusListID"])
        assertEquals("query", harness.form(1)["__VIEWSTATE"])
        assertEquals("showinfo_grd\$_ctl54\$_ctl1", harness.form(2)["__EVENTTARGET"])
        assertEquals("first", harness.form(2)["__VIEWSTATE"])
        assertTrue("query_btn" !in harness.form(1))

        assertEquals(usage, harness.usage(wednesday).usage)
        assertEquals(3, harness.transport.sent.size)
        assertEquals(usage, harness.service.keptUsage(wednesday)?.usage)
    }

    @Test
    fun `every read starts from a new query page, so no page of the site outlives its read`() = runTest {
        val harness = Harness()
        harness.serveFirstDay()
        harness.usage(wednesday)
        harness.serve(Pages.page(rows = null, campus = "", viewState = "query again"))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), viewState = "thursday"))

        val usage = harness.usage(thursday).usage

        assertEquals(listOf("TR-209"), usage.rooms.map { it.room })
        assertEquals(listOf("GET", "POST"), harness.methods.drop(3))
        assertEquals("9784", harness.form(4)["__EVENTARGUMENT"])
        assertEquals("query again", harness.form(4)["__VIEWSTATE"])
        assertEquals(0, harness.signIns)
    }

    @Test
    fun `reading the same day again posts it from a new query page, not from the page that shows it`() = runTest {
        // The calendar raises no change for the date it already has selected, so posting it again
        // could answer with the grid kept from the read before (tigerduck-app#513).
        val harness = Harness()
        harness.serveFirstDay()
        harness.usage(wednesday)
        harness.serve(Pages.page(rows = null, campus = "", viewState = "query again"))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), viewState = "again"))

        val usage = harness.usage(wednesday, force = true).usage

        assertEquals(listOf("TR-209"), usage.rooms.map { it.room })
        assertEquals(listOf("GET", "POST"), harness.methods.drop(3))
        assertEquals("query again", harness.form(4)["__VIEWSTATE"])
    }

    @Test
    fun `a date past the calendar's month steps to the next month first`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(calendar = Pages.november, viewState = "november"))
        harness.serve(Pages.page(rows = listOf(Pages.row("IB-508", "..............")), calendar = Pages.november))

        val usage = harness.usage(LocalDate.of(2026, 11, 12)).usage

        assertEquals(listOf("IB-508"), usage.rooms.map { it.room })
        assertEquals("V9801", harness.form(1)["__EVENTARGUMENT"])
        assertEquals("9812", harness.form(2)["__EVENTARGUMENT"])
        assertEquals("november", harness.form(2)["__VIEWSTATE"])
    }

    @Test
    fun `a date the calendar never reaches is unavailable`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        repeat(3) { harness.serve(Pages.page(viewState = "step")) }

        assertThrows<ClassroomUsageError.DateUnavailable> { harness.usage(LocalDate.of(2027, 3, 1)) }
        assertEquals(4, harness.transport.sent.size)
    }

    @Test
    fun `a page without the grid signs in again once and starts over`() = runTest {
        val harness = Harness()
        // The session lapses between the query page and its postback.
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.SIGN_IN_PAGE)
        harness.serve(null)
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), viewState = "thursday"))

        val usage = harness.usage(thursday).usage

        assertEquals(listOf("TR-209"), usage.rooms.map { it.room })
        assertEquals(1, harness.signIns)
        assertEquals(1, harness.drops)
        assertEquals(listOf("GET", "POST", "GET", "GET", "POST"), harness.methods)
    }

    @Test
    fun `a second page without the grid is an error`() = runTest {
        val harness = Harness()
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }

        assertThrows<ClassroomUsageError.Unreadable> { harness.usage(wednesday) }
        assertEquals(2, harness.signIns)
        assertNull(harness.service.keptUsage(wednesday))
    }

    @Test
    fun `a sign-in the school refuses is reported as such`() = runTest {
        val transport = FakeCour01Transport()
        val service = ClassroomUsageService(transport, { _, _ -> false }, {}, { null }, { 0L }, Dispatchers.Unconfined)
        transport.serve(Pages.SIGN_IN_PAGE)

        assertThrows<ClassroomUsageError.NotSignedIn> { service.usage(wednesday, false, false, credentials, testSignIn()) }
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun `forgetting drops the kept days`() = runTest {
        val harness = Harness()
        harness.serveFirstDay()
        harness.usage(wednesday)

        harness.signOut()

        assertNull(harness.service.keptUsage(wednesday))
        harness.serveFirstDay()
        harness.usage(thursday.minusDays(1))
        assertEquals("GET", harness.methods[3])
    }

    @Test
    fun `a day still loading when the user signs out is not kept`() = runTest {
        val harness = Harness()
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", ".............."))), gate)

        val read = async { runCatching { harness.usage(wednesday) } }
        runCurrent()
        assertEquals(2, harness.transport.sent.size)
        harness.signOut()
        gate.complete(Unit)

        assertTrue(read.await().exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertNull(harness.service.keptUsage(wednesday))
    }

    @Test
    fun `an answer the sign-out overtakes as it is kept stays for no one`() = runTest {
        val series = SignInSeries()
        val transport = FakeCour01Transport()
        // The clock is read last, as the answer is dated: past every check of a page.
        val service = ClassroomUsageService(transport, { _, _ -> true }, {}, { null }, {
            series.end()
            0L
        }, Dispatchers.Unconfined)
        transport.serve(Pages.page(rows = null, campus = ""))
        transport.serve(Pages.page(rows = listOf(Pages.row("IB-508", ".............."))))

        val read = runCatching { service.usage(wednesday, false, false, credentials, series.current) }

        assertTrue(read.exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertNull("nothing of the account that left stays for the next", service.keptUsage(wednesday))
    }

    @Test
    fun `a read that a sign-out ends does not sign in again after a page without the grid`() = runTest {
        val harness = Harness()
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.SIGN_IN_PAGE, gate)

        val read = async { runCatching { harness.usage(thursday) } }
        runCurrent()
        harness.signOut()
        gate.complete(Unit)

        assertTrue(read.await().exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertEquals(2, harness.transport.sent.size)
        assertEquals(0, harness.signInAttempts)
        assertEquals(0, harness.drops)
    }

    @Test
    fun `a sign-out while the sign-in waits for its turn refuses the sign-in`() = runTest {
        // The SSO login waits behind any other; a sign-out in that wait must not let it sign the
        // departed account in once its turn comes.
        val harness = Harness()
        harness.ssoLock.lock()
        harness.serve(Pages.SIGN_IN_PAGE)

        val read = async { runCatching { harness.usage(wednesday) } }
        runCurrent()
        assertEquals(1, harness.signInAttempts)
        harness.signOut()
        harness.ssoLock.unlock()

        assertTrue(read.await().exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertEquals(0, harness.signIns)
        assertEquals(1, harness.transport.sent.size)
    }

    @Test
    fun `a server error is reported as one, without signing in again, and drops the cour01 cookies`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.transport.fail(ClassroomUsageError.ServerError(500))

        val error = assertThrows<ClassroomUsageError.ServerError> { harness.usage(wednesday) }

        assertEquals(500, error.code)
        assertEquals(0, harness.signInAttempts)
        assertEquals(2, harness.transport.sent.size)
        // So a session the site broke on its side does not outlive the error.
        assertEquals(1, harness.drops)
    }

    @Test
    fun `a server error on the very first request drops the cour01 cookies too`() = runTest {
        val harness = Harness()
        harness.transport.fail(ClassroomUsageError.ServerError(503))

        assertThrows<ClassroomUsageError.ServerError> { harness.usage(wednesday) }

        assertEquals(1, harness.drops)
        assertEquals(0, harness.signInAttempts)
    }

    @Test
    fun `every page is parsed on the parsing dispatcher, off the caller's thread`() = runTest {
        var parsed = 0
        val counting = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                parsed++
                block.run()
            }
        }
        val transport = FakeCour01Transport()
        val service = ClassroomUsageService(transport, { _, _ -> true }, {}, { null }, { 0L }, counting)
        transport.serve(Pages.page(rows = null, campus = ""))
        transport.serve(Pages.page(rows = listOf(Pages.row("IB-508", "..............")), pager = Pages.firstOfTwoPages))
        transport.serve(Pages.page(rows = listOf(Pages.row("TR-617", "..............")), pager = Pages.secondOfTwoPages))

        service.usage(wednesday, false, false, credentials, testSignIn())

        assertEquals(3, parsed)
    }

    @Test
    fun `credentials never print the student ID or the password`() {
        assertFalse(credentials.toString().contains("B00000000"))
        assertFalse(credentials.toString().contains("not-a-password"))
    }

    @Test
    fun `a read queued behind a sign-out never signs the departed account in again`() = runTest {
        val harness = Harness()
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.SIGN_IN_PAGE, gate)

        val first = async { runCatching { harness.usage(wednesday) } }
        runCurrent()
        val second = async { runCatching { harness.usage(thursday) } }
        runCurrent()
        harness.signOut()
        gate.complete(Unit)

        assertTrue(first.await().exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertTrue(second.await().exceptionOrNull() is ClassroomUsageError.SignedOut)
        assertEquals(0, harness.signIns)
        assertEquals(1, harness.transport.sent.size)
    }

    @Test
    fun `a cancelled read keeps nothing and lets the next read through`() = runTest {
        val harness = Harness()
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""), gate)

        val read = async { harness.usage(wednesday) }
        runCurrent()
        read.cancel()
        runCurrent()

        assertNull(harness.service.keptUsage(wednesday))
        harness.serveFirstDay()
        assertEquals(3, harness.usage(wednesday).usage.rooms.size)
    }

    @Test
    fun `a date that answers with its second page first is read from the first page on`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-617", "cc............")), pager = Pages.secondOfTwoPages, viewState = "second"))
        harness.serve(
            Pages.page(
                rows = listOf(Pages.row("E1-306", "cccc.........."), Pages.row("IB-508", "..............")),
                pager = Pages.firstOfTwoPages,
            ),
        )

        val usage = harness.usage(wednesday).usage

        assertEquals(listOf("E1-306", "IB-508", "TR-617"), usage.rooms.map { it.room })
        assertEquals("showinfo_grd\$_ctl42\$_ctl0", harness.form(2)["__EVENTTARGET"])
        assertEquals(3, harness.transport.sent.size)
    }

    @Test
    fun `a pager that runs past 20 pages gives no day rather than part of one`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        for (page in 1..20) {
            harness.serve(Pages.page(rows = listOf(Pages.row("TR-${500 + page}", "..............")), pager = Pages.pagerTo(page)))
        }
        repeat(2) { harness.serve(Pages.ERROR_PAGE) }

        assertThrows<ClassroomUsageError.Unreadable> { harness.usage(wednesday) }
        val targets = harness.transport.sent.mapNotNull { it.fields["__EVENTTARGET"] }
        assertEquals(19, targets.count { it.startsWith("pager\$") })
        assertTrue("pager\$21" !in targets)
    }

    @Test
    fun `a pager that skips a page gives no day`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), pager = Pages.pagerOn(1, 3)))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-409", "..............")), pager = Pages.pagerOn(3, 1)))
        repeat(2) { harness.serve(Pages.ERROR_PAGE) }

        assertThrows<ClassroomUsageError.Unreadable> { harness.usage(wednesday) }
    }

    @Test
    fun `a pager that answers with a page already read gives no day`() = runTest {
        val harness = Harness()
        harness.serve(Pages.page(rows = null, campus = ""))
        repeat(2) { harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), pager = Pages.firstOfTwoPages)) }
        repeat(2) { harness.serve(Pages.ERROR_PAGE) }

        assertThrows<ClassroomUsageError.Unreadable> { harness.usage(wednesday) }
        assertEquals(5, harness.transport.sent.size)
    }

    @Test
    fun `a postback that leaves another campus chosen is not read as a day without rooms`() = runTest {
        val harness = Harness()
        repeat(4) { harness.serve(Pages.page(campus = "HHC")) }

        assertThrows<ClassroomUsageError.Unreadable> { harness.usage(wednesday) }
        assertEquals(listOf("GET", "POST", "GET", "POST"), harness.methods)
        assertEquals(0, harness.signIns)
    }

    @Test
    fun `today stays fresh for 15 minutes, a later day for 3 hours, and is kept for a week`() = runTest {
        val harness = Harness()
        harness.serveFirstDay()
        harness.usage(wednesday, isToday = false)

        harness.nowMs += 14 * 60_000L
        harness.usage(wednesday, isToday = true)
        assertEquals(3, harness.transport.sent.size)

        harness.nowMs += 2 * 60_000L
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", "..............")), viewState = "again"))
        harness.usage(wednesday, isToday = true)
        assertEquals(5, harness.transport.sent.size)

        harness.nowMs += 2 * 60 * 60_000L
        harness.usage(wednesday, isToday = false)
        assertEquals(5, harness.transport.sent.size)

        val read = harness.service.keptUsage(wednesday)!!
        harness.nowMs = read.fetchedAtMs + 12 * 60 * 60_000L - 1
        assertTrue(harness.service.standsIn(read.fetchedAtMs))
        harness.nowMs++
        assertFalse(harness.service.standsIn(read.fetchedAtMs))
        harness.nowMs = read.fetchedAtMs + 7 * 24 * 60 * 60_000L - 1
        assertEquals(read, harness.service.keptUsage(wednesday))
        harness.nowMs++
        assertNull(harness.service.keptUsage(wednesday))
        harness.nowMs = read.fetchedAtMs - 1
        assertNull("the clock was set back", harness.service.keptUsage(wednesday))
    }

    @Test
    fun `each page but the last is handed on as it comes, from the first on`() = runTest {
        val harness = Harness()
        harness.serveFirstDay()
        val parts = mutableListOf<CampusUsage>()
        val whole = harness.service.usage(wednesday, false, false, credentials, harness.series.current, parts::add).usage

        assertEquals(listOf(listOf("E1-306", "IB-508")), parts.map { part -> part.rooms.map { it.room } })
        assertFalse(parts.single().isComplete)
        assertTrue(whole.isComplete)
    }

    @Test
    fun `a new process shows the days the last one read, without those gone by`() = runTest {
        val files = ClassroomUsageFiles(folder.root.resolve("classroom_usage.json"))
        val noon = { day: LocalDate -> day.atTime(12, 0).atZone(java.time.ZoneId.of("Asia/Taipei")).toInstant().toEpochMilli() }
        val first = Harness(nowMs = noon(wednesday), files = files)
        first.serveFirstDay()
        val read = first.usage(wednesday)

        val next = Harness(nowMs = noon(thursday), files = files)
        assertNull("not before the file is read", next.service.keptUsage(wednesday))
        next.service.loadKept(next.series.current)
        assertEquals(read, next.service.keptUsage(wednesday))

        next.serveFirstDay()
        next.usage(thursday)
        assertEquals(setOf(ClassroomUsageParser.dayNumber(thursday)), files.load().keys)
    }

    @Test
    fun `a file that cannot be read is no day, and a sign-out keeps an answer out of it`() = runTest {
        folder.root.resolve("classroom_usage.json").writeText("""{"version":1,"days":{"9783":{"rooms":5}}}""")
        val files = ClassroomUsageFiles(folder.root.resolve("classroom_usage.json"))
        assertTrue(files.load().isEmpty())

        val harness = Harness(files = files)
        harness.serve(Pages.page(rows = null, campus = ""))
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = listOf(Pages.row("TR-209", ".............."))), gate)
        val read = async { runCatching { harness.usage(wednesday) } }
        while (harness.transport.sent.size < 2) { runCurrent(); Thread.sleep(1) }
        harness.signOut()
        gate.complete(Unit)
        assertTrue(read.await().isFailure)
        assertTrue(files.load().isEmpty())
    }

    @Test
    fun `the demo account's rooms come from the device`() = runTest {
        val demo = CampusUsage(listOf(RoomUsage("TR-209", List(14) { RoomSlotUse.Free })), mapOf("TR" to "研揚大樓"))
        val harness = Harness(demo = { demo })

        assertEquals(demo, harness.usage(wednesday).usage)
        assertEquals(demo, harness.service.keptUsage(wednesday)?.usage)
        assertTrue(harness.transport.sent.isEmpty())
    }
}
