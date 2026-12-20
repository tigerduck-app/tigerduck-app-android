package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials
import org.ntust.app.tigerduck.data.moodle.MoodlePageTextEntry
import org.ntust.app.tigerduck.network.moodle.MoodlePageMarkdown
import org.ntust.app.tigerduck.ui.component.PageScaffold

/**
 * A label's or a section summary's whole text, titled by its section's name: links, tables as lines
 * of their cells, embeds as links, and the site's own images inline ([MoodlePageImages]). "Open in
 * Moodle" opens the course page at the label or the section. It reads the course's materials,
 * fetching them when the copy at hand lacks the text or is older than the Materials page keeps it,
 * and closes once a fetch no longer has it. Ported from iOS `MoodlePageTextView`.
 */
@Composable
fun MoodlePageTextScreen(
    sectionId: Int,
    moduleId: Int,
    browserPreference: String,
    onBack: () -> Unit,
    viewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val store by viewModel.store.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(viewModel, onBack)
    MoodlePageTextContent(store, sectionId, moduleId, browserPreference, onBack)
}

/** [MoodlePageTextScreen] for [store]'s course, null while the screen has no store yet. */
@Composable
internal fun MoodlePageTextContent(
    store: MoodleCourseStore?,
    sectionId: Int,
    moduleId: Int,
    browserPreference: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val state = store?.materials?.state?.collectAsStateWithLifecycle()?.value
    val materials = state?.value
    val entry = remember(materials, sectionId, moduleId) { materials?.let { MoodleMaterials.pageText(it, sectionId, moduleId) } }
    val fetchesAtOpen = remember(store) { store?.materials?.state?.value?.fetchesEnded }
    // Fresh as the Materials page keeps it, which does not refresh under this one: fetched again
    // whenever the copy is older, while the page shows. A copy without the text counts as none, as
    // after the system ended the app with one that lacks it (one kept without unchecked page text
    // does), so it is fetched at once.
    if (store != null) {
        MoodleAutoRefresh(store, store.materials.ttlMs, store::awaitCache, {
            val copy = store.materials.state.value
            copy.fetchedAtMs.takeIf { copy.value?.let { MoodleMaterials.pageText(it, sectionId, moduleId) } != null }
        }) { store.refreshMaterials() }
    }
    // Gone only once a fetch since the page opened answered without it.
    val gone = state != null && fetchesAtOpen != null && materials != null && entry == null &&
        !state.isRefreshing && state.failure == null && state.fetchesEnded > fetchesAtOpen
    if (gone) LaunchedEffect(Unit) { onBack() }
    val scope = rememberCoroutineScope()
    PageScaffold(
        title = "",
        onBack = onBack,
        floatingActionButton = {
            store?.courseId?.let { courseId ->
                ExtendedFloatingActionButton(
                    onClick = { openMoodlePage(context, MoodlePage.course(courseId, entry?.anchor)) },
                    icon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_open_in_moodle)) },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val current = store
            if (current == null || entry == null) {
                MoodleFirstLoad(
                    failure = state?.failure?.takeIf { !state.isRefreshing },
                    onRetry = { scope.launch { current?.refreshMaterials() } },
                )
            } else {
                PageTextBody(current, entry, browserPreference)
            }
        }
    }
}

@Composable
private fun PageTextBody(store: MoodleCourseStore, entry: MoodlePageTextEntry, browserPreference: String) {
    val context = LocalContext.current
    val html = entry.text.html
    val imageLabel = stringResource(R.string.moodle_materials_image_label)
    val page = produceState<MoodlePageMarkdown.Page?>(initialValue = null, html, imageLabel) {
        // Stopped with the page: the write asks its job at each element.
        value = withContext(Dispatchers.Default) {
            val job = coroutineContext.job
            MoodlePageMarkdown.of(html, imageLabel) { job.ensureActive() }
        }
    }.value
    val scope = rememberCoroutineScope()
    val images = remember(store, scope, browserPreference, page) {
        MoodlePageImages(scope, store::inlineImage, page?.alts.orEmpty()) { url ->
            openMoodleContentLink(context, url, browserPreference)
        }
    }
    // Replaced, as by edited text, or gone with the page: its loads stop and its bitmaps go, so two
    // texts' images never load or stay side by side.
    DisposableEffect(images) { onDispose { images.close() } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (entry.section.name.isNotEmpty()) {
            Text(
                text = entry.section.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // Drawn anew for each text: the renderer would show the old one's images for a frame, and
        // the new text's loader would ask for them.
        page?.let { key(it) { MoodleMarkdown(it.markdown, browserPreference, Modifier.fillMaxWidth(), images = images) } }
    }
}
