// Snow on Home while the portal turns it on (`snow` in GET /v4/app-home) and the stored answer is
// fresh, as the iPhone's HomeSnow (tigerduck-app#1241): falling snow over the content, which the
// system's remove-animations setting stops, and a bank behind it.

package org.ntust.app.tigerduck.ui.screen.home.snow

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.apphome.AppHome
import org.ntust.app.tigerduck.apphome.AppHomeStore
import org.ntust.app.tigerduck.debug.HomeSnowOverride
import org.ntust.app.tigerduck.ui.component.FlashHighlight
import javax.inject.Inject

/**
 * Whether Home snows: the portal's Snow switch in the answer while fresh ([AppHomeStore.fresh],
 * the 7 days the greetings use), or, in a debug build, [forced] on ([HomeSnowOverride]).
 */
@HiltViewModel
class HomeSnowViewModel internal constructor(
    private val fresh: () -> AppHome?,
    /** Moves as an answer comes in, so the switch shows at once. */
    val revision: StateFlow<Long>,
    val forced: StateFlow<Boolean>,
) : ViewModel() {
    @Inject constructor(store: AppHomeStore, @ApplicationContext context: Context) : this(
        fresh = store::fresh,
        revision = store.revision,
        forced = HomeSnowOverride.on(context),
    )

    fun snowing(): Boolean = forced.value || fresh()?.snow == true
}

/** Whether Home snows, read again at each of Home's minute ticks ([clockVersion]) and as an answer comes in. */
@Composable
internal fun homeSnowing(clockVersion: Long, viewModel: HomeSnowViewModel): Boolean {
    val revision by viewModel.revision.collectAsStateWithLifecycle()
    val forced by viewModel.forced.collectAsStateWithLifecycle()
    return remember(clockVersion, revision, forced) { viewModel.snowing() }
}

/** The tags tests find the bank and the fall by. */
internal object HomeSnowTags {
    const val BANK = "homeSnowBank"
    const val FALL = "homeSnowfall"
}

/**
 * [content], Home's page, with the bank behind it and the fall over it while [snowing]; the fall
 * only while the system plays animations. Both are hidden from TalkBack and take no touches. The
 * page keeps its place whether it snows or not, so its state stays as the switch turns.
 */
@Composable
internal fun HomeSnowLayers(snowing: Boolean, content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Box(Modifier.fillMaxSize()) {
        if (snowing) {
            SnowBank(dark, Modifier.align(Alignment.BottomCenter).testTag(HomeSnowTags.BANK).semantics { hideFromAccessibility() })
        }
        content()
        if (snowing) FallUnlessStill(dark)
    }
}

/** The fall over the page, while the system plays animations. */
@Composable
private fun BoxScope.FallUnlessStill(dark: Boolean) {
    if (!rememberAnimationsOn()) return
    Snowfall(dark, Modifier.matchParentSize().testTag(HomeSnowTags.FALL).semantics { hideFromAccessibility() })
}

/** Whether the system plays animations ([FlashHighlight.animationsOn]), followed as the setting changes. */
@Composable
private fun rememberAnimationsOn(): Boolean {
    val context = LocalContext.current.applicationContext
    var on by remember(context) { mutableStateOf(FlashHighlight.animationsOn(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                on = FlashHighlight.animationsOn(context)
            }
        }
        val scale = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(scale, false, observer)
        // Read again now it listens: a change between the first read and here is not missed.
        on = FlashHighlight.animationsOn(context)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return on
}
