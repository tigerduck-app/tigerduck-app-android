package org.ntust.app.tigerduck.ui.screen.whatsnew

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import kotlin.math.PI
import kotlin.math.sin

/** "Pick your app icon": Settings › Other settings › App icon puts another icon on the home screen. */
internal fun appIconPage() = WhatsNewPage.Feature(
    id = "app-icon",
    visual = WhatsNewVisual.Custom { animate -> AppIconDemo(animate) },
    title = WhatsNewText(
        en = "Pick your app icon",
        zhHant = "換上喜歡的程式圖標",
    ),
    body = WhatsNewText(
        en = "In Settings › Other settings › App icon, choose the icon on your home screen: TigerDuck, Naihu or Christmas.",
        zhHant = "在「設定 › 其他設定 › 程式圖標」裡，可以換掉主畫面上的程式圖標：TigerDuck、奶虎或聖誕。",
    ),
)

private val iconDemoDescription = WhatsNewText(
    en = "Demo: from Settings, Other settings, App icon, which offers Default, TigerDuck, Naihu and Christmas: Christmas is picked, and the app's icon on the home screen turns into the Christmas one.",
    zhHant = "示範：從設定的「其他設定」進入「程式圖標」，在「預設」、「TigerDuck」、「奶虎」與「聖誕」中選擇「聖誕」，主畫面上的程式圖標就換成聖誕版。",
)

private const val ICON_LOOP_MILLIS = 6_500

/** The icon the demo picks. */
private val Picked = AppIcon.TIGER_DUCK_CHRISTMAS

// The feature's steps, as parts of its own time: Christmas tapped and marked, the window closing
// to the home screen, as the first pick away from the default does, then the icon there changing.
private const val PICK_TAP = 0.24f
private const val HOME_FROM = 0.42f
private const val SWAP_FROM = 0.62f

private val PickerIconSize = 34.dp
private val HomeIconSize = 26.dp

@Composable
private fun AppIconDemo(animate: Boolean) {
    PathDemo(
        description = iconDemoDescription.resolve(),
        animate = animate,
        featureMillis = ICON_LOOP_MILLIS,
        start = PathStart.SettingsGear,
        stops = listOf(
            // Other settings, low in the list: its first row, App icon, lands at 161dp down the screen.
            PathStop(
                title = stringResource(R.string.feature_settings),
                section = stringResource(R.string.settings_section_other_settings),
                rows = listOf(
                    stringResource(R.string.settings_app_icon),
                    stringResource(R.string.settings_storage_title),
                    stringResource(R.string.settings_page_browser),
                    stringResource(R.string.settings_page_moodle),
                    stringResource(R.string.settings_section_other_settings),
                ),
                tapped = 0,
            ),
        ),
        // Still: Christmas picked, among the other icons.
        featureStill = 0.36f,
    ) { t -> AppIconScene(t) }
}

/** App icon: Christmas tapped and marked, then the home screen, where the app's icon changes, through [t] (0 to 1). */
@Composable
private fun AppIconScene(t: () -> Float) {
    val picked = { span(t(), PICK_TAP, PICK_TAP + 0.05f) }
    val home = { span(t(), HOME_FROM, HOME_FROM + 0.1f) }
    val swap = { span(t(), SWAP_FROM, SWAP_FROM + 0.1f) }
    Box(Modifier.fillMaxSize()) {
        // Under the picker, which closes to it, as the window does.
        HomeScreen(swap)
        IconPicker(
            picked,
            Modifier.graphicsLayer {
                val h = home()
                alpha = 1f - h
                scaleX = 1f - 0.2f * h
                scaleY = scaleX
            },
        )
        Fingertip("picked icon", shown = { window(t(), 0.08f, PICK_TAP + 0.06f) }, press = { span(t(), PICK_TAP - 0.06f, PICK_TAP) })
    }
}

