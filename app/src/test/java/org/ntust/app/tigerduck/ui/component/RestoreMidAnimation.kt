package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/**
 * Content made again from its saved state, as by a change of font size, while an animation is under way and the
 * clock stands still: Compose's own StateRestorationTester takes the content out and puts it back
 * within one frame then, which leaves it as it was. The states saved are the ones handed back, as in
 * the process such a change stays in: what the old content sets on its way out, the new one finds.
 */
internal class RestoreMidAnimation(private val rule: ComposeContentTestRule) {
    private var registry by mutableStateOf(SaveableStateRegistry(null) { true })
    private var isShown by mutableStateOf(true)

    fun setContent(content: @Composable () -> Unit) = rule.setContent {
        if (isShown) CompositionLocalProvider(LocalSaveableStateRegistry provides registry, content = content)
    }

    /** [meanwhile] runs with the old content gone and the new one yet to come. */
    fun restore(meanwhile: () -> Unit = {}) {
        rule.runOnUiThread {
            registry = SaveableStateRegistry(registry.performSave()) { true }
            isShown = false
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.runOnUiThread { meanwhile(); isShown = true }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }
}
