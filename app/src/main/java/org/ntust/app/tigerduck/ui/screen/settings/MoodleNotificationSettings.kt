// The Moodle notification preferences page's state, as iOS's MoodleNotificationSettings: the
// matrix as the server last answered it, the method the switches show, and one read or write at a
// time, since each write sends the whole processor list of its row.

package org.ntust.app.tigerduck.ui.screen.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationPreferences
import org.ntust.app.tigerduck.shared.account.SignIn

/** The read and the write the page makes: Moodle's, in the language the page opened in; a stand-in in tests. */
internal interface MoodleNotificationApi {
    suspend fun load(): MoodleNotificationMatrix

    /** Throws [CancellationException], sending nothing, once [signIn] has ended. */
    suspend fun save(preference: MoodleNotificationMatrix.Preference, signIn: SignIn)
}

/** What the page shows. */
internal data class MoodleNotificationPage(
    /** The server's matrix; null before the first read, and after a failed write whose outcome no read has shown. */
    val matrix: MoodleNotificationMatrix? = null,
    val chosenMethod: String? = null,
    val loadFailure: Throwable? = null,
    /** A read or a write is out: no switch changes until it ends. */
    val isBusy: Boolean = false,
    /** The sign-in the page opened under had ended by its read: the page leaves. */
    val signInEnded: Boolean = false,
    /** Why the last write failed, until the page has said so. */
    val saveFailure: Throwable? = null,
) {
    /** The method the switches show: the one chosen while the matrix has it, else its first. */
    val method: String?
        get() {
            val ids = matrix?.methods?.map { it.id }.orEmpty()
            return chosenMethod?.takeIf { it in ids } ?: ids.firstOrNull()
        }

    fun isOn(preference: MoodleNotificationMatrix.Preference): Boolean = method in preference.enabled

    /**
     * Locked by the site, not listed for the row, under Moodle's "Disable notifications", or while a
     * read or write runs, a switch stays. Moodle's own page draws no switch for a method its row does
     * not list, and the write sends only the listed ones ([MoodleNotificationPreferences.enabledValue]),
     * so a change there would be lost.
     */
    fun canChange(preference: MoodleNotificationMatrix.Preference): Boolean {
        val shown = matrix ?: return false
        val method = method ?: return false
        return !isBusy && !shown.disablesAll && method in preference.processors && method !in preference.locked
    }
}

/**
 * The page's state under [signIn], the sign-in it opened in: nothing read for another is shown.
 * [scope] runs the writes, so leaving the page stops one not yet sent.
 */
internal class MoodleNotificationSettings(
    private val signIn: SignIn,
    private val api: MoodleNotificationApi,
    private val scope: CoroutineScope,
) {
    private val _page = MutableStateFlow(MoodleNotificationPage())
    val page: StateFlow<MoodleNotificationPage> = _page.asStateFlow()

    fun choose(method: String) = _page.update { it.copy(chosenMethod = method) }

    fun dismissSaveFailure() = _page.update { it.copy(saveFailure = null) }

    /** Reads the matrix. Skipped while a write runs: the write reads it again when it ends. */
    suspend fun load() {
        if (!signIn.isCurrent) {
            _page.update { it.copy(signInEnded = true) }
            return
        }
        var started = false
        _page.update {
            started = !it.isBusy
            if (started) it.copy(isBusy = true, loadFailure = null) else it
        }
        if (!started) return
        try {
            show(api.load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _page.update { it.copy(loadFailure = e) }
        } finally {
            _page.update { it.copy(isBusy = false) }
        }
    }

    /**
     * Turns the shown method of row [key] [on]: the switch moves at once, and every switch waits
     * for the write and the read after it. Null when the row cannot change now.
     */
    fun set(on: Boolean, key: String): Job? {
        val now = _page.value
        val before = now.matrix ?: return null
        val preference = before.preference(key)?.takeIf(now::canChange) ?: return null
        val method = now.method ?: return null
        val changed = preference.setting(method, on)
        _page.value = now.copy(matrix = before.replacing(changed), isBusy = true)
        return scope.launch { save(changed, restoring = before) }
    }

    private suspend fun save(preference: MoodleNotificationMatrix.Preference, restoring: MoodleNotificationMatrix) {
        try {
            val stored = try {
                api.save(preference, signIn)
                true
            } catch (e: CancellationException) {
                // Not sent, its sign-in over or the page gone: the switch goes back, unsaid.
                show(restoring)
                return
            } catch (e: Exception) {
                show(restoring)
                _page.update { it.copy(saveFailure = e) }
                false
            }
            reloadAfterWrite(stored)
        } finally {
            _page.update { it.copy(isBusy = false) }
        }
    }

    private suspend fun reloadAfterWrite(stored: Boolean) {
        try {
            show(api.load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stored) return
            // Moodle may have stored a write that failed on its way back, and a later write sends
            // the whole processor list, so the old switches must not stay editable.
            if (signIn.isCurrent) _page.update { it.copy(matrix = null, loadFailure = e) }
        }
    }

    private fun show(matrix: MoodleNotificationMatrix) {
        if (signIn.isCurrent) _page.update { it.copy(matrix = matrix) }
    }
}
