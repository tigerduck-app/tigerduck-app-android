package org.ntust.app.tigerduck.data.preferences

import kotlinx.coroutines.flow.StateFlow

/**
 * The class table's switches that follow the student, by their keys in the `schedule_display`
 * document (iOS's `ScheduleDisplayDocument.Flag`) and the ones [AppPreferences] keeps them under.
 */
enum class ClassTableSwitch(val wire: String, val default: Boolean, val stored: String) {
    ALL_PERIODS("periods_abc", false, "alwaysShowPeriodsABC"),
    ROOM("room", true, "showClassroomInClassTable"),
    PIN_TODAY("pin_today", false, "pinTodayCoursesOnClassTable"),
    OUTLINE_REQUIRED("outline_required", false, "outlineRequiredCourses"),
    WITHDRAWN("withdrawn", false, "showWithdrawnCourses"),
}

/** Whether [switch] is on, as the class table and Settings follow it. */
internal fun AppPreferences.shown(switch: ClassTableSwitch): StateFlow<Boolean> = when (switch) {
    ClassTableSwitch.ALL_PERIODS -> alwaysShowAllPeriodsFlow
    ClassTableSwitch.ROOM -> showClassroomInClassTableFlow
    ClassTableSwitch.PIN_TODAY -> pinTodayCoursesOnClassTableFlow
    ClassTableSwitch.OUTLINE_REQUIRED -> outlineRequiredCoursesFlow
    ClassTableSwitch.WITHDRAWN -> showWithdrawnCourses.flow
}
