package org.ntust.app.tigerduck.ui.screen.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.component.flashOnRequest

private val IconDrawing = Dispatchers.Default.limitedParallelism(1)
private const val COLUMNS = 3
private val IconSize = 72.dp
private val RingWidth = 3.dp
private val RingGap = 4.dp

/**
 * App icon, under Other settings: each icon [AppIcon] offers, drawn as the launcher draws it, three
 * to a row, as on the iPhone (tigerduck-app#1026), Default as the icon the portal's order makes it;
 * the main ones first and the rest under Other.
 * A tap puts the icon on the launcher at once and keeps the pick ([AppIconViewModel.choose]), the
 * library QR shortcut moved onto the new launcher entry with it, off the main thread.
 */
@Composable
fun AppIconScreen(onBack: () -> Unit, viewModel: AppIconViewModel = hiltViewModel()) {
    val chosen by viewModel.choice.flow.collectAsStateWithLifecycle()
    val order by viewModel.choice.appliedOrder.collectAsStateWithLifecycle()
    PageScaffold(title = stringResource(R.string.settings_app_icon), onBack = onBack) { padding ->
        AppIconChoices(chosen, Modifier.padding(padding), defaultShows = AppIcon.defaultFor(order)) { icon ->
            viewModel.choose(icon)
        }
    }
}

/** The icons, [chosen] marked with a ring in the launcher's shape and a check, Default drawn as [defaultShows]. */
@Composable
internal fun AppIconChoices(
    chosen: AppIcon,
    modifier: Modifier = Modifier,
    defaultShows: AppIcon = AppIcon.DEFAULT,
    onChoose: (AppIcon) -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 32.dp),
    ) {
        AppIconGrid(AppIcon.main, chosen, defaultShows, onChoose)
        Spacer(Modifier.height(16.dp))
        SectionHeader(title = stringResource(R.string.settings_app_icon_section_other))
        AppIconGrid(AppIcon.others, chosen, defaultShows, onChoose)
    }
}

@Composable
private fun AppIconGrid(icons: List<AppIcon>, chosen: AppIcon, defaultShows: AppIcon, onChoose: (AppIcon) -> Unit) {
    ContentCard {
        Column(Modifier.padding(vertical = 12.dp).selectableGroup()) {
            icons.chunked(COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    row.forEach { icon ->
                        AppIconCell(icon, previewOf(icon, defaultShows), icon == chosen, Modifier.weight(1f)) {
                            onChoose(icon)
                        }
                    }
                    repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** What [icon]'s cell draws: Default as the icon it shows, [defaultShows], as on the iPhone; any other as itself. */
internal fun previewOf(icon: AppIcon, defaultShows: AppIcon): AppIcon = if (icon == AppIcon.DEFAULT) defaultShows else icon

@Composable
private fun AppIconCell(icon: AppIcon, drawn: AppIcon, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val name = stringResource(icon.title)
    Column(
        modifier
            .flashOnRequest(name)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIconPreview(drawn, selected)
        Spacer(Modifier.height(8.dp))
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppIconPreview(icon: AppIcon, selected: Boolean) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { IconSize.roundToPx() }
    // Off the main thread: decoding them all there would hold up the page as it opens. One at a
    // time, as the drawables share the system's icon mask.
    val drawn by produceState<DrawnIcon?>(null, icon, sizePx) {
        value = withContext(IconDrawing) { drawIcon(context, icon, sizePx) }
    }
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.size(IconSize + (RingWidth + RingGap) * 2), contentAlignment = Alignment.Center) {
        drawn?.let { Image(it.image, contentDescription = null, modifier = Modifier.size(IconSize)) }
        if (selected) {
            Box(Modifier.matchParentSize().border(RingWidth, accent, drawn?.shape ?: CircleShape))
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .size(24.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape),
            )
        }
    }
}

/** [icon] as the launcher draws it, in the device's icon shape, with that shape for its ring. */
private class DrawnIcon(val image: ImageBitmap, val shape: Shape)

private fun drawIcon(context: Context, icon: AppIcon, sizePx: Int): DrawnIcon? {
    val drawable = ContextCompat.getDrawable(context, icon.icon) ?: return null
    drawable.setBounds(0, 0, sizePx, sizePx)
    val bitmap = createBitmap(sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    val mask = (drawable as? AdaptiveIconDrawable)?.iconMask?.let { android.graphics.Path(it) }
    return DrawnIcon(bitmap.asImageBitmap(), mask?.let { IconMaskShape(it, sizePx.toFloat()) } ?: CircleShape)
}

/** The launcher's icon shape, [mask] drawn at [maskSize], stretched to whatever it outlines. */
private class IconMaskShape(private val mask: android.graphics.Path, private val maskSize: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = android.graphics.Path(mask)
        path.transform(Matrix().apply { setScale(size.width / maskSize, size.height / maskSize) })
        return Outline.Generic(path.asComposePath())
    }
}
