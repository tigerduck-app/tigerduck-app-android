package org.ntust.app.tigerduck.ui.screen.files

import android.content.Intent
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.core.net.toUri
import org.ntust.app.tigerduck.files.ViewerKind

/** The files a viewer swipes between, as the intent that opens it carries them. */
internal object FilesBeside {
    private const val URIS = "org.ntust.app.tigerduck.files.BESIDE_URIS"
    private const val TYPES = "org.ntust.app.tigerduck.files.BESIDE_TYPES"
    private const val NAMES = "org.ntust.app.tigerduck.files.BESIDE_NAMES"
    private const val KINDS = "org.ntust.app.tigerduck.files.BESIDE_KINDS"

    /** Nothing for a file with none beside it, which opens alone. */
    fun put(intent: Intent, files: List<ViewedFile>): Intent = intent.apply {
        if (files.size < 2) return@apply
        putExtra(URIS, files.map { it.uri.toString() }.toTypedArray())
        putExtra(TYPES, files.map { it.mimeType }.toTypedArray())
        putExtra(NAMES, files.map { it.name }.toTypedArray())
        putExtra(KINDS, files.map { it.kind.name }.toTypedArray())
    }

    /** The files of [intent] in their order, [opened] among them; [opened] alone without any. */
    fun read(intent: Intent, opened: ViewedFile): List<ViewedFile> {
        fun extra(name: String) = intent.getStringArrayExtra(name).orEmpty()
        val (types, names, kinds) = listOf(extra(TYPES), extra(NAMES), extra(KINDS))
        val files = extra(URIS).mapIndexedNotNull { i, uri ->
            val kind = ViewerKind.entries.firstOrNull { it.name == kinds.getOrNull(i) } ?: return@mapIndexedNotNull null
            ViewedFile(uri.toUri(), types.getOrNull(i) ?: return@mapIndexedNotNull null, names.getOrNull(i) ?: return@mapIndexedNotNull null, kind)
        }
        return if (files.any { it.uri == opened.uri }) files else listOf(opened)
    }
}

/** True while what a page's viewer shows is zoomed in, when a finger across it is to look at it, not to leave it. Each page's own. */
private val LocalSwipeHeld = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/** Keeps a swipe from going to the next file while [held], once the page this is on is the one shown. */
@Composable
internal fun HoldFileSwipe(held: Boolean) {
    val state = LocalSwipeHeld.current ?: return
    DisposableEffect(state, held) {
        state.value = held
        onDispose { state.value = false }
    }
}

/**
 * [files] side by side, from [opened]: a swipe goes to the one before or after, as in iOS's Quick
 * Look. [page] is told whether its file is the one the swipe came to rest on: one only passing by
 * plays nothing, and is not handed to another app for being unreadable.
 */
@Composable
internal fun FilePager(files: List<ViewedFile>, opened: ViewedFile, page: @Composable (ViewedFile, isShown: Boolean) -> Unit) {
    if (files.size < 2) return page(opened, true)
    val pager = rememberPagerState(files.indexOfFirst { it.uri == opened.uri }.coerceAtLeast(0)) { files.size }
    // Above the pager, whose own forgets the pages off screen each time the app's state is saved.
    val states = rememberSaveableStateHolder()
    // One for each page: a neighbor that comes in, loads or goes says nothing of the one shown.
    val held = remember { files.map { mutableStateOf(false) } }
    HorizontalPager(
        pager,
        Modifier.testTag(FILE_PAGER_TAG),
        userScrollEnabled = !held[pager.settledPage].value,
        // By place too: one file can be listed twice.
        key = { "$it ${files[it].uri}" },
    ) { index ->
        states.SaveableStateProvider(index) {
            CompositionLocalProvider(LocalSwipeHeld provides held[index]) { page(files[index], index == pager.settledPage) }
        }
    }
}

internal const val FILE_PAGER_TAG = "file_pager"

/** A file that acts as it opens, by playing or by leaving for another app: it waits for a swipe to end on it. */
internal val ViewerKind.waitsToBeShown: Boolean
    get() = this == ViewerKind.VIDEO || this == ViewerKind.AUDIO || this == ViewerKind.CODE || this == ViewerKind.TEXT_IF_READABLE
