package org.ntust.app.tigerduck.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.clubs.ClubActivityKind
import org.ntust.app.tigerduck.clubs.OneDay
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.RankingStats
import org.ntust.app.tigerduck.shared.timeline.CourseChange
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import java.io.File
import java.time.LocalDate

/** The demo account's course changes, transcript and clubs (DemoFeatureDataTests on iOS, tigerduck-app#1049). */
class DemoFeaturesTest {

    private val thursday = LocalDate.parse("2026-11-26")

    private fun shipped(lang: String = DemoFixture.LANG_EN) = DemoFixture.parse(File("src/main/assets/demo.json").readText(), lang)

    @Test
    fun `a weekday's next date counts today in`() {
        assertEquals(thursday, DemoFeatures.nextDate(4, thursday))
        assertEquals(LocalDate.parse("2026-12-02"), DemoFeatures.nextDate(3, thursday))
        assertEquals(LocalDate.parse("2026-11-30"), DemoFeatures.nextDate(1, thursday))
        assertNull(DemoFeatures.nextDate(8, thursday))
    }

    @Test
    fun `the course changes are the feed's body, each row on its coming class day`() {
        val changes = shipped().courseChanges!!
        val feed = CourseChanges.decode(DemoFeatures.courseChangeFeed("1151", changes, thursday))
        assertEquals("1151", feed.term)
        val monday = LocalDate.parse("2026-11-30")
        val wednesday = LocalDate.parse("2026-12-02")
        val quiz = feed.changes("BA4717301", monday).single()
        assertEquals(CourseChange.Kind.ASSESSMENT, quiz.kind)
        assertEquals("小考二：集群分群與邏輯斯迴歸", quiz.noteZh)
        assertEquals("Quiz 2: clustering and logistic regression", quiz.noteEn)
        assertEquals(listOf("2", "3", "4"), quiz.periods)
        assertEquals("IB-201", feed.changes("BA3616302", wednesday).single { it.kind == CourseChange.Kind.ROOM }.room)
        assertEquals(listOf(CourseChange.Kind.ONLINE), feed.changes("BA3208301", wednesday).map { it.kind })
        assertEquals("11:10", feed.changes("BA4407701", thursday).single().end)
        assertEquals("13:10", feed.changes("TCG197301", thursday).single().start)
        assertEquals("every kind of the feed is shown once", 7, changes.map { it.kind }.toSet().size)
        val courseNos = shipped().courses!!.map { it.courseNo }
        assertTrue("every change is a course on the timetable", changes.all { it.courseNo in courseNos })
    }

    @Test
    fun `the transcript places each term back from the current one, with the credits it adds up to`() {
        val fixture = shipped()
        val enrolled = fixture.courses!!.sumOf { it.credits.toDouble() }.toFloat()
        val report = DemoFeatures.scoreReport(fixture.scores!!, "1151", enrolled)!!
        assertEquals("Tu Yi-Le", report.student)
        assertEquals("1151", report.currentTerm)
        assertEquals(setOf("1131", "1132", "1141", "1142"), report.rankings.map { it.term }.toSet())
        assertEquals(report.rankings.map { it.term }.toSet() + "1151", report.courses.map { it.term }.toSet())
        val last = report.rankings.single { it.term == "1142" }
        assertEquals(RankingStats(8, 16, 3.83), last.semester)
        assertEquals(RankingStats(12, 23, 3.7), last.cumulative)
        // The current term's credits are enrolled ones, and a course not counted earns none.
        assertEquals(74f, report.creditSummary.earned.total)
        assertEquals(20f, report.creditSummary.enrolled.total)
        assertEquals(94f, report.creditSummary.total.total)
        val passed = report.courses.filter { it.grade == "通過" }
        assertTrue(passed.isNotEmpty() && passed.all { it.status == GradeStatus.PASS_FAIL_GRADED })
        assertEquals(setOf(GradeStatus.EXEMPTED), report.courses.filter { it.grade == "抵免" }.map { it.status }.toSet())
        val now = report.courses.filter { it.term == "1151" }
        assertEquals(setOf(GradeStatus.PENDING, GradeStatus.PASS_FAIL_GRADED, GradeStatus.WITHDREW), now.map { it.status }.toSet())
        assertEquals("D", now.single { it.code == "TCG197301" }.geDimension)
        assertEquals("numbered within each term from 1", 1, report.courses.first().index)
        assertEquals("經濟學(上)", DemoFeatures.scoreReport(shipped(DemoFixture.LANG_ZH).scores!!, "1151", enrolled)!!.courses.first().name)
    }

    @Test
    fun `terms count back past a summer term, and a cumulative rank left out is the term's`() {
        val scores = DemoScores(
            "S",
            listOf(DemoScores.Term(1, RankingStats(1, 2, 4.0), null, emptyList()), DemoScores.Term(2, RankingStats(3, 4, 3.0), null, emptyList())),
        )
        val report = DemoFeatures.scoreReport(scores, "114H", 0f)!!
        assertEquals(listOf("1142", "1141"), report.rankings.map { it.term })
        assertEquals(RankingStats(1, 2, 4.0), report.rankings.first().cumulative)
        assertNull("no current term, no report", DemoFeatures.scoreReport(scores, "", 0f))
    }

    @Test
    fun `the clubs are the directory's cards, and their activities fall on the coming weekday`() {
        val clubs = shipped().clubs!!
        // The school's own, under their own ids, which the club keywords and the web go by.
        assertEquals(81, clubs.map { it.id }.toSet().size)
        assertEquals(setOf(139, 93, 108), clubs.filter { it.subscribed }.map { it.id }.toSet())
        val openSource = clubs.single { it.id == 139 }
        val card = DemoFeatures.card(openSource)
        assertEquals("開源技術開發研究社", card.name)
        assertEquals("Open Source Technology Development Research Club", card.enName)
        assertEquals("學藝性", card.attribute)
        val meeting = DemoFeatures.activities(openSource, thursday).first()
        assertEquals(OneDay("2026-12-02", 12 * 60 + 15, 13 * 60 + 10), meeting.oneDay)
        assertEquals("開源技術開發研究社", meeting.clubName)
        assertEquals("General meeting", meeting.name)
        assertEquals("TR-214", meeting.location)
        assertEquals(ClubActivityKind.Meeting, meeting.kind)
        val monday = DemoFeatures.activities(clubs.single { it.id == 93 }, LocalDate.parse("2026-11-24")).first()
        assertEquals("a Monday activity seen on a Tuesday is next Monday's", "2026-11-30", monday.date)
        assertEquals("社員大會", DemoFeatures.activities(shipped(DemoFixture.LANG_ZH).clubs!!.single { it.id == 139 }, thursday).first().name)
    }
}
