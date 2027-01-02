package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.clubs.ClubActivity
import org.ntust.app.tigerduck.clubs.ClubActivityKind
import org.ntust.app.tigerduck.clubs.ClubCard
import org.ntust.app.tigerduck.clubs.ClubDirectoryState
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.clubs.ClubSubscriptionsDocument
import org.ntust.app.tigerduck.clubs.SubscribedClub
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalClub
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.ui.screen.classtable.ShownClassTable
import org.ntust.app.tigerduck.push.DocumentStamp
import java.time.Instant
import java.time.LocalDate

/** The names on the class table's club blocks follow the interface's language (a ViewModel outlives the Activity a switch recreates). */
@OptIn(ExperimentalCoroutinesApi::class)
class ClassTableClubsWeekTest {

    private val feed = listOf(
        ClubActivity(
            id = 1, name = "Practice", clubId = 9001, clubName = "測試社團9001", date = "2026-11-09", endDate = "2026-11-09",
            startTime = "19:00:00", endTime = "21:00:00", location = "TR-000", kind = ClubActivityKind.Event, content = "",
        ),
    )
    private val directory = ClubDirectoryState(listOf(ClubCard(9001, "測試棋藝社", "Test Chess Club", "學藝性", null)))

    @Test
    fun `the week's club names are read again when the language changes, with no other input`() = runTest {
        var chinese = true
        val language = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val week = ClassTableClubsViewModel.week(
            MutableStateFlow(feed), MutableStateFlow(ClubSubscriptionsDocument()), MutableStateFlow(directory),
            MutableStateFlow(LocalDate.of(2026, 11, 9)), language,
            subscribed = { listOf(SubscribedClub(9001, 0x123456)) },
            name = { if (chinese) it.name else it.enName ?: it.name },
        )
        var names = emptyList<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            week.collect { names = it.values.flatten().map { occurrence -> occurrence.clubName } }
        }
        assertEquals(listOf("測試棋藝社"), names)

        chinese = false
        language.emit(Unit)

        assertEquals(listOf("Test Chess Club"), names)
    }

    @Test
    fun `an activity ignored on its day is marked, and only on that day`() = runTest {
        val at = DocumentStamp.of(Instant.EPOCH)
        fun ignoring(day: String) = ClubSubscriptionsDocument().setIgnored(true, 1, day, at)
        val document = MutableStateFlow(ignoring("2026-11-09"))
        val week = ClassTableClubsViewModel.week(
            MutableStateFlow(feed), document, MutableStateFlow(directory),
            MutableStateFlow(LocalDate.of(2026, 11, 9)), MutableSharedFlow(),
            subscribed = { listOf(SubscribedClub(9001, 0x123456)) },
            name = { it.name },
        )
        var marks = emptyList<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            week.collect { marks = it.values.flatten().map { occurrence -> occurrence.isIgnored } }
        }
        assertEquals(listOf(true), marks)

        document.value = ignoring("2026-11-16")
        assertEquals(listOf(false), marks)

        document.value = ignoring("2026-11-09").setIgnored(false, 1, "2026-11-09", at)
        assertEquals(listOf(false), marks)
    }

    /** A pen pal's class table on [term], the calendar's current term being 1151, the pen pal sharing [clubs]. */
    private fun penPalOn(term: String, clubs: List<PenPalClub>): ShownClassTable {
        val switches = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = false)
        val lin = ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51", studentId = "B11300003", nickname = "Lin", importedAt = Instant.EPOCH,
            sharedAt = null, terms = emptyList(), penPal = PenPalRecord("林", Instant.EPOCH, switches, switches, clubs = clubs),
        )
        return ShownClassTable(lin, term, listOf("1151", "1142"), emptyList(), 1, onClubTerm = term == "1151")
    }

    @Test
    fun `a pen pal's week draws the clubs they share in their colors, none ignored, and none off the club term`() = runTest {
        val shown = MutableStateFlow(penPalOn("1151", listOf(PenPalClub(9001, "#D35400"))))
        val week = ClassTableClubsViewModel.penPalWeek(
            MutableStateFlow(feed), shown, MutableStateFlow(directory), MutableStateFlow(LocalDate.of(2026, 11, 9)), MutableSharedFlow(),
            name = { it.name },
        )
        var drawn = emptyList<Triple<String, Int, Boolean>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            week.collect { drawn = it.week.values.flatten().map { occurrence -> Triple(occurrence.clubName, occurrence.color, occurrence.isIgnored) } }
        }
        val chess = listOf(Triple("測試棋藝社", 0xD35400, false))
        assertEquals(chess, drawn)

        shown.value = penPalOn("1142", listOf(PenPalClub(9001, "#D35400")))
        assertEquals(emptyList<Triple<String, Int, Boolean>>(), drawn)

        shown.value = penPalOn("1151", listOf(PenPalClub(9001, "#D35400")))
        assertEquals(chess, drawn)
        shown.value = penPalOn("1151", emptyList())
        assertEquals("a pen pal who stopped sharing clubs", emptyList<Triple<String, Int, Boolean>>(), drawn)
    }

    @Test
    fun `a week drawn for one class table's clubs draws none on another it has not followed yet`() {
        val lin = penPalOn("1151", listOf(PenPalClub(9001, "#D35400")))
        val drawn = mapOf(1 to emptyList<ClubOccurrence>())
        val week = PenPalClubWeek(lin.sharedClubs, drawn)

        assertEquals(drawn, week.on(lin))
        assertEquals(emptyMap<Int, List<ClubOccurrence>>(), week.on(penPalOn("1142", listOf(PenPalClub(9001, "#D35400")))))
        assertEquals(emptyMap<Int, List<ClubOccurrence>>(), week.on(penPalOn("1151", listOf(PenPalClub(9001, "#2ECC71")))))
        assertEquals(emptyMap<Int, List<ClubOccurrence>>(), week.on(lin.copy(person = null)))
    }
}
