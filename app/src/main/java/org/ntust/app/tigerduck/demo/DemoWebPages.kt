package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.auth.session.AccountSession

/**
 * Whether a page offers its page on the school's site, "Open in browser" in its ⋮: not to the
 * demo account, whose pages show the device's sample data and which the browser signs in to no
 * school site, as on the iPhone (tigerduck-app#1181).
 */
val AccountSession.opensSchoolWebPages: Boolean get() = !isDemo

/** Whether a page may look a course up in the school's course query: not for the demo account, for which nothing goes out. */
val AccountSession.looksUpCourses: Boolean get() = !isDemo