/** The App icon page as it came: its first icons, three to a row in Settings' order, the pick ringed as [picked] (0 to 1) moves it to Christmas. */
@Composable
private fun IconPicker(picked: () -> Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val pickedNow by remember(picked) { derivedStateOf { picked() > 0.5f } }
    Column(
        modifier.fillMaxSize().background(colors.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            MockText(stringResource(R.string.settings_app_icon), size = 12.sp, weight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surface).padding(vertical = 4.dp)) {
            PickerIcons.chunked(PICKER_COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    row.forEach { icon ->
                        val ring = {
                            when (icon) {
                                AppIcon.DEFAULT -> 1f - picked()
                                Picked -> picked()
                                else -> 0f
                            }
                        }
                        val chosen = if (pickedNow) icon == Picked else icon == AppIcon.DEFAULT
                        IconChoice(icon, ring, chosen, Modifier.weight(1f))
                    }
                    repeat(PICKER_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val PICKER_COLUMNS = 3
private val PickerIcons = listOf(AppIcon.DEFAULT, AppIcon.TIGER_DUCK, AppIcon.NAIHU, AppIcon.TIGER_DUCK_CHRISTMAS)

/** One icon on the App icon page, its name under it; ringed in its own shape, with a check, as far as [ring] says. */
@Composable
private fun IconChoice(icon: AppIcon, ring: () -> Float, chosen: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val art = rememberLauncherArt(icon, PickerIconSize)
    Column(modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(PickerIconSize + 10.dp)
                .then(if (icon == Picked) Modifier.tapTarget("picked icon") else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            LauncherIcon(art, PickerIconSize)
            Box(Modifier.matchParentSize().graphicsLayer { alpha = ring() }.border(2.dp, colors.primary, art?.shape ?: CircleShape))
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .graphicsLayer { alpha = ring() }
                    .size(13.dp)
                    .background(colors.surface, CircleShape),
            )
        }
        Spacer(Modifier.height(4.dp))
        MockText(stringResource(icon.title), size = 9.sp, weight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** A home screen: a few apps, TigerDuck among them, whose icon turns from the default to Christmas as [swap] (0 to 1) goes. */
@Composable
private fun HomeScreen(swap: () -> Float) {
    val colors = MaterialTheme.colorScheme
    // Every app in the launcher's icon shape.
    val shape = rememberLauncherArt(AppIcon.DEFAULT, HomeIconSize)?.shape ?: CircleShape
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.tertiaryContainer)))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The status bar's clock.
        TextLine(0.14f, height = 5.dp, color = colors.onPrimaryContainer.copy(alpha = 0.5f))
        Spacer(Modifier.weight(1f))
        repeat(3) { row ->
            Row {
                repeat(4) { column ->
                    if (row == 1 && column == 2) {
                        TigerDuckOnHome(swap, Modifier.weight(1f))
                    } else {
                        OtherApp(row * 4 + column, shape, labeled = true, Modifier.weight(1f))
                    }
                }
            }
        }
        // The dock, and the search bar under it.
        Row { repeat(4) { OtherApp(it + 1, shape, labeled = false, Modifier.weight(1f)) } }
        Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(50)).background(colors.surface.copy(alpha = 0.7f)))
    }
}

/** TigerDuck on the home screen, named: the default icon, then Christmas, with a little pop as it changes. */
@Composable
private fun TigerDuckOnHome(swap: () -> Float, modifier: Modifier) {
    val before = rememberLauncherArt(AppIcon.DEFAULT, HomeIconSize)
    val after = rememberLauncherArt(Picked, HomeIconSize)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(HomeIconSize).graphicsLayer {
                scaleX = 1f + 0.25f * sin(PI.toFloat() * swap())
                scaleY = scaleX
            },
        ) {
            LauncherIcon(before, HomeIconSize, Modifier.graphicsLayer { alpha = 1f - swap() })
            LauncherIcon(after, HomeIconSize, Modifier.graphicsLayer { alpha = swap() })
        }
        Spacer(Modifier.height(3.dp))
        MockText(stringResource(R.string.app_name), size = 7.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** Another app on the home screen: a plain icon in [shape], in one of a few colors by [seed], and a line for its name when [labeled]. */
@Composable
private fun OtherApp(seed: Int, shape: Shape, labeled: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val fill = listOf(colors.surface, colors.secondaryContainer, colors.primary.copy(alpha = 0.55f), colors.tertiary.copy(alpha = 0.45f))[seed % 4]
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(HomeIconSize).clip(shape).background(fill))
        if (labeled) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.width(HomeIconSize)) { TextLine(1f, height = 4.dp, color = colors.onPrimaryContainer.copy(alpha = 0.35f)) }
        }
    }
}

/**
 * An icon's launcher art, drawn as the launcher draws it, in the device's icon shape, and that
 * shape for its ring: as Settings' App icon page draws it (AppIconScreen), at the demo's size.
 */
private class LauncherArt(val image: ImageBitmap, val shape: Shape)

@Composable
private fun rememberLauncherArt(icon: AppIcon, size: Dp): LauncherArt? {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    return remember(icon, sizePx) { drawLauncherArt(context, icon, sizePx) }
}

@Composable
private fun LauncherIcon(art: LauncherArt?, size: Dp, modifier: Modifier = Modifier) {
    if (art != null) {
        Image(art.image, contentDescription = null, modifier = modifier.size(size))
    } else {
        Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer))
    }
}

private fun drawLauncherArt(context: Context, icon: AppIcon, sizePx: Int): LauncherArt? {
    val drawable = ContextCompat.getDrawable(context, icon.icon) ?: return null
    drawable.setBounds(0, 0, sizePx, sizePx)
    val bitmap = createBitmap(sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    val mask = (drawable as? AdaptiveIconDrawable)?.iconMask?.let { android.graphics.Path(it) }
    return LauncherArt(bitmap.asImageBitmap(), mask?.let { LauncherMaskShape(it, sizePx.toFloat()) } ?: CircleShape)
}

/** The launcher's icon shape, [mask] drawn at [maskSize], stretched to whatever it outlines. */
private class LauncherMaskShape(private val mask: android.graphics.Path, private val maskSize: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = android.graphics.Path(mask)
        path.transform(Matrix().apply { setScale(size.width / maskSize, size.height / maskSize) })
        return Outline.Generic(path.asComposePath())
    }
}
