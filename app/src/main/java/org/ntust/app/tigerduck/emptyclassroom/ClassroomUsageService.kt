package org.ntust.app.tigerduck.emptyclassroom

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SsoLoginService
import org.ntust.app.tigerduck.network.isTransientStatus
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

sealed class ClassroomUsageError : Exception() {
    /** A page without the room grid, even after signing in again. */
    class Unreadable : ClassroomUsageError()

    /** The site's calendar offers no link to the date. */
    class DateUnavailable : ClassroomUsageError()

    /** The sign-in did not get past the school's SSO. */
    class NotSignedIn : ClassroomUsageError()

    /**
     * The site answered with a server error, or a status as passing ([isTransientStatus]), which a
     * new sign-in would not mend; [retryAfterMs] is what its `Retry-After` asks (#884).
     */
    class ServerError(val code: Int, val retryAfterMs: Long? = null) : ClassroomUsageError()

    /** A sign-out happened while the read waited or ran; what it read belongs to no one now. */
    class SignedOut : ClassroomUsageError()
}

/** The requests the client makes to cour01, apart so the tests can answer them. */
interface Cour01Transport {
    /**
     * The page at the end of the request, or null when it ended on another host, such as the SSO
     * sign-in a lapsed session is sent to. Throws [ClassroomUsageError.ServerError] for a status
     * that says "not now" ([isTransientStatus]).
     */
    suspend fun get(url: String): String?

    suspend fun post(url: String, fields: List<Pair<String, String>>): String?
}

/** The main campus's rooms for a day, and when they were read. */
data class KeptUsage(val usage: CampusUsage, val fetchedAtMs: Long)

/**
 * The main campus's room use for a date, from the room booking system (cour01), an ASP.NET
 * WebForms site: every postback sends back the form state of the page before it, so requests run
 * one at a time. Each read starts from a new query page and keeps no page after it ends: the
 * form state encodes the grid, bookers' names included, and a page left over would also post the
 * date it already shows, which the site's calendar may answer from that state (tigerduck-app#513).
 *
 * The site answers one session's requests one at a time, each in a second or more however few rooms
 * it asks for, so a day's pages are handed on as they come, and the days are kept on the device for a
 * week: today's fresh for 15 minutes, later ones for 3 hours. One read over 12 hours ago is shown
 * only while it is read again ([standsIn]). A sign-out drops them.
 */
