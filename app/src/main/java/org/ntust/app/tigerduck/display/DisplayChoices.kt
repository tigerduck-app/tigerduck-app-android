package org.ntust.app.tigerduck.display

import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.Editor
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
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.putSections
import org.ntust.app.tigerduck.data.preferences.putSwitch
import org.ntust.app.tigerduck.data.preferences.putTabs
import org.ntust.app.tigerduck.data.preferences.removeDisplayChoices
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
 * taken from the server. They stay on the phone through a sign-out for the same student's return.
 *
 * Whose they are is written with them: a student's, the demo's, or nobody's, as on a new phone or
 * one updated while signed out. Each start, sign-in, edit and sync checks it ([claim], iOS's
 * `DisplayChoicesOwner`): nobody's become the student's, and anyone else's go.
 */
@Singleton
class DisplayChoices internal constructor(
    private val shown: AppPreferences,
    /** [shown]'s own file, so that a full reset takes both. */
    private val prefs: SharedPreferences,
    /** The student whose account the phone has stored, or null for none. */
    private val storedStudent: () -> String?,
    private val now: () -> Instant = Instant::now,
) {
    @Inject constructor(@ApplicationContext context: Context, shown: AppPreferences, credentials: CredentialManager) :
        this(shown, context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE), { credentials.ntustStudentId })

    private val lock = Any()

    val scheduleDisplay: StampedDocumentStore<ScheduleDisplayDocument> =
        Copy(ScheduleDisplayCodec, ::savedSchedule, { prefs.getBoolean(KEY_SCHEDULE_UNSENT, false) }, { document, unsent -> putSchedule(document, unsent) }) { before, after ->
            for ((switch, set) in after.switches) if (set != before.switches[switch]) putSwitch(switch, set.value)
        }

    val homeLayout: StampedDocumentStore<HomeLayoutDocument> =
        Copy(HomeLayoutCodec, ::savedLayout, { prefs.getBoolean(KEY_LAYOUT_UNSENT, false) }, { document, unsent -> putLayout(document, unsent) }) { before, after ->
            after.readable(Part.LAYOUT)?.takeIf { it != before.readable(Part.LAYOUT) }?.let { showLayout(it) }
            after.readable(Part.TABS)?.takeIf { it != before.readable(Part.TABS) }?.let { showTabs(it) }
        }

    /** Shows a layout's [value]; Home is never left empty by what another device shows. */
    private fun Editor.showLayout(value: JsonArray) {
        HomeLayoutWire.sections(value)?.let { putSections(it.ifEmpty(HomeSection::defaults)) }
    }

    private fun Editor.showTabs(value: JsonArray) {
        HomeLayoutWire.tabNames(value)?.let { putTabs(HomeLayoutWire.tabs(it)) }
    }

    /** The device's copy of one document, whose sync changes what the phone [shows] with it. */
    private inner class Copy<D>(
        private val codec: StampedDocumentCodec<D>,
        private val saved: () -> D,
        private val unsent: () -> Boolean,
        private val save: Editor.(D, unsent: Boolean) -> Unit,
        private val shows: Editor.(before: D, after: D) -> Unit,
    ) : StampedDocumentStore<D> {
        override val hasUnsentChanges: Boolean get() = unsent()

        // The choices outlast a sign-out, and signed out they are sent for nobody.
        override val sendsFor: String? get() = storedStudent()?.let { owner(it, sends = true) }

        override fun toSend(): D = synchronized(lock) {
            // None while they are not the stored account's: the claim is a write's, under its sign-in.
            if (sendsFor == prefs.getString(KEY_OWNER, NOBODY)) saved() else codec.read(JsonObject())
        }

        override suspend fun adopt(synced: D, signIn: SignIn): Boolean {
            signIn.ifCurrent {
                synchronized(lock) {
                    claimForStored()
                    val before = saved()
                    val merged = codec.merged(local = before, server = synced)
                    val kept = codec.kept(merged, own = before)
                    val unsent = unsent() && merged != synced
                    write {
                        save(kept, unsent)
                        shows(before, kept)
                    }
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
        val document = savedSchedule()
        val at = DocumentStamp.after(document.stamps, now())
        write(signIn) {
            putSwitch(switch, on)
            putSchedule(ScheduleDisplayDocument(document.switches + (switch to Stamped(on, at))), !signIn.keepsDocumentsHere)
        }
        _switched.tryEmit(switch)
        true
    }

    fun setSections(sections: List<HomeSection>, signIn: SignIn): Boolean = edit(signIn) {
        val before = shown.homeSections
        val document = changed(Part.LAYOUT, { HomeLayoutWire.layout(before, it) }) { HomeLayoutWire.layout(sections, it) }
        write(signIn) {
            putSections(sections)
            if (document != null) putLayout(document, !signIn.keepsDocumentsHere)
        }
        document != null
    }

    fun setTabs(tabs: List<AppFeature>, signIn: SignIn): Boolean = edit(signIn) {
        val before = shown.configuredTabs
        val document = changed(Part.TABS, { HomeLayoutWire.tabValue(before, it) }) { HomeLayoutWire.tabValue(tabs, it) }
        write(signIn) {
            putTabs(tabs)
            if (document != null) putLayout(document, !signIn.keepsDocumentsHere)
        }
        document != null
    }

    private fun edit(signIn: SignIn, block: () -> Boolean): Boolean = signIn.ifCurrent {
        synchronized(lock) {
            if (signIn.keepsDocumentsHere) claim(DEMO) else claimForStored()
            block()
        }
    } ?: false

    /** The layout document with [part]'s value, [next] over the stored one, stamped; null when what was shown [before] makes the same. */
    private fun changed(part: Part, before: (JsonArray?) -> JsonArray, next: (JsonArray?) -> JsonArray): HomeLayoutDocument? {
        val document = savedLayout()
        val stored = document.readable(part)
        val value = next(stored)
        if (value == before(stored)) return null
        return document.with(part, Stamped(value, DocumentStamp.after(document.stamps, now())))
    }

    // ---- whose they are ----

    /**
     * At each start, before anything syncs or signs in, for [studentId], the account the phone has
     * stored: [claim]s the choices for them, as a sign-in its process did not live to finish has not.
     *
     * The first one makes what this phone shows from before the sync theirs. Each value that
     * differs from its default is stamped older than any change, so that one made on any device
     * since wins over it. With nobody signed in, whose they are is not known, and the demo, whose
     * account [sends] nothing, has them as its own: neither is sent.
     */
    fun start(studentId: String?, sends: Boolean = true): Unit = synchronized(lock) {
        when {
            prefs.contains(KEY_OWNER) -> if (studentId != null) claim(owner(studentId, sends))
            studentId == null -> write { putString(KEY_OWNER, NOBODY) }
            else -> write {
                putString(KEY_OWNER, owner(studentId, sends))
                if (sends) putShown()
            }
        }
        showNewlyKnown()
    }

    /** What the phone shows that differs from the defaults, as documents to send, stamped older than any change. */
    private fun Editor.putShown() {
        val before = DocumentStamp.of(Instant.EPOCH)
        val switches = ClassTableSwitch.entries.associateWith { shown.shown(it).value }.filter { (switch, on) -> on != switch.default }
        if (switches.isNotEmpty()) putSchedule(ScheduleDisplayDocument(switches.mapValues { Stamped(it.value, before) }), unsent = true)
        var layout = HomeLayoutDocument()
        val sections = HomeLayoutWire.layout(shown.homeSections, null)
        if (sections != HomeLayoutWire.layout(HomeSection.defaults(), null)) layout = layout.with(Part.LAYOUT, Stamped(sections, before))
        val tabs = shown.configuredTabs
        if (tabs != AppFeature.defaultTabs) layout = layout.with(Part.TABS, Stamped(HomeLayoutWire.tabValue(tabs, null), before))
        if (layout.parts.isNotEmpty()) putLayout(layout, unsent = true)
    }

    /**
     * Once an update brings pages an earlier build did not know, shows those the documents hold for
     * them: left hidden, they would count as taken off here and go from the document at the next edit.
     */
    private fun showNewlyKnown() {
        val known = AppFeature.entries.filter { it.isImplemented }.joinToString(",", transform = HomeLayoutWire::name)
        if (prefs.getString(KEY_FEATURES, null) == known) return
        val document = savedLayout()
        write {
            putString(KEY_FEATURES, known)
            document.readable(Part.LAYOUT)?.let { showLayout(it) }
            document.readable(Part.TABS)?.let { showTabs(it) }
        }
    }

    /**
     * Before a typed sign-in, [signIn], shows, the demo's included: the student whose choices the
     * phone holds finds them, with what the backend had not taken yet, and for anyone else the
     * phone starts as a new one. A sign-in a sign-out has ended since, which never shows, takes none.
     */
    fun studentDidSignIn(studentId: String, signIn: SignIn) {
        val _ = signIn.ifCurrent {
            synchronized(lock) { claim(owner(studentId, sends = !signIn.keepsDocumentsHere)) }
        }
    }

    /** [claim]s them for the account stored, before a write of them under its sign-in, inside [SignIn.ifCurrent]. */
    private fun claimForStored() {
        storedStudent()?.let { claim(owner(it, sends = true)) }
    }

    /**
     * The one rule of whose the choices are, for [next], who is signed in. Nobody's stay as they are
     * on this phone, sent once [next] changes them; the demo only looks at them, until its first
     * edit makes them its own. Another's all go, in the write that makes [next] the owner.
     */
    private fun claim(next: String) {
        val owner = prefs.getString(KEY_OWNER, NOBODY)
        if (owner == next || owner == NOBODY && next == DEMO) return
        write {
            putString(KEY_OWNER, next)
            if (owner != NOBODY) removeDisplayChoices()
            remove(KEY_SCHEDULE)
            remove(KEY_SCHEDULE_UNSENT)
            remove(KEY_LAYOUT)
            remove(KEY_LAYOUT_UNSENT)
        }
    }

    // Not the ID itself: the phone keeps it while nobody is signed in.
    private fun owner(studentId: String, sends: Boolean): String = if (!sends) DEMO else
        MessageDigest.getInstance("SHA-256").digest(studentId.trim().uppercase().toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- storage ----

    /**
     * One write of what is shown, the documents and their owner, which share a file, so that a
     * process that ends leaves all of [change] or none; then shows it.
     */
    private fun write(change: Editor.() -> Unit) {
        prefs.edit().apply(change).apply()
        shown.reloadDisplayChoices()
    }

    /** An edit under [signIn], with whose it is: the demo's own, or nobody's while no student has them. */
    private fun write(signIn: SignIn, change: Editor.() -> Unit) = write {
        change()
        if (signIn.keepsDocumentsHere) putString(KEY_OWNER, DEMO) else if (!prefs.contains(KEY_OWNER)) putString(KEY_OWNER, NOBODY)
    }

    private fun savedSchedule() = ScheduleDisplayCodec.read(json(prefs.getString(KEY_SCHEDULE, null)))

    private fun Editor.putSchedule(document: ScheduleDisplayDocument, unsent: Boolean) {
        putString(KEY_SCHEDULE, ScheduleDisplayCodec.json(document).toString())
        putBoolean(KEY_SCHEDULE_UNSENT, unsent)
    }

    private fun savedLayout() = HomeLayoutCodec.read(json(prefs.getString(KEY_LAYOUT, null)))

    private fun Editor.putLayout(document: HomeLayoutDocument, unsent: Boolean) {
        putString(KEY_LAYOUT, HomeLayoutCodec.json(document).toString())
        putBoolean(KEY_LAYOUT_UNSENT, unsent)
    }

    private fun json(saved: String?): JsonObject =
        saved?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: JsonObject()

    private companion object {
        const val KEY_FEATURES = "displayChoicesFeatures"
        const val KEY_OWNER = "displayChoicesOwner"
        const val KEY_SCHEDULE = "scheduleDisplayDocument"
        const val KEY_SCHEDULE_UNSENT = "scheduleDisplayUnsent"
        const val KEY_LAYOUT = "homeLayoutDocument"
        const val KEY_LAYOUT_UNSENT = "homeLayoutUnsent"

        // Owners that are no student's hash.
        const val NOBODY = "nobody"
        const val DEMO = "demo"
    }
}
