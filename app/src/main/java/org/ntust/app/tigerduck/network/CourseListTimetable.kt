// The rooms course selection's list gives, from the timetable at the end of its page. As iOS
// `CourseListTimetable` and `ListedRooms` (tigerduck-app#1316, #1323).

package org.ntust.app.tigerduck.network

import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.network.model.CourseSearchResult
import org.ntust.app.tigerduck.shared.Course

/** Rooms by course number, then by `day-period` as [Course.classroomMap] is, Monday as 1. */
internal typealias RoomsByCourse = Map<String, Map<String, String>>

internal object CourseListTimetable {
    // The period, its hours and the week's seven days.
    private const val CELLS = 9
    private const val CELLS_BEFORE_DAYS = 2

    private val ROW = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val CELL = Regex("<td[^>]*>(.*?)</td>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val LINE_BREAK = Regex("</?br\\s*/?>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]*>")
    private val SPACES = Regex("[\\s\\u00A0\\u3000]+")

    /**
     * The room of each period in [html], a list page without its comments. A cell reads
     * `course name<br>room<br>`, the next term's before the course query has them, and names no
     * course number, so two listed courses of one name get no room.
     */
    fun rooms(html: String): RoomsByCourse {
        val rows = ROW.findAll(html).map { row -> CELL.findAll(row.groupValues[1]).map { it.groupValues[1] }.toList() }.toList()
        val courseNos = rows.filter { it.size > 1 && CourseService.isCourseNo(textOf(it[0])) }
            .groupBy({ textOf(it[1]) }, { textOf(it[0]) })
            .filterValues { it.size == 1 }
        val rooms = mutableMapOf<String, MutableMap<String, String>>()
        for (cells in rows.filter { it.size == CELLS }) {
            val period = textOf(cells[0])
            if (period !in AppConstants.Periods.chronologicalOrder) continue
            cells.drop(CELLS_BEFORE_DAYS).forEachIndexed { index, cell ->
                cell.split(LINE_BREAK).map(::textOf).zipWithNext { name, room ->
                    val courseNo = courseNos[name]?.single()
                    if (courseNo != null && room.isNotEmpty()) rooms.getOrPut(courseNo, ::mutableMapOf)["${index + 1}-$period"] = room
                }
            }
        }
        return rooms
    }

    private fun textOf(fragment: String): String = fragment.replace(TAG, " ").decodeHtmlEntities().replace(SPACES, " ").trim()
}

/**
 * A term's rooms from the last list the site gave. Once that list [isFresh] no more, a room the
 * course query names may be the newer one.
 */
internal data class ListedRooms(val byCourse: RoomsByCourse = emptyMap(), val isFresh: Boolean = false) {
    /**
     * [rows], the course query's for [courseNo], with the list's rooms ahead of their own: a row
     * whose periods meet in several rooms is split, one row to a room, as the query itself does.
     * [display] is what a listed room is shown as, as the rows' own rooms already are.
     */
    fun over(rows: List<CourseSearchResult>, courseNo: String, display: (String) -> String = { it }): List<CourseSearchResult> {
        val listed = byCourse[courseNo].orEmpty()
        return if (listed.isEmpty()) rows else rows.flatMap { withRooms(it, listed, display) }
    }

    private fun withRooms(row: CourseSearchResult, listed: Map<String, String>, display: (String) -> String): List<CourseSearchResult> {
        val named = Course.splitRooms(row.classRoomNo.orEmpty()).isNotEmpty()
        if (named && !isFresh) return listOf(row)
        val byRoom = row.node.orEmpty().split(",").groupBy { item ->
            CourseService.parseNodeToSchedule(item).firstNotNullOfOrNull { (day, periods) -> listed["$day-${periods.first()}"] }
        }
        return byRoom.map { (room, items) ->
            row.copy(node = items.joinToString(","), classRoomNo = room?.let(display) ?: row.classRoomNo)
        }
    }

    companion object {
        /** How long a list counts as what the school says now, as iOS `enrolledCoursesFreshness`. */
        const val FRESH_MS = 24 * 60 * 60 * 1000L
    }
}

/** [semester]'s rooms from course selection's last list, which go ahead of the course query's. */
internal suspend fun DataCache.listedRooms(semester: String): ListedRooms {
    val byCourse = loadListedRooms()[semester] ?: return ListedRooms()
    val age = System.currentTimeMillis() - (selectionAnswerIn(semester)?.atMs ?: 0L)
    return ListedRooms(byCourse, isFresh = age in 0..ListedRooms.FRESH_MS)
}
