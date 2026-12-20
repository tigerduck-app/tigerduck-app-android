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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials
import org.ntust.app.tigerduck.data.moodle.MoodlePageTextEntry
import org.ntust.app.tigerduck.network.moodle.MoodleHtmlText
import org.ntust.app.tigerduck.network.moodle.MoodlePageMarkdown
import org.ntust.app.tigerduck.ui.component.PageScaffold

/**
 * A label's or a section summary's whole text, titled by its section's name: links, tables as lines
 * of their cells, embeds as links, and the site's own images inline ([MoodlePageImages]). "Open in
 * Moodle" opens the course page at the label or the section. It reads the course's materials, so a
 * label a refresh no longer has closes the page. Ported from iOS `MoodlePageTextView`.
 */
@Composable
fun MoodlePageTextScreen(
    sectionId: Int,
    moduleId: Int,
    browserPreference: String,
    onBack: () -> Unit,
    viewModel: MoodleCourseViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val store by viewModel.store.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(viewModel, onBack)
    val state = store?.materials?.state?.collectAsStateWithLifecycle()?.value
    val materials = state?.value
    val entry = remember(materials, sectionId, moduleId) { materials?.let { MoodleMaterials.pageText(it, sectionId, moduleId) } }
    // Opened with nothing cached, as after the system ended the app: fetched once.
    LaunchedEffect(store) {
        val current = store ?: return@LaunchedEffect
        current.awaitCache()
        if (current.materials.state.value.value == null) current.refreshMaterials()
    }
    if (materials != null && entry == null) LaunchedEffect(Unit) { onBack() }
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
    val markdown = produceState<String?>(initialValue = null, html) {
        value = withContext(Dispatchers.Default) { MoodleHtmlText.markdown(html, style = MoodleHtmlText.Style.PAGE_TEXT) }
    }.value
    val scope = rememberCoroutineScope()
    val images = remember(store, scope, browserPreference, markdown) {
        MoodlePageImages(scope, store::inlineImage, MoodlePageMarkdown.imageAlts(markdown.orEmpty())) { url ->
            openMoodleContentLink(context, url, browserPreference)
        }
    }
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
        markdown?.let { MoodleMarkdown(it, browserPreference, Modifier.fillMaxWidth(), images = images) }
    }
}
