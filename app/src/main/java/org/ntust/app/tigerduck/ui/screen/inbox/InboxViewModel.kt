package org.ntust.app.tigerduck.ui.screen.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.inbox.InboxContent
import org.ntust.app.tigerduck.inbox.InboxItem
import org.ntust.app.tigerduck.inbox.InboxNotifier
import org.ntust.app.tigerduck.inbox.InboxRefresh
import org.ntust.app.tigerduck.inbox.InboxSource
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.network.NetworkChecker
import javax.inject.Inject

/** What a tap on an item found to open. */
internal sealed interface InboxPlace {
    data class Announcement(val courseId: Int, val discussionId: Int) : InboxPlace

    data class Assignment(val id: String) : InboxPlace

    /** One this phone does not hold: its page on Moodle. */
    data class AssignmentOnMoodle(val cmid: Int) : InboxPlace

    data object Scores : InboxPlace

    data object PenPalRequests : InboxPlace

    data class PenPal(val id: String) : InboxPlace

    /** The pen pals, one of whom has left since. */
    data object PenPals : InboxPlace
}

internal data class InboxState(
    val items: List<InboxItem> = emptyList(),
    /** What the class table calls the courses, by their number. */
    val courseNames: Map<String, String> = emptyMap(),
    /** When Moodle last answered with the list; null for never. */
    val syncedAtMs: Long? = null,
) {
    val hasUnread: Boolean get() = items.any { !it.isRead }

    fun courseName(item: InboxItem): String? = item.course?.let { courseNames[it.courseNo] ?: it.name }
}

/** The notifications page's list and its refreshes. */
@OptIn(StartsAccountWork::class)
@HiltViewModel
class InboxViewModel @Inject constructor(
    private val store: InboxStore,
    private val refresh: InboxRefresh,
    private val notifier: InboxNotifier,
    private val session: AccountSession,
    private val dataCache: DataCache,
    private val people: ImportedClassTableStore,
    private val network: NetworkChecker,
) : ViewModel() {
    private val courseNames = dataCache.backgroundSyncVersion.map { _ ->
        dataCache.loadCourses().associate { it.courseNo to it.displayName }
    }

    internal val state: StateFlow<InboxState> = combine(store.document, courseNames) { document, names ->
        InboxState(document.items, names, document.lastRead(InboxSource.MOODLE_NOTIFICATIONS))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InboxState(store.document.value.items))

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /** The first load, with nothing to list yet. */
    private val _isFirstLoad = MutableStateFlow(store.document.value.lastRead(InboxSource.MOODLE_NOTIFICATIONS) == null)
    val isFirstLoad: StateFlow<Boolean> = _isFirstLoad.asStateFlow()

    private val _unreadOnly = MutableStateFlow(false)
    val unreadOnly: StateFlow<Boolean> = _unreadOnly.asStateFlow()

    init {
        viewModelScope.launch {
            refresh.run(session.current)
            _isFirstLoad.value = false
        }
    }

    fun pull() {
        if (!_isRefreshing.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                if (network.isReachable()) refresh.pull(session.current)
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun showUnreadOnly(value: Boolean) {
        _unreadOnly.value = value
    }

    /** The page is on the screen, which shows its news itself, or left it. */
    fun shown(isShown: Boolean) {
        notifier.isPageShown = isShown
        if (isShown) notifier.cancel()
    }

    fun setRead(isRead: Boolean, item: InboxItem) = store.setRead(isRead, session.current) { it.key == item.key }

    fun markAllRead() = store.setRead(true, session.current) { true }

    /** The listed item of [key], for a tapped notification. */
    fun item(key: String): InboxItem? = store.document.value.items.firstOrNull { it.key == key }

    /**
     * Marks [item] read and finds what it opens. An assignment a background check found may not be
     * held yet: the term's assignments are asked again for it, and one still missing opens on Moodle.
     */
    internal suspend fun open(item: InboxItem): InboxPlace? {
        setRead(true, item)
        return when (val content = item.content) {
            is InboxContent.Announcement ->
                item.course?.let { InboxPlace.Announcement(it.moodleId, content.discussionId) }
            is InboxContent.NewAssignment -> assignment(content.id, content.cmid)
            is InboxContent.Graded -> assignment(content.id, content.cmid)
            is InboxContent.TermGrade -> InboxPlace.Scores
            is InboxContent.PenPalRequest -> InboxPlace.PenPalRequests
            is InboxContent.PenPalPaired ->
                if (people.load().people.any { it.id == content.id && it.penPal != null }) InboxPlace.PenPal(content.id) else InboxPlace.PenPals
        }
    }

    private suspend fun assignment(id: Int, cmid: Int): InboxPlace {
        val held = InboxPlace.Assignment(id.toString())
        suspend fun isHeld() = dataCache.loadAssignments().any { it.assignmentId == held.id }
        if (isHeld()) return held
        _isRefreshing.value = true
        try {
            refresh.pull(session.current)
        } finally {
            _isRefreshing.value = false
        }
        return if (isHeld()) held else InboxPlace.AssignmentOnMoodle(cmid)
    }
}
