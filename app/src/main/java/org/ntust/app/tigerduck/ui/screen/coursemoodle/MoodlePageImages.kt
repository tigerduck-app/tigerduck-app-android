package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.model.PlaceholderConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageResult
import org.ntust.app.tigerduck.network.moodle.MoodlePageMarkdown
import org.ntust.app.tigerduck.network.moodle.MoodleInlineImage

/**
 * The images of one page of course text, each asked for once while the page shows ([load]: the
 * store's, under [MoodleInlineImage]'s rules) on [scope], the page's own. Until one is in its place
 * holds a spinner; one that does not load is a link to it ([onOpen]), as on iOS. Only the
 * Markdown the page writes names an image ([org.ntust.app.tigerduck.network.moodle.MoodleHtmlText.Style.PAGE_TEXT]).
 */
@Stable
internal class MoodlePageImages(
    private val scope: CoroutineScope,
    private val load: suspend (url: String, maxPixelSize: Int, pixelAllowance: Long) -> MoodleInlineImageResult,
    /** Each image's alt text by its marked address, as the page's Markdown wrote it ([MoodlePageMarkdown.Page.alts]). */
    private val alts: Map<String, String> = emptyMap(),
    /** The pixels the page's decoded images may take together; an image past it is its link. */
    private val pixelBudget: Long = PAGE_PIXEL_BUDGET,
    private val onOpen: (url: String) -> Unit,
) : ImageTransformer {

    sealed interface State {
        data object Loading : State
        data class Loaded(val image: ImageBitmap) : State
        data object Failed : State

        /** Decoded, but past the page's [pixelBudget]: shown as its link, the bitmap let go. */
        data object OverBudget : State
    }

    private val states = mutableStateMapOf<String, State>()

    /** The pixels of the images loaded so far, counted on the page's own thread. */
    private var pixelsUsed = 0L

    /** [link]'s image as it loads: one per address, which two images of one address share. */
    fun state(link: String): State? = states[MoodlePageMarkdown.address(link)]

    /** Asks for [link]'s address, at most [maxPixelSize] wide, unless it was asked for already. */
    fun start(link: String, maxPixelSize: Int) {
        val url = MoodlePageMarkdown.address(link)
        if (url in states) return
        states[url] = State.Loading
        // A few at a time, so the downloads and bitmaps in hand stay few however many the page holds.
        scope.launch { states[url] = permits.withPermit { loaded(url, maxPixelSize) } }
    }

    private val permits = Semaphore(MAX_LOADS)

    /**
     * [url]'s image within the pixels the page has left: none is asked for once they are spent, and
     * the loader decodes none that would take more than is left.
     */
    private suspend fun loaded(url: String, maxPixelSize: Int): State {
        val left = pixelBudget - pixelsUsed
        if (left <= 0) return State.OverBudget
        return when (val result = load(url, maxPixelSize, left)) {
            is MoodleInlineImageResult.Loaded -> {
                val pixels = result.image.width.toLong() * result.image.height
                // Loads side by side may each have fit what was left as they began.
                if (pixelsUsed + pixels > pixelBudget) State.OverBudget else State.Loaded(result.image).also { pixelsUsed += pixels }
            }
            MoodleInlineImageResult.OverBudget -> State.OverBudget
            MoodleInlineImageResult.Failed -> State.Failed
        }
    }

    /** The Markdown renderer's parts for an image in a line: the image, or what stands in for it. */
    val components: MarkdownComponents = markdownComponents(inlineImage = { model -> InlineImage(model.content) })

    @Composable
    override fun transform(link: String): ImageData? {
        val maxPixelSize = LocalWindowInfo.current.containerSize.width.coerceIn(1, MoodleInlineImage.PIXEL_LIMIT)
        SideEffect { start(link, maxPixelSize) }
        val loaded = state(link) as? State.Loaded ?: return null
        val painter = remember(loaded.image) { BitmapPainter(loaded.image) }
        return ImageData(painter, contentDescription = label(link))
    }

    /** A loaded image sizes as the renderer sizes it; a spinner takes the line's width, a link a button's room. */
    override fun placeholderConfig(
        link: String,
        density: Density,
        containerSize: Size,
        imageWidth: ImageWidth,
        imageSize: Size,
        imageSizeChanged: ((link: String, Size) -> Unit)?,
    ): PlaceholderConfig {
        val width = if (containerSize.isUnspecified) DEFAULT_WIDTH_DP else with(density) { containerSize.width.toDp().value }
        return when (state(link)) {
            is State.Loaded -> super.placeholderConfig(link, density, containerSize, imageWidth, imageSize, imageSizeChanged)
            State.Failed, State.OverBudget -> PlaceholderConfig(Size(minOf(width, LINK_WIDTH_DP), LINK_HEIGHT_DP))
            else -> PlaceholderConfig(Size(width, LOADING_HEIGHT_DP))
        }
    }

    /** The image's alt text, as iOS names an image in a line, else the Image label. */
    @Composable
    private fun label(link: String): String =
        alts[link]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.moodle_materials_image_label)

    @Composable
    private fun InlineImage(link: String) {
        val label = label(link)
        when (val state = state(link)) {
            is State.Loaded -> Image(
                painter = remember(state.image) { BitmapPainter(state.image) },
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                alignment = Alignment.CenterStart,
                contentScale = ContentScale.Fit,
            )
            // A failed image reads as iOS's link does, the Image label; one past the budget by its own name.
            State.Failed, State.OverBudget -> ImageLink(link, if (state == State.OverBudget) label else stringResource(R.string.moodle_materials_image_label))
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
    }

    @Composable
    private fun ImageLink(link: String, text: String) {
        Row(
            modifier = Modifier.fillMaxSize().clickable(role = Role.Button) { onOpen(MoodlePageMarkdown.address(link)) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                text,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    companion object {
        /** How many images download and decode at once. */
        const val MAX_LOADS = 3

        /** About 64 MB of decoded pixels for one page's images together. */
        const val PAGE_PIXEL_BUDGET = 16_000_000L

        private const val DEFAULT_WIDTH_DP = 200f
        private const val LOADING_HEIGHT_DP = 120f
        private const val LINK_WIDTH_DP = 160f
        private const val LINK_HEIGHT_DP = 40f
    }
}
