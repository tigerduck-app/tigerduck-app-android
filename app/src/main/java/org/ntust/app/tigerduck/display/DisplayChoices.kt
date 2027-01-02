package org.ntust.app.tigerduck.display

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.data.preferences.show
import org.ntust.app.tigerduck.data.preferences.shown
import org.ntust.app.tigerduck.demo.keepsDocumentsHere
import org.ntust.app.tigerduck.display.HomeLayoutDocument.Part
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.StampedDocumentCodec
import org.ntust.app.tigerduck.push.StampedDocumentStore
import org.ntust.app.tigerduck.shared.account.SignIn
import java.security.MessageDigest
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The student's choices of how the app looks that follow them between devices: the class table's
 * switches ([ScheduleDisplayDocument]), and Home's sections and the bottom bar's tabs
 * ([HomeLayoutDocument]), as iOS's `ScheduleDisplay` and `HomeArrangement`.
 *
 * What the phone shows stays in [AppPreferences], where every earlier build kept it, and this keeps
 * the documents beside it: a value with an entry there is the entry's, set by an edit here or
 * taken from the server. They stay on the phone through a sign-out for the same student's return,
 * and all of them go at anyone else's sign-in ([studentDidSignIn], iOS's `DisplayChoicesOwner`).
 */
@Singleton
class DisplayChoices internal constructor(
    private val shown: AppPreferences,
    /** [shown]'s own file, so that a full reset takes both. */
    private val prefs: SharedPreferences,
    private val now: () -> Instant = Instant::now,
) {
    @Inject constructor(@ApplicationContext context: Context, shown: AppPreferences) :
        this(shown, context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE))

    private val lock = Any()

    val scheduleDisplay: StampedDocumentStore<ScheduleDisplayDocument> =
        Copy(ScheduleDisplayCodec, ::savedSchedule, { prefs.getBoolean(KEY_SCHEDULE_UNSENT, false) }, ::saveSchedule) { before, after ->
            for ((switch, set) in after.switches) if (set != before.switches[switch]) shown.show(switch, set.value)
        }

    val homeLayout: StampedDocumentStore<HomeLayoutDocument> =
        Copy(HomeLayoutCodec, ::savedLayout, { prefs.getBoolean(KEY_LAYOUT_UNSENT, false) }, ::saveLayout) { before, after ->
            after.readable(Part.LAYOUT)?.takeIf { it != before.readable(Part.LAYOUT) }?.let(::showLayout)
            after.readable(Part.TABS)?.takeIf { it != before.readable(Part.TABS) }?.let(::showTabs)
        }

    /** Shows a layout's [value]; Home is never left empty by what another device shows. */
    private fun showLayout(value: JsonArray) {
        HomeLayoutWire.sections(value)?.let { shown.homeSections = it.ifEmpty(HomeSection::defaults) }
    }

    private fun showTabs(value: JsonArray) {
        HomeLayoutWire.tabNames(value)?.let { shown.configuredTabs = HomeLayoutWire.tabs(it) }
    }

    /** The device's copy of one document, whose sync changes what the phone [shows] with it. */
    private inner class Copy<D>(
        private val codec: StampedDocumentCodec<D>,
        private val saved: () -> D,
        private val unsent: () -> Boolean,
        private val save: (D, unsent: Boolean) -> Unit,
        private val shows: (before: D, after: D) -> Unit,
    ) : StampedDocumentStore<D> {
        override val hasUnsentChanges: Boolean get() = unsent()

        override fun toSend(): D = synchronized(lock) { saved() }

        override suspend fun adopt(synced: D, signIn: SignIn): Boolean {
            signIn.ifCurrent {
                synchronized(lock) {
                    val before = saved()
                    val merged = codec.merged(local = before, server = synced)
                    val kept = codec.kept(merged, own = before)
                    save(kept, unsent() && merged != synced)
                    shows(before, kept)
                }
            }
            return false
        }
    }

    // ---- the student's edits, each shown at once, signed in or out, unless its sign-in has ended; true when there is something new to send ----

    private val _switched = MutableSharedFlow<ClassTableSwitch>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each switch the student turns on this phone: one taken from the server, or put back for another student, is not here. */
    val switched: SharedFlow<ClassTableSwitch> = _switched.asSharedFlow()

    /** How many follow [switched], for a test. */
    internal val watchers: Int get() = _switched.subscriptionCount.value

    fun set(switch: ClassTableSwitch, on: Boolean, signIn: SignIn): Boolean = edit(signIn) {
        if (shown.shown(switch).value == on) return@edit false
        shown.show(switch, on)
        val document = savedSchedule()
        val at = DocumentStamp.after(document.stamps, now())
        saveSchedule(ScheduleDisplayDocument(document.switches + (switch to Stamped(on, at))), !signIn.keepsDocumentsHere)
        _switched.tryEmit(switch)
        true
    }

    fun setSections(sections: List<HomeSection>, signIn: SignIn): Boolean = edit(signIn) {
        val before = shown.homeSections
        shown.homeSections = sections
        change(Part.LAYOUT, signIn, { HomeLayoutWire.layout(before, it) }) { HomeLayoutWire.layout(sections, it) }
    }

    fun setTabs(tabs: List<AppFeature>, signIn: SignIn): Boolean = edit(signIn) {
        val before = shown.configuredTabs
        shown.configuredTabs = tabs
        change(Part.TABS, signIn, { HomeLayoutWire.tabValue(before, it) }) { HomeLayoutWire.tabValue(tabs, it) }
    }

    private fun edit(signIn: SignIn, block: () -> Boolean): Boolean = signIn.ifCurrent { synchronized(lock) { block() } } ?: false

    /** Stamps [part]'s value, [next] over the stored one, unless what was shown [before] makes the same. */
    private fun change(part: Part, signIn: SignIn, before: (JsonArray?) -> JsonArray, next: (JsonArray?) -> JsonArray): Boolean {
        val document = savedLayout()
        val stored = document.readable(part)
        val value = next(stored)
        if (value == before(stored)) return false
        val at = DocumentStamp.after(document.stamps, now())
        saveLayout(document.with(part, Stamped(value, at)), !signIn.keepsDocumentsHere)
        return true
    }

    // ---- whose they are ----

    /**
     * At each start, before anything syncs or signs in, for [studentId], the account the phone has
     * stored: another than the choices' owner, as when the process ended within a sign-in, takes
     * them over as [studentDidSignIn] does.
     *
     * The first one makes what this phone shows from before the sync theirs. Each value that
     * differs from its default is stamped older than any change, so that one made on any device
     * since wins over it. With nobody signed in, or the demo, which [sends] nothing, whose they are
     * is not known, so they stay as they are on this phone and are sent as no one's.
     */
    fun start(studentId: String?, sends: Boolean = true): Unit = synchronized(lock) {
        val isFirst = !prefs.getBoolean(KEY_STARTED, false)
        val isOwned = prefs.contains(KEY_OWNER)
        if (isFirst) prefs.edit().putBoolean(KEY_STARTED, true).apply()
        // Owned at a first start: after a full reset, which clears the mark, and a sign-in since.
        if (studentId != null && (isOwned || !isFirst && sends)) studentDidSignIn(studentId)
        showNewlyKnown()
        if (!isFirst || isOwned || studentId == null || !sends) return
        prefs.edit().putString(KEY_OWNER, mark(studentId)).apply()
        val before = DocumentStamp.of(Instant.EPOCH)
        val switches = ClassTableSwitch.entries.associateWith { shown.shown(it).value }.filter { (switch, on) -> on != switch.default }
        if (switches.isNotEmpty()) saveSchedule(ScheduleDisplayDocument(switches.mapValues { Stamped(it.value, before) }), unsent = true)
        var layout = HomeLayoutDocument()
        val sections = HomeLayoutWire.layout(shown.homeSections, null)
        if (sections != HomeLayoutWire.layout(HomeSection.defaults(), null)) layout = layout.with(Part.LAYOUT, Stamped(sections, before))
        val tabs = shown.configuredTabs
        if (tabs != AppFeature.defaultTabs) layout = layout.with(Part.TABS, Stamped(HomeLayoutWire.tabValue(tabs, null), before))
        if (layout.parts.isNotEmpty()) saveLayout(layout, unsent = true)
    }

    /**
     * Once an update brings pages an earlier build did not know, shows those the documents hold for
     * them: left hidden, they would count as taken off here and go from the document at the next edit.
     */
    private fun showNewlyKnown() {
        val known = AppFeature.entries.filter { it.isImplemented }.joinToString(",", transform = HomeLayoutWire::name)
        if (prefs.getString(KEY_FEATURES, null) == known) return
        prefs.edit().putString(KEY_FEATURES, known).apply()
        val document = savedLayout()
        document.readable(Part.LAYOUT)?.let(::showLayout)
        document.readable(Part.TABS)?.let(::showTabs)
    }

    /**
     * Before a typed sign-in shows: the student whose choices the phone holds finds them, with what
     * the backend had not taken yet, and for anyone else, the demo included, the phone starts as a
     * new one. What was set with no owner known stays as it is on this phone, sent as no one's.
     */
    fun studentDidSignIn(studentId: String): Unit = synchronized(lock) {
        val owner = prefs.getString(KEY_OWNER, null)
        val next = mark(studentId)
        if (owner == next) return
        if (owner != null) {
            ClassTableSwitch.entries.forEach { if (shown.shown(it).value != it.default) shown.show(it, it.default) }
            shown.forgetArrangement()
        }
        // Last, and in one write: cut short before it, the choices are still the other student's, and the next start clears them.
        prefs.edit().putString(KEY_OWNER, next)
            .remove(KEY_SCHEDULE).remove(KEY_SCHEDULE_UNSENT).remove(KEY_LAYOUT).remove(KEY_LAYOUT_UNSENT).apply()
    }

    // ---- storage ----

    private fun savedSchedule() = ScheduleDisplayCodec.read(json(prefs.getString(KEY_SCHEDULE, null)))

    private fun saveSchedule(document: ScheduleDisplayDocument, unsent: Boolean) =
        prefs.edit().putString(KEY_SCHEDULE, ScheduleDisplayCodec.json(document).toString()).putBoolean(KEY_SCHEDULE_UNSENT, unsent).apply()

    private fun savedLayout() = HomeLayoutCodec.read(json(prefs.getString(KEY_LAYOUT, null)))

    private fun saveLayout(document: HomeLayoutDocument, unsent: Boolean) =
        prefs.edit().putString(KEY_LAYOUT, HomeLayoutCodec.json(document).toString()).putBoolean(KEY_LAYOUT_UNSENT, unsent).apply()

    private fun json(saved: String?): JsonObject =
        saved?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: JsonObject()

    // Not the ID itself: the phone keeps it while nobody is signed in.
    private fun mark(studentId: String): String =
        MessageDigest.getInstance("SHA-256").digest(studentId.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY_STARTED = "displayChoicesStarted"
        const val KEY_FEATURES = "displayChoicesFeatures"
        const val KEY_OWNER = "displayChoicesOwner"
        const val KEY_SCHEDULE = "scheduleDisplayDocument"
        const val KEY_SCHEDULE_UNSENT = "scheduleDisplayUnsent"
        const val KEY_LAYOUT = "homeLayoutDocument"
        const val KEY_LAYOUT_UNSENT = "homeLayoutUnsent"
    }
}
