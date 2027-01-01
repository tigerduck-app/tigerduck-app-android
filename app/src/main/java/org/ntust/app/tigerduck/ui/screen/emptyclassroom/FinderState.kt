package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import org.ntust.app.tigerduck.emptyclassroom.BuildingDirectory
import org.ntust.app.tigerduck.emptyclassroom.CampusUsage
import org.ntust.app.tigerduck.emptyclassroom.ClassStop
import org.ntust.app.tigerduck.emptyclassroom.EmptyClassroomSchedule
import org.ntust.app.tigerduck.emptyclassroom.RoomUsage
import org.ntust.app.tigerduck.ui.component.ServerStatus
import java.time.LocalDate
import java.time.LocalDateTime

/** What the finder shows under its day and period pickers. */
sealed interface FinderContent {
    data object Loading : FinderContent

    /** [fetchedAtMs] is null while the day is still being read, its first pages on screen. */
    data class Rooms(val usage: CampusUsage, val fetchedAtMs: Long?) : FinderContent

    /** A weekend, or a weekday the site answers with no rooms. */
    data object NoData : FinderContent

    data class Failed(val offline: Boolean) : FinderContent
}

data class FinderState(
    val now: LocalDateTime,
    val selectedDay: LocalDate,
    val selectedPeriod: Int = 0,
    val content: FinderContent = FinderContent.Loading,
    /** The user's classes on [selectedDay]. */
    val classes: List<ClassStop> = emptyList(),
    val pickedBuilding: String? = null,
    /** The order the user dragged the buildings into; see [BuildingDirectory.ordered]. */
    val buildingOrder: List<String> = emptyList(),
    /** A pull's spinner. */
    val isRefreshing: Boolean = false,
    /** The ⋮'s Open in Browser: see [FinderEnvironment.opensWebPage]. */
    val opensWebPage: Boolean = true,
    /** The day on screen is being read, whatever of it shows already. */
    val isReading: Boolean = false,
    /** Whether the last read failed for want of a network, for the buildings it left unread. */
    val isOffline: Boolean = false,
    /**
     * How the room booking site answered the last read, for the header's dot: a read that fails
     * keeps the day already on screen, and only the dot then says so.
     */
    val siteStatus: ServerStatus = ServerStatus.UNKNOWN,
    /** When the day on screen was read, for the dot's last sync; null for a day nothing was read for. */
    val syncedAtMs: Long? = null,
    val nextWeekday: LocalDate? = null,
    /**
     * The room whose sheet is open. Only its name is kept, so the sheet shows the room as the
     * latest read has it; another day, or rooms without it, close the sheet.
     */
    val openRoomName: String? = null,
) {
    val today: LocalDate get() = now.toLocalDate()

    /** Today and the 13 days after it. */
    val days: List<LocalDate>
        get() = (0 until EmptyClassroomSchedule.DAY_COUNT).map { today.plusDays(it.toLong()) }

    val isShowingToday: Boolean get() = selectedDay == today

    /** Periods already over on the day shown: none on a later day. */
    val endedPeriods: Int get() = if (isShowingToday) EmptyClassroomSchedule.endedPeriods(now) else 0

    /** The period in progress, or the next in a break, today only. */
    val currentPeriod: Int? get() = if (isShowingToday) EmptyClassroomSchedule.upcomingPeriod(now) else null

    val usage: CampusUsage? get() = (content as? FinderContent.Rooms)?.usage

    /** Every building with rooms that day, null before any is read. */
    val directory: BuildingDirectory? get() = usage?.let { BuildingDirectory.of(it, selectedPeriod, buildingOrder) }

    /** The building of [directory] on screen: the one picked, else the nearest to the coming class, or to the day's last once all are over. */
    fun shownBuilding(directory: BuildingDirectory): String? {
        val coming = classes.filter { it.lastPeriod >= selectedPeriod }.minByOrNull { it.firstPeriod }
        return directory.defaultBuilding(pickedBuilding, near = (coming ?: classes.maxByOrNull { it.lastPeriod })?.place?.building)
    }

    /** The room whose sheet is open, as the rooms on screen have it. */
    val openRoom: RoomUsage? get() = openRoomName?.let { name -> usage?.rooms?.firstOrNull { it.room == name } }
}
