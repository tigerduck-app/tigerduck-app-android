package org.ntust.app.tigerduck.ui.screen.weblogin

import android.content.res.AssetManager
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.util.logSummary
import org.ntust.app.tigerduck.weblogin.map.MapArea
import org.ntust.app.tigerduck.weblogin.map.MapBox
import org.ntust.app.tigerduck.weblogin.map.MapPoint
import org.ntust.app.tigerduck.weblogin.map.MapRing
import org.ntust.app.tigerduck.weblogin.map.MapViewport
import org.ntust.app.tigerduck.weblogin.map.WebLoginMapArea
import org.ntust.app.tigerduck.weblogin.map.WebLoginMapData
import org.ntust.app.tigerduck.weblogin.map.WebLoginMapLabel
import org.ntust.app.tigerduck.weblogin.map.WebLoginMapLayers
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the sign-in came from, drawn from the app's own outlines ([WebLoginMapData]): Taiwan's
 * counties for a point in or near Taiwan, East Asia's countries for one elsewhere in the region, the
 * world's otherwise, Taiwan in its own color on each, with a dot at the coarse point and [label]
 * beside it. No map service is asked, so where the browser is goes nowhere.
 */
@Composable
internal fun WebLoginMap(
    point: MapPoint,
    label: String?,
    description: String,
    fromTaiwan: Boolean,
    modifier: Modifier = Modifier,
) {
    val assets = LocalContext.current.assets
    val area = remember(point) { WebLoginMapArea.areaOf(point) }
    val viewport = remember(point, area) { WebLoginMapArea.viewportOf(area, point) }
    val rings by produceState<List<MapRing>?>(initialValue = WebLoginMaps.cached(area), area) {
        if (value == null) value = withContext(Dispatchers.IO) { WebLoginMaps.load(assets, area) }
    }
    val colors = MapColors(
        sea = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f).compositeOver(MaterialTheme.colorScheme.surface),
        land = MaterialTheme.colorScheme.surfaceVariant,
        // A shade stronger than its neighbors in either theme.
        taiwan = lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface, 0.15f),
        border = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
        // Thin lines of the page's own color between Taiwan's counties, as a printed map draws them.
        countyBorder = MaterialTheme.colorScheme.surface,
        dot = MaterialTheme.colorScheme.primary,
        dotRing = MaterialTheme.colorScheme.surface,
        labelBackground = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
    )
    val labelStyle = MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    val measurer = rememberTextMeasurer()
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(WebLoginMapArea.aspectOf(area).toFloat())
            .clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = description }
            .drawWithCache {
                val paths = rings?.let { outlines(it, viewport, size) }
                val dot = Offset(viewport.x(point.longitude, size.width), viewport.y(point.latitude, size.height))
                val text = label?.let {
                    measurer.measure(
                        it, labelStyle, overflow = TextOverflow.Ellipsis, maxLines = 1,
                        constraints = Constraints(maxWidth = (size.width / 2).toInt().coerceAtLeast(1)),
                    )
                }
                onDrawBehind {
                    drawRect(colors.sea)
                    val (under, over) = WebLoginMapLayers.split(paths.orEmpty(), { it.first.isTaiwan }, fromTaiwan)
                    under.forEach { (kind, path) -> drawOutline(kind, path, colors) }
                    drawDot(dot, colors)
                    over.forEach { (kind, path) -> drawOutline(kind, path, colors) }
                    text?.let {
                        val clear = WebLoginMapLabel.keepClear(rings.orEmpty(), viewport, size.width, size.height, fromTaiwan)
                            .map { land -> land.grown(BORDER.toPx()) }
                        drawLabel(it, dot, clear, colors.labelBackground)
                    }
                }
            },
    )
}

private class MapColors(
    val sea: Color,
    val land: Color,
    val taiwan: Color,
    val border: Color,
    val countyBorder: Color,
    val dot: Color,
    val dotRing: Color,
    val labelBackground: Color,
)

/**
 * A ring's edge: the page's own color between Taiwan's counties, and Taiwan's own around an island
 * of Taiwan's with no county border, so that one a few pixels across, as Taiwan is on the world
 * map, stays Taiwan's color rather than the page's.
 */
private fun edgeOf(kind: MapRing.Kind, colors: MapColors): Color = when (kind) {
    MapRing.Kind.COUNTY -> colors.countyBorder
    MapRing.Kind.ISLAND -> colors.taiwan
    MapRing.Kind.LAND, MapRing.Kind.NEIGHBOR -> colors.border
}

/** Each ring as a path in a box of [size], with its kind. */
private fun outlines(rings: List<MapRing>, viewport: MapViewport, size: Size): List<Pair<MapRing.Kind, Path>> = rings.map { ring ->
    val path = Path()
    for (i in 0 until ring.size) {
        val x = viewport.x(ring.points[2 * i].toDouble(), size.width)
        val y = viewport.y(ring.points[2 * i + 1].toDouble(), size.height)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    ring.kind to path
}

/** One outline, filled in its kind's color and edged. */
private fun DrawScope.drawOutline(kind: MapRing.Kind, path: Path, colors: MapColors) {
    drawPath(path, if (kind.isTaiwan) colors.taiwan else colors.land)
    drawPath(path, edgeOf(kind, colors), style = Stroke(width = BORDER.toPx()))
}

/** The point, with a faint halo for how coarse it is. */
private fun DrawScope.drawDot(center: Offset, colors: MapColors) {
    drawCircle(colors.dot.copy(alpha = 0.2f), radius = HALO.toPx(), center = center)
    drawCircle(colors.dotRing, radius = DOT.toPx() + DOT_RING.toPx(), center = center)
    drawCircle(colors.dot, radius = DOT.toPx(), center = center)
}

/** [text] beside the dot: to its right, or to its left where the right runs out of room. */
private fun DrawScope.drawLabel(text: TextLayoutResult, dot: Offset, keepClear: List<MapBox>, background: Color) {
    val pad = LABEL_PADDING.toPx()
    val width = text.size.width + 2 * pad
    val height = text.size.height + pad
    val box = WebLoginMapLabel.place(dot.x, dot.y, width, height, HALO.toPx(), size.width, size.height, keepClear) ?: return
    drawRoundRect(background, topLeft = Offset(box.left, box.top), size = Size(width, height), cornerRadius = CornerRadius(height / 2))
    drawText(text, topLeft = Offset(box.left + pad, box.top + pad / 2))
}

private val BORDER = 0.75.dp
private val DOT = 5.dp
private val DOT_RING = 2.dp
private val HALO = 14.dp
private val LABEL_PADDING = 6.dp

/** The outlines, read from the assets once a process: a few dozen kilobytes. */
internal object WebLoginMaps {
    private val loaded = ConcurrentHashMap<MapArea, List<MapRing>>()

    fun cached(area: MapArea): List<MapRing>? = loaded[area]

    /** Forgets what was read, so a test sees the page read the map itself. */
    @VisibleForTesting
    internal fun forget() = loaded.clear()

    /** [area]'s outlines; null for an asset that would not read, which leaves the map without land. */
    fun load(assets: AssetManager, area: MapArea): List<MapRing>? = loaded[area] ?: try {
        assets.open(WebLoginMapData.assetOf(area)).use(WebLoginMapData::read).also { loaded[area] = it }
    } catch (e: IOException) {
        Log.w("WebLoginMap", "The map did not read: ${e.logSummary()}")
        null
    }
}
