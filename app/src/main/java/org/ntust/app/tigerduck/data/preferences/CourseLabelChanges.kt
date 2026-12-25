package org.ntust.app.tigerduck.data.preferences

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge

/** Each turn of a setting that writes a course's name or room another way, with nothing to fetch. */
internal val AppPreferences.courseLabelsChanged: Flow<Unit>
    get() = merge(useEnglishCourseAbbreviationChanged, useEnglishClassroomAbbreviationChanged, classroomMandarinDisplayChanged)
