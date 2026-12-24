package org.ntust.app.tigerduck.ui.screen.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.ntust.app.tigerduck.data.preferences.AppPreferences

/**
 * Whether the privacy page is to be shown again, on its own, because it changed since the student
 * agreed to it (#877): the version agreed to is stored, and an install that finished the wizard
 * before it was reads 0, older than any change.
 *
 * Apart from the wizard's own revision ([AppPreferences.ONBOARDING_VERSION]): raising that walks a
 * student through every page, and holds back what waits for the wizard, crash reports and Home's
 * settings among it. This page holds back nothing of the sort: all stays as the student had it.
 *
 * [mayShow] says whether it is this page's turn. [current] is this build's version of it.
 */
class PrivacyPageState internal constructor(
    private val prefs: AppPreferences,
    private val current: Int = PrivacyPageBuild.VERSION,
    private val mayShow: () -> Boolean,
) {
    private var agreedTo by mutableIntStateOf(prefs.privacyPageVersion)
    private var postponed by mutableStateOf(false)

    /**
     * Whether this run still owes the launch's notification prompt, which waited for this page to
     * close: the page, unlike the wizard, has no permission step. In memory, as a start asks anew.
     */
    var owesNotificationAsk by mutableStateOf(false)
        private set

    /** The launch's notification prompt was seen to, asked or not needed. */
    fun notificationAskDone() {
        owesNotificationAsk = false
    }

    val isDue: Boolean get() = agreedTo < current && !postponed && mayShow()

    /** The student agreed, here or on the wizard's page. A newer version agreed to before a downgrade stays. */
    fun agree() {
        if (agreedTo >= current) return
        if (isDue) owesNotificationAsk = true
        agreedTo = current
        prefs.privacyPageVersion = current
    }

    /** Later: closed for this process, and nothing stored, so the next start asks again. */
    fun postpone() {
        if (isDue) owesNotificationAsk = true
        postponed = true
    }

    /** Reads the stored version again, after a full reset. */
    fun reload() {
        agreedTo = prefs.privacyPageVersion
        postponed = false
        owesNotificationAsk = false
    }
}
