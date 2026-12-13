package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.ntust.app.tigerduck.data.model.AppFeature

/** Where the tab editor can put a feature: on a tab of the bar, in its empty slot, or in the grid. */
sealed interface DropTarget {
    /** A tab on the bar. More is never one: it is not among the tabs. */
    data class Tab(val feature: AppFeature) : DropTarget

    /** The bar's empty slot, there while the bar holds fewer than its most. */
    data object Slot : DropTarget

    /** The grid of features to add, above the bar: a tab put there leaves the bar. */
    data object Grid : DropTarget
}

/**
 * The bottom bar as the tab editor changes it: [tabs] in order, More after them and never among
 * them, each from [pool], at most [max]; and the feature a tap has [selected], for the next tap to
 * put somewhere. A feature dropped on a tab takes its place, and that tab goes back to the grid; a
 * tab dropped on another moves into its place, the tabs between shifting over one; the empty slot adds a feature at the bar's end; a
 * tab dropped on the grid leaves the bar, but never the last one. A change that can't be made
 * returns this same edit, so [canDrop] is whether one would.
 */
data class TabBarEdit(
    val tabs: List<AppFeature>,
    val selected: AppFeature? = null,
    private val pool: List<AppFeature> = AppFeature.pinnableFeatures,
    private val max: Int = AppFeature.MAX_CUSTOM_TABS,
) {
    /** The grid: every feature of [pool] not on the bar, in its order, so a tab that leaves goes back to its place. */
    val available: List<AppFeature> get() = pool.filter { it !in tabs }

    /**
     * The grid while this edit is a drag's preview: [available], with [kept] still in its place,
     * a feature from the grid the preview put on the bar, whose tile the drag still holds.
     */
    fun gridKeeping(kept: AppFeature?): List<AppFeature> = pool.filter { it !in tabs || it == kept }

    /** Whether the bar shows its empty slot. */
    val hasRoom: Boolean get() = tabs.size < max

    /** [feature], from the grid or the bar, put on [target]; selecting nothing once the bar changed. */
    fun drop(feature: AppFeature, target: DropTarget): TabBarEdit {
        if (feature !in pool) return this
        val moved = if (feature in tabs) moveTab(feature, target) else placeNew(feature, target)
        if (moved == null || moved == tabs) return this
        return copy(tabs = moved, selected = null)
    }

    fun canDrop(feature: AppFeature, target: DropTarget): Boolean = drop(feature, target) !== this

    /**
     * A tap on [feature], a tab or one in the grid: with nothing selected it selects it, and a
     * second tap lets it go. With something selected, a tab puts the selection there (the one in
     * the grid takes its place, another tab moves into it); in the grid, another feature takes the
     * selection over from one in the grid, and takes a selected tab's place.
     */
    fun tap(feature: AppFeature): TabBarEdit {
        if (feature !in pool) return this
        val picked = selected ?: return copy(selected = feature)
        return when {
            picked == feature -> copy(selected = null)
            feature in tabs -> drop(picked, DropTarget.Tab(feature))
            picked in tabs -> drop(feature, DropTarget.Tab(picked))
            else -> copy(selected = feature)
        }
    }

    /** A tap on the empty slot: the selection joins the bar's end, or moves there. */
    fun tapSlot(): TabBarEdit = selected?.let { drop(it, DropTarget.Slot) } ?: this

    private fun placeNew(feature: AppFeature, target: DropTarget): List<AppFeature>? = when (target) {
        is DropTarget.Tab -> if (target.feature in tabs) tabs.map { if (it == target.feature) feature else it } else null
        DropTarget.Slot -> if (hasRoom) tabs + feature else null
        DropTarget.Grid -> null
    }

    private fun moveTab(feature: AppFeature, target: DropTarget): List<AppFeature>? = when (target) {
        // Into the other tab's place, the tabs between shifting over one: [A B C D], D onto B, is [A D B C].
        is DropTarget.Tab -> {
            val to = tabs.indexOf(target.feature)
            if (to < 0) null else (tabs - feature).toMutableList().apply { add(to, feature) }
        }
        DropTarget.Slot -> if (hasRoom) tabs - feature + feature else null
        DropTarget.Grid -> if (tabs.size > 1) tabs - feature else null
    }
}

/**
 * The target under [point]: the cell of the bar it is over ([cells], a tab's or the slot's, each
 * by its bounds), or within [reach] above one, where the finger hides what it drags; anywhere
 * further above the bar, the grid; else none, as over More's cell or below the bar.
 */
fun targetAt(point: Offset, cells: Map<DropTarget, Rect>, reach: Float): DropTarget? {
    if (cells.isEmpty()) return null
    val cell = cells.entries.firstOrNull { (_, bounds) ->
        point.x >= bounds.left && point.x < bounds.right && point.y >= bounds.top - reach && point.y < bounds.bottom
    }
    if (cell != null) return cell.key
    val barTop = cells.values.minOf { it.top }
    return if (point.y < barTop - reach) DropTarget.Grid else null
}

/**
 * The target a drag holds at [point], given [at] ([targetAt]) and the bar target it [held]: it
 * keeps that tab or slot through the gaps between the bar's cells, over More and below the bar,
 * and until the finger is [slack] further above the bar than [reach], so a finger on a border
 * doesn't flick the bar's preview back and forth.
 */
fun heldTarget(at: DropTarget?, held: DropTarget?, point: Offset, cells: Map<DropTarget, Rect>, reach: Float, slack: Float): DropTarget? {
    if (held == null || held == DropTarget.Grid) return at
    return when (at) {
        null -> held
        DropTarget.Grid -> if (point.y >= cells.values.minOf { it.top } - reach - slack) held else at
        else -> at
    }
}
