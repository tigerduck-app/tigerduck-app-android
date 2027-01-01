package org.ntust.app.tigerduck.ui.navigation

import org.ntust.app.tigerduck.data.model.AppFeature

/** The page [AppFeature] opens: a tab's, More's card's, a Home shortcut's; "Coming soon" for one not shipped. */
fun AppFeature.toRoute(): String = when (this) {
    AppFeature.HOME -> Screen.Home.route
    AppFeature.CLASS_TABLE -> Screen.ClassTable.route
    AppFeature.CALENDAR -> Screen.Calendar.route
    AppFeature.ANNOUNCEMENTS -> Screen.Announcements.route
    AppFeature.SCHOOL_MAIL -> Screen.SchoolMail.route
    AppFeature.LIBRARY -> Screen.Library.route
    AppFeature.SCORE -> Screen.Score.route
    AppFeature.INFORMATION_SYSTEM -> Screen.InformationSystem.route
    AppFeature.COURSE_EVALUATION -> Screen.CourseEvaluation.route
    AppFeature.EMPTY_CLASSROOM -> Screen.EmptyClassroom.route
    AppFeature.PEN_PALS -> Screen.PenPals.route
    AppFeature.MORE -> Screen.More.route
    AppFeature.SETTINGS -> Screen.Settings.route
    else -> "placeholder/$id"
}
