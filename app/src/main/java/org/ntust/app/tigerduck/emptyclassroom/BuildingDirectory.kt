package org.ntust.app.tigerduck.emptyclassroom

/**
 * The building section for a day and period: every building with rooms that day, built from the
 * rooms returned rather than the site's list, which also names buildings without rooms in the
 * booking system.
 */
data class BuildingDirectory(val buildings: List<Building>) {
    data class Building(
        val code: String,
        /** The building's rooms free at the period; null until its rooms have been read. */
        val free: List<RoomUsage>?,
    )

    data class Floor(val level: Int, val rooms: List<RoomUsage>) {
        val label: String get() = RoomPlace.floorLabel(level)
    }

    /** The building's free rooms by floor, lowest first, each floor in room order. */
    fun floors(code: String): List<Floor> {
        val building = buildings.firstOrNull { it.code == code } ?: return emptyList()
        return building.free.orEmpty()
            .map { it to RoomPlace.of(it.room) }
            .groupBy { (_, place) -> place?.level ?: 1 }
            .toSortedMap()
            .map { (level, rooms) ->
                Floor(
                    level,
                    rooms.sortedWith(
                        compareBy<Pair<RoomUsage, RoomPlace?>> { it.second?.number ?: 0 }
                            .thenBy { it.first.room },
                    ).map { it.first },
                )
            }
    }

    /** Up to [limit] other buildings with a free room, nearest first. */
    fun nearby(code: String, limit: Int = 2): List<Building> = buildings
        .filter { it.code != code && !it.free.isNullOrEmpty() }
        .sortedWith(
            compareBy<Building> { CampusWalk.metres(code, it.code) ?: Double.POSITIVE_INFINITY }
                .thenBy { it.code },
        )
        .take(limit)

    /**
     * The user's last pick while it has rooms that day, else of the buildings that may have a free
     * room, or of all when none does, the nearest to [near], a building the user has class in.
     */
    fun defaultBuilding(picked: String?, near: String?): String? {
        buildings.firstOrNull { it.code == picked }?.let { return it.code }
        val open = buildings.filter { it.free?.isEmpty() != true }.ifEmpty { buildings }
        return open.minByOrNull { building -> near?.let { CampusWalk.metres(it, building.code) } ?: Double.POSITIVE_INFINITY }?.code
    }

    companion object {
        /** The buildings classes are held in most, which come first until the user moves them. */
        val USUAL_ORDER = listOf("TR", "IB", "T4", "T3", "EE", "E1", "E2")

        /** The buildings of [usage], in the user's [order]. While it is still being read, the usual ones are there without their rooms. */
        fun of(usage: CampusUsage, period: Int, order: List<String> = emptyList()): BuildingDirectory {
            val byBuilding = usage.rooms.groupBy { it.building }.toMutableMap()
            val codes = byBuilding.keys.toMutableSet()
            if (!usage.isComplete) {
                codes += USUAL_ORDER
                // The site lists rooms by code, so the next page may go on with the last one's building.
                usage.rooms.lastOrNull()?.let { byBuilding.remove(it.building) }
            }
            return BuildingDirectory(
                ordered(codes, order).map { code -> Building(code, byBuilding[code]?.filter { it.isFree(period) }) },
            )
        }

        /** [codes] as [order] has them, then the usual ones, then the rest by code. */
        fun ordered(codes: Set<String>, order: List<String>): List<String> {
            val known = order + USUAL_ORDER
            return codes.sortedWith(compareBy<String> { code -> known.indexOf(code).let { if (it < 0) known.size else it } }.thenBy { it })
        }

        /** The whole [order] once the buildings [shown] stand as [moved]: one not shown that day keeps its place. */
        fun reordered(order: List<String>, shown: List<String>, moved: List<String>): List<String> {
            val next = moved.iterator()
            return ordered((order + shown + USUAL_ORDER).toSet(), order).map { if (it in shown && next.hasNext()) next.next() else it }
        }

        private val RoomUsage.building: String get() = RoomPlace.of(room)?.building ?: room
    }
}
