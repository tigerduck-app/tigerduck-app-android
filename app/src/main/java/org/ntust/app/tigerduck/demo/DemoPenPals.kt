package org.ntust.app.tigerduck.demo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.network.CourseService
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
 * demo's (iOS DemoAccount.swift and `signIn.isDemo`). The demo's pen pal lives on this device
 * alone: its edits are never marked unsent, and no request of the demo's goes to the backend.
 * [DemoAccount] adds it at the demo sign-in ([person]) and shows its [assignments] at each start.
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
        /** The demo pen pal's pairing id, the iPhone's, which the backend never issues. */
        const val ID = "de300000-0000-4000-8000-00000000de30"

        /** The version the demo pen pal is listed and read at; no read ever compares it. */
        private const val VERSION = "demo"

        /**
         * [penPal] as the list holds a pen pal read in full, on [semester], paired at [now] (iOS
         * DemoFixtureModels.swift:34-53): every switch on both ways, listed and read at one version
         * so no read is pending, the courses a class table can list with their details, their
         * owner's colors in the record as a read keeps them, the clubs, and the default nickname.
         */
        fun person(penPal: DemoFixture.PenPal, semester: String, now: Instant): ImportedPerson {
            val at = now.truncatedTo(ChronoUnit.MILLIS)
            val courses = penPal.courses.filter { CourseService.isCourseNo(it.courseNo) }
            val colors = LinkedHashMap<String, String>()
            for (course in courses) course.customColorHex?.let { colors.putIfAbsent(course.courseNo, it) }
            val all = PenPalAllows(liveClassTable = true, clubs = true, assignments = true)
            val record = PenPalRecord(
                name = penPal.name, pairedAt = at, allowsMe = all, iAllow = all,
                listed = PenPalVersions(VERSION, VERSION, VERSION),
                applied = PenPalRecord.Applied(classTable = VERSION, clubs = VERSION),
                clubs = penPal.clubs,
                colors = mapOf(semester to colors),
            )
            val term = ImportedPerson.Term(semester, courses.map { it.courseNo }, courses.map { it.copy(customColorHex = null) })
            val person = ImportedPerson(ID, penPal.studentId, "", at, null, listOf(term), penPal = record)
            return person.copy(nickname = person.defaultNickname)
        }

        /** [penPal]'s assignments as a read would give them on [semester], none done (iOS DemoFixtureModels.swift:56-63). */
        fun assignments(penPal: DemoFixture.PenPal, semester: String): List<PenPalAssignment> = penPal.assignments.map {
            PenPalAssignment(
                id = it.id, semester = semester, courseNo = it.courseNo, title = it.title, dueAt = it.due,
                cutoffAt = null, description = it.description, done = false,
            )
        }
    }
}
