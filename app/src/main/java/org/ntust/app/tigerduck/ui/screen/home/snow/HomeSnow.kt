// Snow while the portal turns it on (`snow` in GET /v4/app-home) and the stored answer is fresh, as
// the iPhone's HomeSnowfall (tigerduck-app#1244, #1322): snow falling over the whole app from Home, which
// the system's remove-animations setting stops, and a bank behind Home's content, which fades out
// over the next page once Home is left.

package org.ntust.app.tigerduck.ui.screen.home.snow

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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

/** Whether Home snows, read again at each minute tick ([clockVersion]) and as an answer comes in. */
@Composable
internal fun homeSnowing(clockVersion: Long, viewModel: HomeSnowViewModel): Boolean {
    val revision by viewModel.revision.collectAsStateWithLifecycle()
    val forced by viewModel.forced.collectAsStateWithLifecycle()
    return remember(clockVersion, revision, forced) { viewModel.snowing() }
}

/** The tags tests find the bank, its copy on the page after Home, and the fall by. */
internal object HomeSnowTags {
    const val BANK = "homeSnowBank"
    const val BANK_COPY = "homeSnowBankCopy"
    const val FALL = "homeSnowfall"
}

/**
 * Home's snow bank as it was when the app left Home, fading out over a second on the page it went
 * to. [HomeSnowfall] plays it; every page draws it ([HomeSnowBankFading]).
 */
@Stable
internal class HomeSnowBankFade {
    var opacity by mutableFloatStateOf(0f)
        private set

    /** The page Home was left from, itself or one opened over it, which draws no copy. */
    var leftPage: String? by mutableStateOf(null)
        private set

    /** Counts the times Home was left while it snowed: each plays the fade from its start. */
    var timesLeft by mutableIntStateOf(0)
        private set
    val shows: Boolean by derivedStateOf { opacity > 0f }

    /** Whether the system plays animations; with none, the bank goes with Home. */
    var plays = true

    /** Home left from [page]. The copy shows from here, so the page after opens on it. */
    fun leave(page: String?) {
        if (!plays) return
        leftPage = page
        opacity = 1f
        timesLeft++
    }

    /** Fades the copy of the latest [leave]. One left behind by a newer, not yet called off, no longer writes. */
    suspend fun play() {
        val time = timesLeft
        animate(1f, 0f, animationSpec = tween(FADE_MILLIS, easing = { it * it * (3 - 2 * it) })) { value, _ ->
            if (time == timesLeft) opacity = value
        }
    }
}

/** The fade every page of the app's own navigation draws; null outside [HomeSnowfall] and within a page. */
internal val LocalHomeSnowBankFade = staticCompositionLocalOf<HomeSnowBankFade?> { null }

/**
 * [content], the whole app, with snow falling over it from the time [onHome] is while [snowing]:
 * over the bottom bar and every page, as one fall. Once Home is left or the snow turned off, no new
 * flake starts and those in the air fall out over whichever page shows, and then the fall is gone.
 * Hidden from TalkBack, it takes no touches, and there is none while the system plays no animations.
 */
@Composable
internal fun HomeSnowfall(
    onHome: Boolean,
    snowing: Boolean,
    fade: HomeSnowBankFade = remember { HomeSnowBankFade() },
    content: @Composable () -> Unit,
) {
    val animated = rememberAnimationsOn()
    val emitting = onHome && snowing && animated
    var falling by remember { mutableStateOf(false) }
    SideEffect {
        fade.plays = animated
        if (emitting) falling = true
    }
    LaunchedEffect(fade.timesLeft) { if (fade.timesLeft > 0) fade.play() }
    Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
        CompositionLocalProvider(LocalHomeSnowBankFade provides fade, content = content)
        if (falling && animated) {
            Snowfall(
                emitting = emitting,
                dark = onDarkPage(),
                onEmpty = { falling = false },
                modifier = Modifier.matchParentSize().testTag(HomeSnowTags.FALL).semantics { hideFromAccessibility() },
            )
        }
    }
}

/**
 * [content], Home's page, with the bank behind it while [snowing], fading in over a second as Home
 * opens or the snow turns on, and out as it turns off. Hidden from TalkBack. The page keeps its
 * place whether it snows or not, so its state stays as the switch turns.
 */
@Composable
internal fun HomeWithSnowBank(snowing: Boolean, content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = snowing
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(FADE_MILLIS, easing = EaseInOut)),
            exit = fadeOut(tween(FADE_MILLIS, easing = EaseInOut)),
        ) {
            SnowBank(onDarkPage(), Modifier.testTag(HomeSnowTags.BANK).semantics { hideFromAccessibility() })
        }
        content()
    }
}

/**
 * Over the page [page], Home's bank fading out after the app left Home ([fade]), in the
 * place it had there; nothing over Home itself ([isHome]) or the page Home was left from.
 */
@Composable
internal fun BoxScope.HomeSnowBankFading(fade: HomeSnowBankFade, page: String, isHome: Boolean) {
    if (isHome || !fade.shows || page == fade.leftPage) return
    SnowBank(
        onDarkPage(),
        Modifier
            .align(Alignment.BottomCenter)
            .graphicsLayer { alpha = fade.opacity }
            .testTag(HomeSnowTags.BANK_COPY)
            .semantics { hideFromAccessibility() },
    )
}

@Composable
private fun onDarkPage(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

private const val FADE_MILLIS = 1_000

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
