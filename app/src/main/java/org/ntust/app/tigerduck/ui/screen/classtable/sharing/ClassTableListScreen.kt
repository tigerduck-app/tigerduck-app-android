package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.penpals.PersonRemovalPrompts

/**
 * The Class tables list, opened from the class table's settings: imported class tables and pen
 * pals alike under the double tap's rotation, the long-press menu and Other, each pen pal with
 * whether they are paused. A tap renames an import and opens a pen pal's page ([onOpenPenPal] with
 * their pairing id), a swipe to the start removes anyone, asked first, and a handle drags anyone within
 * and between sections. The user's own class table, [ownName], stays first, and renames the own
 * nickname, once read, while it has a name, that is while signed in, with the [studentId] as its
 * placeholder.
 * Ported from iOS `ClassTableListView`.
 */
@Composable
fun ClassTableListScreen(
    ownName: StateFlow<String?>,
    studentId: () -> String?,
    onBack: () -> Unit,
    onOpenPenPal: (String) -> Unit,
    viewModel: ClassTableListViewModel = hiltViewModel(),
) {
    val own by ownName.collectAsStateWithLifecycle()
    val ownNickname by viewModel.ownNickname.collectAsStateWithLifecycle()
    val tables by viewModel.tables.collectAsStateWithLifecycle()
    val pausesPenPals by viewModel.pausesPenPals.collectAsStateWithLifecycle()
    val saveFailed by viewModel.saveFailed.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<ImportedPerson?>(null) }
    var removing by remember { mutableStateOf<ImportedPerson?>(null) }
    var renamingOwn by remember { mutableStateOf(false) }
    PageScaffold(title = stringResource(R.string.class_table_list_title), onBack = onBack) { padding ->
        ClassTableList(
            people = tables.people,
            userName = own ?: stringResource(R.string.common_not_signed_in),
            actions = ClassTableListActions(
                onRename = { renaming = it }, onRemove = { removing = it }, onMove = viewModel::move,
                onOpenPenPal = { onOpenPenPal(it.id) },
                onRenameOwn = if (own != null && ownNickname != null) ({ renamingOwn = true }) else null,
            ),
            ownSyncPausesPenPals = pausesPenPals,
            resetKey = saveFailed,
            modifier = Modifier.padding(padding),
        )
    }
    renaming?.let { person ->
        ImportedPersonRenameDialog(person, { viewModel.rename(person.id, it); renaming = null }) { renaming = null }
    }
    PersonRemovalPrompts(removing, onDelete = { viewModel.delete(it.id) }, onDone = { removing = null })
    val ownStudentId = studentId()?.takeIf { it.isNotBlank() }
    val nickname = ownNickname
    if (renamingOwn && ownStudentId != null && nickname != null) {
        OwnNicknameDialog(nickname, ownStudentId, { viewModel.renameOwn(it); renamingOwn = false }) { renamingOwn = false }
    }
    if (saveFailed) {
        TigerDuckDialog(
            onDismissRequest = viewModel::dismissSaveFailed,
            title = stringResource(R.string.bulletin_save_failed_title),
            confirmText = stringResource(R.string.action_got_it),
        )
    }
}

/**
 * What the list's rows do: rename, ask to remove, and move someone into a placement before someone there
 * or last; open a pen pal's page; and rename the own nickname, which the user's row does not do
 * with none.
 */
internal class ClassTableListActions(
    val onRename: (ImportedPerson) -> Unit,
    val onRemove: (ImportedPerson) -> Unit,
    val onMove: (id: String, placement: Placement, before: String?) -> Unit,
    val onOpenPenPal: (ImportedPerson) -> Unit = {},
    val onRenameOwn: (() -> Unit)? = null,
)

/**
 * The list's rows, which a drag reorders on screen and saves as it ends. They follow [people]
 * again once no drag is under way, and when [resetKey] changes, as after a move not saved. Each
 * pen pal is marked paused while [ownSyncPausesPenPals].
 */
@Composable
internal fun ClassTableList(
    people: List<ImportedPerson>,
    userName: String,
    actions: ClassTableListActions,
    ownSyncPausesPenPals: Boolean = false,
    resetKey: Any? = null,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val drag = remember {
        ListDrag(people, actions, ownSyncPausesPenPals, scroll, with(density) { LIST_PADDING.toPx() }, with(density) { 8.dp.toPx() })
    }
    SideEffect {
        drag.people = people
        drag.actions = actions
        drag.pausesPenPals = ownSyncPausesPenPals
    }
    LaunchedEffect(people, ownSyncPausesPenPals, resetKey) {
        if (drag.dragging == null) drag.rows = ClassTableListRows.of(people, ownSyncPausesPenPals)
    }
    DragEdgeScroll(drag)
    Column(
        modifier.fillMaxSize().onSizeChanged { drag.viewportHeight = it.height }.verticalScroll(scroll).padding(vertical = LIST_PADDING),
    ) {
        drag.rows.forEach { row ->
            key(row.key) {
                val lifted = row.key == drag.dragging
                Box(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = if (lifted) drag.offset else 0f }
                        .then(if (lifted) Modifier.shadow(4.dp) else Modifier)
                        .onSizeChanged { drag.heights[row.key] = it.height },
                ) {
                    ClassTableListRow(row, userName, actions, drag)
                }
            }
        }
    }
}

