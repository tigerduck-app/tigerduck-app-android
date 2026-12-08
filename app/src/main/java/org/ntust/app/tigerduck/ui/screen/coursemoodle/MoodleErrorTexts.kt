package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.content.res.Resources
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.replaceIosArg

/** The SSO sign-in's refusal for [moodleErrorText]: the school's own reason when it gave one. */
internal fun ssoRejectedText(resources: Resources, reason: String?): String =
    reason?.takeIf { it.isNotBlank() }
        ?.let { resources.getString(R.string.error_moodle_sso_rejected_with_reason).replaceIosArg(1, it) }
        ?: resources.getString(R.string.error_moodle_sso_rejected)
