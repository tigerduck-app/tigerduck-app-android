package org.ntust.app.tigerduck.demo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.penpal.PausedBy
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.penpal.PenPalVersions
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The demo account's side of pen pals, the one place pen-pal code asks whether a sign-in is the
 * demo's (iOS DemoAccount.swift and `signIn.isDemo`). The demo's pen pals live on this device
 * alone: its edits are never marked unsent, and no request of the demo's goes to the backend.
 * [DemoAccount] adds them at the demo sign-in ([person]) and shows their [assignments] at each start.
 */
@Singleton
class DemoPenPals internal constructor(
    /** Whether the school session is the demo's now ([org.ntust.app.tigerduck.auth.session.AccountSession.isDemo]). */
    private val demoNow: () -> Boolean = { false },
    /** Each of the school account's sign-ins and sign-outs. */
    schoolEvents: Flow<Unit> = emptyFlow(),
) {
    @Inject constructor(sessions: AccountSessions) : this(
        demoNow = { sessions.school.isDemo },
        schoolEvents = sessions.events.filter { it.account == Account.SCHOOL }.map { },
    )

    /** Whether [signIn] is the demo account's, whose pen pals the backend never sees. */
    fun covers(signIn: SignIn): Boolean = signIn.isDemo

    /** Whether the demo account is signed in now. */
    fun isSignedIn(): Boolean = demoNow()

    /** Each moment the demo may have come or gone: the school account's every sign-in and sign-out. */
    val changes: Flow<Unit> = schoolEvents

    companion object {
        /** The version a demo pen pal is listed and read at; no read ever compares it. */
        private const val VERSION = "demo"

        /** The pairing id of the demo pen pal with [studentId], the iPhone's, which the backend never issues. */
        fun id(studentId: String): String = "de300000-0000-4000-8000-0000" + studentId.takeLast(8).lowercase()

        /** The id of a demo request from the student with [studentId], the iPhone's. */
        fun requestId(studentId: String): String = "de310000-0000-4000-8000-0000" + studentId.takeLast(8).lowercase()

        /**
         * [penPal] as the list holds a pen pal read in full, on [semester], paired at [now] where the
         * file names no time (iOS DemoFixtureModels.swift): listed and read at one version so no read
         * is pending, the courses a class table can list with their details, their owner's colors in
         * the record as a read keeps them, and the clubs.
         */
        fun person(penPal: DemoFixture.PenPal, semester: String, now: Instant): ImportedPerson {
            val at = (penPal.pairedAt ?: now).truncatedTo(ChronoUnit.MILLIS)
            val courses = penPal.courses?.filter { CourseService.isCourseNo(it.courseNo) }
            val colors = LinkedHashMap<String, String>()
            for (course in courses.orEmpty()) course.customColorHex?.let { colors.putIfAbsent(course.courseNo, it) }
            val all = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = true)
            val record = PenPalRecord(
                name = penPal.name, pairedAt = at, allowsMe = penPal.allowsMe ?: all, iAllow = penPal.iAllow ?: all,
                paused = penPal.pausedBy != null,
                pausedBy = penPal.pausedBy?.let(PausedBy::of),
                listed = PenPalVersions(VERSION, VERSION, VERSION),
                applied = PenPalRecord.Applied(classTable = VERSION, clubs = VERSION),
                clubs = penPal.clubs,
                colors = if (courses == null) emptyMap() else mapOf(semester to colors),
                pairedByMe = penPal.pairedByMe,
            )
            val terms = listOfNotNull(courses?.let { shared ->
                ImportedPerson.Term(semester, shared.map { it.courseNo }, shared.map { it.copy(customColorHex = null) })
            })
            val person = ImportedPerson(
                id(penPal.studentId), penPal.studentId, "", now.truncatedTo(ChronoUnit.MILLIS), null, terms,
                ImportedPerson.Placement.stored(penPal.placement), record,
            )
            return person.copy(nickname = penPal.nickname ?: person.defaultNickname)
        }

        /**
         * [people] with what each demo pen pal among them shares replaced by the file's ([penPals]),
         * so that it matches the assignments shown with it; the nickname, the place in the switcher
         * and the switches stay as the student set them (iOS DemoAccount.refreshPenPals).
         */
        fun refreshed(people: List<ImportedPerson>, penPals: List<ImportedPerson>): List<ImportedPerson> = people.map { person ->
            val record = person.penPal ?: return@map person
            val shared = penPals.firstOrNull { it.studentId == person.studentId } ?: return@map person
            person.copy(terms = shared.terms, penPal = record.copy(colors = shared.penPal!!.colors, clubs = shared.penPal.clubs))
        }

        /** [penPal]'s assignments as a read would give them on [semester], none done. */
        fun assignments(penPal: DemoFixture.PenPal, semester: String): List<PenPalAssignment> = penPal.assignments.map {
            PenPalAssignment(
                id = it.id, semester = semester, courseNo = it.courseNo, title = it.title, dueAt = it.due,
                cutoffAt = null, description = it.description, done = false,
            )
        }
    }
}
