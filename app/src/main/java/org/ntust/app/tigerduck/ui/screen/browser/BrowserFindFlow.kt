package org.ntust.app.tigerduck.ui.screen.browser

import android.webkit.WebView
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.browser.BrowserFind
import org.ntust.app.tigerduck.browser.FindMode
import kotlin.coroutines.resume

/**
 * Find in page, as the iPhone's, apart from the activity so a test can run it with a page of its
 * own. [run] runs one [BrowserFind] call in the page and hands back its answer as JSON, null when
 * there was none. Typing waits [pauseMs] before it searches; reading the page's answer and the
 * matching run on [matching], off the main thread. A whole search, the page's walk included, gets
 * [BrowserFind.BUDGET_MS] by [nanoTime], and one past it shows no matches. A later search wins:
 * one under way when the query or the mode changes, or a page starts or loads, is cancelled.
 */
internal class BrowserFindFlow(
    private val state: BrowserPageState,
    private val scope: CoroutineScope,
    private val run: suspend (String) -> String?,
    private val matching: CoroutineDispatcher = Dispatchers.Default,
    private val pauseMs: Long = PAUSE_MS,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var search: Job? = null

    /** The mode find last had, which it opens with again while this browser is open, as on the iPhone. */
    private var mode = FindMode.PLAIN

    fun start() {
        search?.cancel()
        state.find = FindState(mode = mode)
    }

    /** What is looked for, searched once typing pauses. */
    fun type(query: String) {
        val find = state.find ?: return
        if (find.query == query) return
        state.find = find.copy(query = query, ordinal = 0, count = 0, done = query.isEmpty())
        searchSoon(pauseMs)
    }

    fun setMode(mode: FindMode) {
        val find = state.find ?: return
        if (find.mode == mode) return
        this.mode = mode
        state.find = find.copy(mode = mode, ordinal = 0, count = 0, done = find.query.isEmpty())
        searchSoon(pauseMs)
    }

    /** The next match, or the one before; past the last comes the first again. */
    fun next(forward: Boolean) {
        val find = state.find?.takeIf { it.done && it.count > 0 } ?: return
        val index = (find.ordinal - 1 + (if (forward) 1 else -1) + find.count) % find.count
        state.find = find.copy(ordinal = index + 1)
        scope.launch { val _ = run(BrowserFind.select(index)) }
    }

    /** A page started: what was found went with the one before, till this one has loaded. */
    fun pageStarted() {
        search?.cancel()
        forget()
    }

    /**
     * A page loaded: an open find searches it at once, unless an error page or the sign-in screen
     * stands in its place, where the screen ends find ([BrowserPageState.canUsePage]).
     */
    fun pageLoaded() {
        if (!forget() || !state.canUsePage) return
        searchSoon(0)
    }

    /** Drops the count and the match on screen, which no longer stand; false with find closed. */
    private fun forget(): Boolean {
        val find = state.find ?: return false
        state.find = find.copy(ordinal = 0, count = 0, done = find.query.isEmpty())
        return true
    }

    fun end() {
        search?.cancel()
        if (state.find == null) return
        state.find = null
        scope.launch { val _ = run(BrowserFind.clear()) }
    }

    private fun searchSoon(afterMs: Long) {
        search?.cancel()
        search = scope.launch {
            delay(afterMs)
            search()
        }
    }

    private suspend fun search() {
        val find = state.find ?: return
        if (find.query.isEmpty()) {
            val _ = run(BrowserFind.clear())
            return
        }
        val started = nanoTime()
        // Collecting the texts takes the last search's marks away; a walk past the budget gives none.
        val answer = run(BrowserFind.texts(BrowserFind.BUDGET_MS))
        val found = withContext(matching) {
            val texts = answer?.let(::parseTexts).orEmpty()
            val leftMs = BrowserFind.BUDGET_MS - (nanoTime() - started) / 1_000_000
            if (texts.isEmpty() || leftMs <= 0) emptyList() else BrowserFind.ranges(find.query, find.mode, texts, leftMs, nanoTime)
        }
        val marked = if (found.isEmpty()) 0 else run(BrowserFind.mark(found, state.darkened))?.toDoubleOrNull()?.toInt() ?: 0
        if (state.find?.let { it.query == find.query && it.mode == find.mode } != true) return
        state.find = find.copy(ordinal = if (marked > 0) 1 else 0, count = marked, done = true)
        if (marked > 0) { val _ = run(BrowserFind.select(0)) }
    }

    private fun parseTexts(json: String): List<String> =
        runCatching { GSON.fromJson(json, Array<String>::class.java)?.toList() }.getOrNull().orEmpty()

    companion object {
        /** As the iPhone's: a search once typing pauses rather than on every key. */
        const val PAUSE_MS = 250L

        private val GSON = Gson()
    }
}

/** Runs [script] in [web]'s page and hands back its answer as JSON; null with no page to run it in. */
internal suspend fun runInPage(web: WebView?, script: String): String? = suspendCancellableCoroutine { answer ->
    if (web == null) answer.resume(null) else web.evaluateJavascript(script) { answer.resume(it) }
}
