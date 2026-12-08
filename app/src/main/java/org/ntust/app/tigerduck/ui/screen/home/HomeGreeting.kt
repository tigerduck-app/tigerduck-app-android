// Home's title: the portal's greeting while one of its rules matches (Greeting, MOCK-SPEC 3.4), as
// the iPhone's HomeGreetingText, else the built-in greeting by the hour.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.apphome.AppHome
import org.ntust.app.tigerduck.apphome.AppHomeStore
import org.ntust.app.tigerduck.apphome.Greeting
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import javax.inject.Inject

/**
 * What Home's greeting reads: the portal's answer while fresh ([AppHomeStore.fresh]), this
 * device's id ([PushIdentity], which seeds the draw as the iPhone's backend identity does), the
 * language the app shows and the app's clock.
 */
@HiltViewModel
class HomeGreetingViewModel internal constructor(
    private val fresh: () -> AppHome?,
    /** Moves as an answer comes in, so Home shows it without waiting for the next minute. */
    val revision: StateFlow<Long>,
    private val device: () -> String,
    private val languageTag: () -> String,
    private val now: () -> Instant,
) : ViewModel() {
    // The device id was read as the backend's token manager was built, before Home, so asking it
    // again here costs no disk read.
    @Inject constructor(store: AppHomeStore, identity: PushIdentity, prefs: AppPreferences) : this(
        fresh = store::fresh,
        revision = store.revision,
        device = identity::uuid,
        languageTag = { AppLanguageManager.uiLanguageTag(prefs.appLanguage) },
        now = AppClock::instant,
    )

    /** The portal's greeting now; null for the built-in one. */
    fun portalGreeting(): String? =
        Greeting.text(Greeting.Moment.at(now()), fresh(), device(), Greeting.language(languageTag()))

    /** Taipei's hour now, which the built-in greeting goes by. */
    fun hour(): Int = now().atZone(TaipeiClock.zone).hour
}

/**
 * The greeting Home shows, read again at each of Home's minute ticks ([clockVersion]), so a window
 * that starts or ends while Home is open changes it, and as an answer comes in.
 */
@Composable
internal fun homeGreeting(clockVersion: Long, viewModel: HomeGreetingViewModel): String {
    val revision by viewModel.revision.collectAsStateWithLifecycle()
    val (portal, hour) = remember(clockVersion, revision) { viewModel.portalGreeting() to viewModel.hour() }
    return portal ?: builtInGreeting(hour)
}

/**
 * The built-in greeting by Taipei's [hour]: Android's own bands, "Still up?" to 6:00 and good
 * evening from 18:00. The iPhone has good evening from 18:00 to 5:00 and no "Still up?"; which
 * both follow is the owner's to decide (#858), so Android keeps its bands until then.
 */
@Composable
private fun builtInGreeting(hour: Int): String = when {
    hour < 6 -> stringResource(R.string.greeting_very_early)
    hour < 12 -> stringResource(R.string.greeting_morning)
    hour < 18 -> stringResource(R.string.greeting_afternoon)
    else -> stringResource(R.string.greeting_evening)
}
