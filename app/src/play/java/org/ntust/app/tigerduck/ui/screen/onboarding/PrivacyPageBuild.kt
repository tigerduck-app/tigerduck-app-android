package org.ntust.app.tigerduck.ui.screen.onboarding

import org.ntust.app.tigerduck.R

/**
 * What the privacy page says in this build. The other flavor ships a same-named object.
 *
 * [VERSION] is the page's present version. Raise it, past both flavors' last, when what the policy
 * covers changes for this build's students, and set [whatChanged]: whoever agreed to an older one
 * is shown the page once more ([PrivacyPageState]).
 * 1 is the crash reports (#850), which students who set the app up before them were never told of.
 */
internal object PrivacyPageBuild {
    const val VERSION = 1

    /** The text that says what changed, for a student shown the page again; null shows none. */
    val whatChanged: Int? = R.string.onboarding_privacy_changed_crash_reports

    /** Whether the page asks about usage analytics, which only the Play build has. */
    const val OFFERS_ANALYTICS = true
}
