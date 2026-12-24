package org.ntust.app.tigerduck.ui.screen.onboarding

/**
 * What the privacy page says in this build. The other flavor ships a same-named object.
 *
 * [VERSION] is the page's present version. Raise it, past both flavors' last, when what the policy
 * covers changes for this build's students, and set [whatChanged]: whoever agreed to an older one
 * is shown the page once more ([PrivacyPageState]).
 * 0 is the page as it always was: this build sends no crash reports, so what 1 tells the Play
 * build's students of is not true here.
 */
internal object PrivacyPageBuild {
    const val VERSION = 0

    /** The text that says what changed, for a student shown the page again; null shows none. */
    val whatChanged: Int? = null

    /** Whether the page asks about usage analytics, which only the Play build has. */
    const val OFFERS_ANALYTICS = false
}