private val LIST_PADDING = 12.dp

/**
 * The list's rows and the drag of one of them by [offset] from its place, which reorders them on
 * screen and saves the move as it ends. [people], [actions] and [pausesPenPals] are kept the
 * latest the list was given; [padding] is the list's top padding and [slop] how far a finger goes
 * before it heads anywhere, in pixels.
 */
private class ListDrag(
    var people: List<ImportedPerson>,
    var actions: ClassTableListActions,
    var pausesPenPals: Boolean,
    private val scroll: ScrollState,
    private val padding: Float,
    private val slop: Float,
) : RowDrag {
    var rows by mutableStateOf(ClassTableListRows.of(people, pausesPenPals))
    var dragging by mutableStateOf<String?>(null)
    var offset by mutableFloatStateOf(0f)
    var viewportHeight by mutableIntStateOf(0)
    val heights = mutableMapOf<String, Int>()

    /** Which way the finger is heading, the edge scroll's cue. */
    private var heading = DragHeading(slop)

    /** The rows' order as the drag began, which a drop that changed nothing still has. */
    private var before: List<String> = emptyList()

    override fun start(key: String) {
        dragging = key
        before = rows.map { it.key }
        offset = 0f
        heading = DragHeading(slop)
    }

    override fun by(delta: Float) {
        heading.track(delta)
        shift(delta)
    }

    private fun shift(delta: Float) {
        val key = dragging ?: return
        val (moved, left) = ClassTableListRows.dragged(rows, key, offset + delta) { heights[it.key]?.toFloat() }
        rows = moved
        offset = left
    }

    override fun end() {
        val key = dragging
        dragging = null
        offset = 0f
        // The rows as dropped, less anyone the store no longer holds, such as a pen pal whose
        // pairing ended under the drag.
        val left = rows.filter { row -> row !is ClassTableListRows.Person || people.any { it.id == row.key } }
        val index = left.indexOfFirst { it.key == key }
        val moved = left.getOrNull(index) as? ClassTableListRows.Person
        val stored = ClassTableListRows.of(people, pausesPenPals)
        val target = if (moved == null || rows.map { it.key } == before) null else {
            ClassTableListRows.target(left, index) { id, placement -> people.any { it.id == id && it.placement == placement } }
        }
        // Nothing to save, as the drag took no one past anyone, the store holds the person where
        // they were dropped already, or the person went while dragged: back to what the store
        // holds, which may have changed under the drag, as another device's move of a pen pal
        // does, and which a drop that changed nothing must not undo. Set here, as a list the store
        // did not change draws nothing new.
        if (moved == null || target == null || target == ClassTableListRows.target(stored, stored.indexOfFirst { it.key == key })) {
            rows = stored
            return
        }
        actions.onMove(moved.person.id, target.first, target.second)
    }

    override fun cancel() {
        dragging = null
        offset = 0f
        rows = ClassTableListRows.of(people, pausesPenPals)
    }

    /**
     * How far to scroll the list this frame: [speed] down while the dragged row's middle is within
     * [edge] of the list's bottom, up within [edge] of its top, else 0. Only while the finger heads
     * toward that edge, so a row grabbed near an edge stays until dragged to it.
     */
    fun edgeStep(edge: Float, speed: Float): Float {
        val index = rows.indexOfFirst { it.key == dragging }.takeIf { it >= 0 } ?: return 0f
        val top = padding + rows.take(index).sumOf { heights[it.key] ?: 0 } - scroll.value + offset
        val middle = top + (heights[rows[index].key] ?: 0) / 2f
        return when {
            middle > viewportHeight - edge && heading.heading > 0 -> speed
            middle < edge && heading.heading < 0 -> -speed
            else -> 0f
        }
    }

    /** Scrolls the list by [step] and moves the dragged row with it, so it stays under the finger; false at an end. */
    suspend fun scroll(step: Float): Boolean {
        val used = scroll.scrollBy(step)
        if (used != 0f) shift(used)
        return used != 0f
    }

    /** What the dragged row's place on screen follows, to wait on for a change. */
    fun moves(): Any = Triple(scroll.value, offset, rows)
}

/**
 * While a dragged row is held near the list's top or bottom edge, where the finger took it,
 * scrolls the list a little each frame, moving the row with it, so a drag reaches sections off
 * screen as a list on the iPhone does. It asks for no frame otherwise, so the page goes idle while
 * the finger rests.
 */
@Composable
private fun DragEdgeScroll(drag: ListDrag) {
    val density = LocalDensity.current
    LaunchedEffect(drag.dragging) {
        if (drag.dragging == null) return@LaunchedEffect
        val edge = with(density) { 48.dp.toPx() }
        val speed = with(density) { 8.dp.toPx() }
        while (true) {
            val step = drag.edgeStep(edge, speed)
            if (step != 0f) {
                withFrameNanos { }
                if (drag.scroll(step)) continue
            }
            // Nothing to scroll: wait for the finger or the list to move.
            snapshotFlow { drag.moves() }.drop(1).first()
        }
    }
}

/** The section's title, which the switcher's Other submenu shares. */
internal val Placement.title: Int
    get() = when (this) {
        Placement.ROTATION -> R.string.class_table_list_section_double_tap
        Placement.LONG_PRESS_MENU -> R.string.class_table_list_section_long_press
        Placement.OTHER -> R.string.class_table_list_section_other
    }
