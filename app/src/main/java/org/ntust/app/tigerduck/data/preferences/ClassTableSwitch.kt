package org.ntust.app.tigerduck.data.preferences

import kotlinx.coroutines.flow.StateFlow

/** The class table's switches that follow the student, by their keys in the `schedule_display` document (iOS's `ScheduleDisplayDocument.Flag`). */
enum class ClassTableSwitch(val wire: String, val default: Boolean) {
    ALL_PERIODS("periods_abc", false),
    ROOM("room", true),
    PIN_TODAY("pin_today", false),
    OUTLINE_REQUIRED("outline_required", false),
    WITHDRAWN("withdrawn", false),
}

/** Whether [switch] is on, as the class table and Settings follow it. */
internal fun AppPreferences.shown(switch: ClassTableSwitch): StateFlow<Boolean> = when (switch) {
    ClassTableSwitch.ALL_PERIODS -> alwaysShowAllPeriodsFlow
    ClassTableSwitch.ROOM -> showClassroomInClassTableFlow
    ClassTableSwitch.PIN_TODAY -> pinTodayCoursesOnClassTableFlow
    ClassTableSwitch.OUTLINE_REQUIRED -> outlineRequiredCoursesFlow
    ClassTableSwitch.WITHDRAWN -> showWithdrawnCourses.flow
}

/** Shows [switch] as [on] here; an edit by the user goes through `DisplayEdits`, which stamps it. */
internal fun AppPreferences.show(switch: ClassTableSwitch, on: Boolean) = when (switch) {
    ClassTableSwitch.ALL_PERIODS -> alwaysShowAllPeriods = on
    ClassTableSwitch.ROOM -> showClassroomInClassTable = on
    ClassTableSwitch.PIN_TODAY -> pinTodayCoursesOnClassTable = on
    ClassTableSwitch.OUTLINE_REQUIRED -> outlineRequiredCourses = on
    ClassTableSwitch.WITHDRAWN -> showWithdrawnCourses.value = on
}