@Singleton
class ClassroomUsageService internal constructor(
    private val transport: Cour01Transport,
    /** Signs in; asks the check it is given, once it may sign in, whether the read still wants it. */
    private val signIn: suspend (Credentials, isStillWanted: () -> Boolean) -> Boolean,
    private val dropSessionCookies: () -> Unit,
    private val demo: (LocalDate) -> CampusUsage?,
    private val nowMs: () -> Long,
    /** Where a page is parsed: off the main thread, as the whole-campus pages run to hundreds of kilobytes. */
    private val parsing: CoroutineDispatcher = Dispatchers.Default,
    /** Where the days are kept between processes; null keeps them in memory alone. */
    private val files: ClassroomUsageFiles? = null,
) {
    @Inject
    constructor(
        sessionManager: NtustSessionManager,
        ssoLoginService: SsoLoginService,
        demoData: ClassroomDemoData,
        files: ClassroomUsageFiles,
    ) : this(
        transport = OkHttpCour01Transport({ sessionManager.client }),
        signIn = { credentials, isStillWanted ->
            ssoLoginService.ensureServiceLogin(QUERY_URL, credentials.studentId, credentials.password, isStillWanted)
        },
        dropSessionCookies = { sessionManager.dropCookies(HOST) },
        demo = demoData::usage,
        nowMs = AppClock::nowMillis,
        files = files,
    )

    data class Credentials(val studentId: String, val password: String) {
        override fun toString(): String = "Credentials(***)"
    }

    /** The days by their number; null until they are read from the device. */
    @Volatile
    private var kept: Map<Int, KeptUsage>? = null

    private val oneAtATime = Mutex()

    /** The day being read and its pages so far, for a read that waits behind it to show too. */
    private val reading = MutableStateFlow<Pair<Int, CampusUsage>?>(null)

    /** Whether [keptUsage] can answer yet; [loadKept] has it do so. */
    val hasLoadedKept: Boolean get() = kept != null

    /** Reads the days kept on the device for [ticket]'s account, once in a process. */
    suspend fun loadKept(ticket: SignIn) {
        if (kept != null) return
        val read = if (files == null) emptyMap() else withContext(Dispatchers.IO) { files.load() }
        ticket.ifCurrent { if (kept == null) kept = read }
    }

    /**
     * The day as last read, to show while it is read again; null once it is a week old.
     * The demo account's day is always at hand, so a visit shows it at once instead of loading.
     */
    fun keptUsage(day: LocalDate): KeptUsage? {
        demo(day)?.let { return KeptUsage(it, nowMs()) }
        return kept?.get(ClassroomUsageParser.dayNumber(day))?.takeIf { isWithin(KEPT_LIMIT_MS, it.fetchedAtMs) }
    }

    /** Whether a day read at [fetchedAtMs] may stay on screen once reading it again has failed (tigerduck-app#477). */
    fun standsIn(fetchedAtMs: Long): Boolean = isWithin(STAND_IN_LIMIT_MS, fetchedAtMs)

    /**
     * [isToday] sets only how long the day stays fresh: today's date is posted like any other.
     * [ticket], the sign-in the read began under, ends it at a sign-out and keeps its answer from
     * being kept: asked as the answer is put, so [forget], which comes after the end, takes it.
     * [onPart] gets the pages read so far, from the first on, as each but the last comes.
     */
    suspend fun usage(
        day: LocalDate,
        isToday: Boolean,
        force: Boolean,
        credentials: Credentials,
        ticket: SignIn,
        onPart: (CampusUsage) -> Unit = {},
    ): KeptUsage {
        demo(day)?.let { return KeptUsage(it, nowMs()) }
        loadKept(ticket)
        val number = ClassroomUsageParser.dayNumber(day)
        if (!force) fresh(number, isToday)?.let { return it }
        return coroutineScope {
            val follow = launch { reading.collect { if (it?.first == number) onPart(it.second) } }
            try {
                oneAtATime.withLock {
                    follow.cancel()
                    readOnce(number, isToday, force, credentials, ticket, onPart)
                }
            } finally {
                follow.cancel()
            }
        }
    }

    private suspend fun readOnce(
        number: Int,
        isToday: Boolean,
        force: Boolean,
        credentials: Credentials,
        ticket: SignIn,
        onPart: (CampusUsage) -> Unit,
    ): KeptUsage {
        // A sign-out while this read waited ends it before any request; a read that waited
        // may also find the day the one before it read.
        check(ticket)
        if (!force) fresh(number, isToday)?.let { return it }
        val usage = try {
            fetch(number, credentials, ticket) { part ->
                reading.value = number to part
                onPart(part)
            }
        } finally {
            reading.value = null
        }
        return KeptUsage(usage, nowMs()).also { keep(it, number, ticket) }
    }

    private suspend fun keep(read: KeptUsage, day: Int, ticket: SignIn) {
        val today = ClassroomUsageParser.dayNumber(Instant.ofEpochMilli(read.fetchedAtMs).atZone(TaipeiClock.zone).toLocalDate())
        val days = ticket.ifCurrent { (kept.orEmpty().filterKeys { it >= today } + (day to read)).also { kept = it } }
            ?: throw ClassroomUsageError.SignedOut()
        // Inside the sign-in too, as the sign-out removes the file once it has ended.
        if (files != null) withContext(Dispatchers.IO) { ticket.ifCurrent { files.save(days) } }
    }

    /** Sign-out calls this. The cour01 cookies go when the sign-out empties the cookie jar. */
    fun forget() {
        kept = null
    }

    private fun check(ticket: SignIn) {
        if (!ticket.isCurrent) throw ClassroomUsageError.SignedOut()
    }

    private fun fresh(day: Int, isToday: Boolean): KeptUsage? {
        val entry = kept?.get(day) ?: return null
        return entry.takeIf { isWithin(if (isToday) TODAY_LIFETIME_MS else LATER_LIFETIME_MS, it.fetchedAtMs) }
    }

    /** A time ahead of the clock, which was set back since, is no age at all. */
    private fun isWithin(limitMs: Long, fetchedAtMs: Long): Boolean = nowMs() - fetchedAtMs in 0 until limitMs

    /**
     * A page without the grid means the cour01 session lapsed, so the read starts over once from
     * a new sign-in, without the cour01 cookies. A server error is no lapsed session and signs in
     * to nothing, but it drops the cour01 cookies too, so a session the site broke on its side
     * does not outlive it: the next read or Retry starts clean.
     */
    private suspend fun fetch(day: Int, credentials: Credentials, ticket: SignIn, onPart: (CampusUsage) -> Unit): CampusUsage =
        try {
            try {
                read(day, credentials, ticket, onPart)
            } catch (_: ClassroomUsageError.Unreadable) {
                check(ticket)
                dropSessionCookies()
                try {
                    read(day, credentials, ticket, onPart)
                } catch (e: ClassroomUsageError.Unreadable) {
                    Log.w(TAG, "cour01 gave no room grid after signing in again")
                    throw e
                }
            }
        } catch (e: ClassroomUsageError.ServerError) {
            dropSessionCookies()
            throw e
        }

    private suspend fun read(day: Int, credentials: Credentials, ticket: SignIn, onPart: (CampusUsage) -> Unit): CampusUsage {
        var page = queryPage(credentials, ticket)
        var monthSteps = 0
        while (true) {
            val step = ClassroomUsageParser.calendarStep(day, page.calendarDays, page.monthSteps)
                ?: throw ClassroomUsageError.DateUnavailable()
            // The query page opens on another campus, whose answer would read as a day with no rooms.
            page = post(step, page, values = mapOf(ClassroomUsageParser.CAMPUS_FIELD to CAMPUS), ticket = ticket)
            if (!step.argument.startsWith("V")) break
            monthSteps++
            if (monthSteps >= MAX_MONTH_STEPS) throw ClassroomUsageError.DateUnavailable()
        }

        // A postback can answer with a later page first, so pages are read by number. A page read
        // twice, one for another campus or more pages than the cap is no whole day.
        val rooms = sortedMapOf<Int, List<RoomUsage>>()
        while (true) {
            val grid = page.grid
            if (grid == null || page.campus != CAMPUS || grid.page in rooms) {
                throw ClassroomUsageError.Unreadable()
            }
            rooms[grid.page] = grid.rooms
            val next = grid.pageLinks.filterKeys { it !in rooms }.minByOrNull { it.key } ?: break
            if (rooms.size >= MAX_PAGES) throw ClassroomUsageError.Unreadable()
            // From the first page on without a gap, which [BuildingDirectory] goes by.
            if (1 in rooms && rooms.lastKey() == rooms.size) {
                onPart(CampusUsage(rooms.values.flatten(), page.buildingNames, isComplete = false))
            }
            page = post(next.value, page, ticket = ticket)
        }
        // A page no link led to leaves a gap.
        if (rooms.firstKey() != 1 || rooms.lastKey() != rooms.size) throw ClassroomUsageError.Unreadable()
        return CampusUsage(rooms.values.flatten(), page.buildingNames)
    }

    /** The query page, reached by signing in when the session has lapsed. */
    private suspend fun queryPage(credentials: Credentials, ticket: SignIn): ClassroomUsageParser.Page {
        var html = transport.get(QUERY_URL)
        if (html == null || !ClassroomUsageParser.isQueryPage(html)) {
            check(ticket)
            // The SSO login waits its turn behind any other; a sign-out meanwhile refuses it there.
            val signedIn = signIn(credentials) { ticket.isCurrent }
            check(ticket)
            if (!signedIn) throw ClassroomUsageError.NotSignedIn()
            html = transport.get(QUERY_URL)
        }
        if (html == null || !ClassroomUsageParser.isQueryPage(html)) throw ClassroomUsageError.Unreadable()
        return parse(html)
    }

    private suspend fun post(
        postback: ClassroomUsageParser.Postback,
        from: ClassroomUsageParser.Page,
        values: Map<String, String> = emptyMap(),
        ticket: SignIn,
    ): ClassroomUsageParser.Page {
        check(ticket)
        val overrides = values + mapOf(
            "__EVENTTARGET" to postback.target,
            "__EVENTARGUMENT" to postback.argument,
        )
        val fields = from.fields.map { it.name to (overrides[it.name] ?: it.value) }.toMutableList()
        for ((name, value) in overrides.toSortedMap()) {
            if (fields.none { it.first == name }) fields += name to value
        }
        val html = transport.post(QUERY_URL, fields)
        if (html == null || !ClassroomUsageParser.isQueryPage(html)) throw ClassroomUsageError.Unreadable()
        val next = parse(html)
        check(ticket)
        return next
    }

    private suspend fun parse(html: String): ClassroomUsageParser.Page =
        withContext(parsing) { ClassroomUsageParser.page(html) }

    companion object {
        const val HOST = "cour01.ntust.edu.tw"
        const val QUERY_URL = "https://$HOST/classroom_user/classroom_usecondition.aspx"
        private const val TAG = "ClassroomUsage"
        private const val CAMPUS = "HQ"
        private const val MAX_PAGES = 20
        private const val MAX_MONTH_STEPS = 3

        /** Bookings change during the day; the timetable under them does not. */
        const val TODAY_LIFETIME_MS = 15 * 60 * 1000L
        const val LATER_LIFETIME_MS = 3 * 60 * 60 * 1000L

        /** How long a day is kept on the device, to show while it is read again. */
        const val KEPT_LIMIT_MS = 7 * 24 * 60 * 60 * 1000L

        /** How old a day may be and still stand in for one that could not be read again. */
        const val STAND_IN_LIMIT_MS = 12 * 60 * 60 * 1000L
    }
}
