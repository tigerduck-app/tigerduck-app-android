package org.ntust.app.tigerduck.display

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.data.model.AppFeature.SCORE
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.model.HomeSection.HomeSectionType
import org.ntust.app.tigerduck.data.model.WidgetItem
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.data.preferences.shown
import org.ntust.app.tigerduck.push.DocumentServer
import org.ntust.app.tigerduck.push.SettingsDocumentEnvelope
import org.ntust.app.tigerduck.push.StampedDocumentCodec
import org.ntust.app.tigerduck.push.StampedDocumentStore
import org.ntust.app.tigerduck.push.syncStampedDocument
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.time.Instant

/**
 * The display choices of a student on their devices, each with its own stores, over one backend's
 * documents (iOS SyncedDisplayStoreTests, SyncedDisplayAccountMoveMigrationTests).
 */
class DisplayChoicesTest {

    private val schedule = DocumentServer()
    private val layout = DocumentServer()
    private val signIn = testSignIn()
    private val demo = SignInSeries(demo = true).current

    private inner class Phone(private val context: JvmContext = JvmContext()) {
        var minute = 0L
        val prefs = AppPreferences(context)

        /** Whose account the phone has stored, as far as a test needs it. */
        var stored: String? = null
        val choices = DisplayChoices(prefs, context.getSharedPreferences("tigerduck_prefs", 0), { stored }) { Instant.ofEpochSecond(1_793_620_800L + 60 * minute) }

        /** The app after the next start of its process, over the same files. */
        fun restarted() = Phone(context).also { it.minute = minute }

        fun sync(signIn: SignIn = this@DisplayChoicesTest.signIn) {
            run(choices.scheduleDisplay, ScheduleDisplayCodec, schedule, signIn)
            run(choices.homeLayout, HomeLayoutCodec, layout, signIn)
        }

        private fun <D> run(store: StampedDocumentStore<D>, codec: StampedDocumentCodec<D>, server: DocumentServer, signIn: SignIn) = runBlocking {
            store.adopt(syncStampedDocument(store.toSend(), codec, server) { true }!!, signIn)
        }

        operator fun get(switch: ClassTableSwitch) = prefs.shown(switch).value
        operator fun set(switch: ClassTableSwitch, on: Boolean) { choices.set(switch, on, signIn) }
        val unsent get() = choices.scheduleDisplay.hasUnsentChanges || choices.homeLayout.hasUnsentChanges
    }

    private val writes get() = schedule.writes.size + layout.writes.size
    private fun json(text: String) = JsonParser.parseString(text).asJsonObject
    private fun DocumentServer.hold(text: String) { stored = SettingsDocumentEnvelope(json(text), (stored?.revision ?: 0) + 1) }
    private val DocumentServer.document: JsonObject get() = stored!!.document

    private val custom = HomeSection("mine", HomeSectionType.CUSTOM, "Mine", 2, isVisible = true, widgets = listOf(WidgetItem("w", SCORE)))

    // ---- the update ----

    @Test
    fun `an update changes nothing shown and first sends only what differs from the default, older than any change`() {
        val phone = Phone()
        phone.prefs.showClassroomInClassTable = false
        phone.prefs.alwaysShowAllPeriods = false
        phone.prefs.configuredTabs = listOf(HOME, CLASS_TABLE, SCHOOL_MAIL)
        phone.prefs.homeSections = HomeSection.defaults() + custom

        phone.choices.start(STUDENT)
        phone.sync()

        assertFalse(phone[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL), phone.prefs.configuredTabs)
        assertEquals(HomeSection.defaults() + custom, phone.prefs.homeSections)
        assertEquals(json("""{"room": {"value": false, "at": "$OLDEST"}}"""), schedule.document)
        assertEquals(OLDEST, layout.document.getAsJsonObject("layout").get("at").asString)
        assertEquals(OLDEST, layout.document.getAsJsonObject("tabs").get("at").asString)
        assertFalse(phone.unsent)
    }

    @Test
    fun `an update with everything at its default sends nothing, and takes what another device chose`() {
        val phone = Phone()
        phone.choices.start(STUDENT)
        phone.sync()
        assertEquals(0, writes)

        schedule.hold("""{"room": {"value": false, "at": "$OLDEST"}}""")
        phone.sync()
        assertFalse(phone[ClassTableSwitch.ROOM])
        assertEquals(0, writes)
    }

    @Test
    fun `an old choice gives way to any change made after the update, and of two old ones the first sent stays`() {
        val phone = Phone()
        phone.choices.start(STUDENT)
        phone[ClassTableSwitch.PIN_TODAY] = true
        phone[ClassTableSwitch.PIN_TODAY] = false
        phone.sync()

        val tablet = Phone()
        tablet.prefs.pinTodayCoursesOnClassTable = true
        tablet.prefs.configuredTabs = listOf(HOME, CALENDAR)
        tablet.choices.start(STUDENT)
        tablet.sync()
        assertFalse("the tablet's old choice does not replace the phone's", tablet[ClassTableSwitch.PIN_TODAY])

        val third = Phone()
        third.prefs.configuredTabs = listOf(HOME, SCORE)
        third.choices.start(STUDENT)
        third.sync()
        assertEquals(listOf(HOME, CALENDAR), third.prefs.configuredTabs)
    }

    @Test
    fun `the update's step runs once, and a later start leaves what was changed since`() {
        val phone = Phone()
        phone.choices.start(STUDENT)
        phone[ClassTableSwitch.ROOM] = false
        val again = phone.restarted()
        again.choices.start(STUDENT)
        again.sync()
        assertFalse(OLDEST in schedule.document.toString())
        assertFalse(again[ClassTableSwitch.ROOM])
    }

    @Test
    fun `a page an earlier build did not know shows after the update that brings it, and an edit then keeps it`() {
        val context = JvmContext()
        Phone(context).apply {
            choices.start(STUDENT)
            layout.hold(
                """{"tabs": {"value": ["home", "gpa"], "format": 1, "at": "2026-11-01T00:00:00.000Z"}, "layout": {"value": [
                {"id": "q", "type": "quickWidgets", "visible": true, "shortcuts": [{"id": "1", "feature": "gpa", "size": "large"}]}],
                "format": 1, "at": "2026-11-01T00:00:00.000Z"}}""",
            )
            sync()
            // As a build without the scores page left it: both documents whole, and the page shown nowhere.
            prefs.configuredTabs = listOf(HOME)
            prefs.homeSections = prefs.homeSections.map { it.copy(widgets = emptyList()) }
        }
        context.getSharedPreferences("tigerduck_prefs", 0).edit().putString("displayChoicesFeatures", "home").apply()

        val updated = Phone(context).apply { choices.start(STUDENT) }
        assertEquals(listOf(HOME, SCORE), updated.prefs.configuredTabs)
        updated.choices.setSections(updated.prefs.homeSections + custom, signIn)
        updated.sync()
        assertTrue(layout.document.toString().contains("\"large\""))
    }

    // ---- changes ----

    @Test
    fun `two switches changed apart both hold on both devices, and then no one writes again`() {
        val phone = Phone().apply { choices.start(STUDENT); minute = 1 }
        val tablet = Phone().apply { choices.start(STUDENT); minute = 2 }
        phone[ClassTableSwitch.ROOM] = false
        tablet[ClassTableSwitch.OUTLINE_REQUIRED] = true
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        tablet.choices.setSections(HomeSection.defaults().reversed(), signIn)

        phone.sync(); tablet.sync(); phone.sync()
        val settled = writes
        repeat(5) { tablet.sync(); phone.sync() }

        assertEquals("no device writes because it read", settled, writes)
        for (device in listOf(phone, tablet, phone.restarted())) {
            assertFalse(device[ClassTableSwitch.ROOM])
            assertTrue(device[ClassTableSwitch.OUTLINE_REQUIRED])
            assertEquals(listOf(HOME, CALENDAR), device.prefs.configuredTabs)
            assertEquals(HomeSection.defaults().reversed().map { it.id }, device.prefs.homeSections.map { it.id })
            assertFalse(device.unsent)
        }
    }

    @Test
    fun `a change back to the default is a change, and one that changes nothing is not`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        assertFalse(phone.choices.set(ClassTableSwitch.ROOM, true, signIn))
        assertFalse(phone.choices.setTabs(AppFeature.defaultTabs, signIn))
        assertFalse(phone.choices.setSections(HomeSection.defaults(), signIn))
        assertFalse(phone.unsent)

        phone[ClassTableSwitch.ROOM] = false
        phone[ClassTableSwitch.ROOM] = true
        phone.sync()
        assertTrue(schedule.document.getAsJsonObject("room").get("value").asBoolean)
    }

    @Test
    fun `every switch travels under the iPhone's name`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        ClassTableSwitch.entries.forEach { phone[it] = !it.default }
        phone.sync()
        assertEquals(setOf("periods_abc", "room", "pin_today", "outline_required", "withdrawn"), schedule.document.keySet())
        val tablet = Phone().apply { choices.start(STUDENT); sync() }
        ClassTableSwitch.entries.forEach { assertEquals(it.name, !it.default, tablet[it]) }
    }

    @Test
    fun `reading the iPhone's text size changes nothing here, and this phone's own is not sent and stays at any sign-in`() {
        schedule.hold("""{"card_text_scale": {"value": 1.35, "at": "2026-12-09T02:05:00.000Z"}}""")
        val phone = Phone()
        phone.prefs.courseNameScale = 1.2f
        phone.choices.start(STUDENT)
        phone.sync()
        assertEquals(1.2f, phone.prefs.courseNameScale, 0.0001f)
        assertEquals("nothing written for reading it, or for this phone's size", 0, writes)

        phone.choices.studentDidSignIn(OTHER, signIn)
        assertEquals(1.2f, phone.prefs.courseNameScale, 0.0001f)
    }

    @Test
    fun `the iPhone's text size and every other key it has stay as they are in a write`() {
        schedule.hold("""{"card_text_scale": {"value": 1.35, "at": "2026-12-09T02:05:00.000Z"}, "room": {"value": "odd", "at": "x", "by": 1}, "future": [1, 2]}""")
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.PIN_TODAY] = true
        phone.sync()

        val written = schedule.document
        assertEquals(json("""{"value": 1.35, "at": "2026-12-09T02:05:00.000Z"}"""), written.get("card_text_scale"))
        assertEquals("odd", written.getAsJsonObject("room").get("value").asString)
        assertEquals(2, written.getAsJsonArray("future").size())
        assertTrue("an entry it cannot read changes nothing here", phone[ClassTableSwitch.ROOM])
    }

    @Test
    fun `a layout from the iPhone shows here, and a reorder here keeps its sizes, unknown shortcuts and fields`() {
        layout.hold(
            """{"layout": {"value": [
                {"id": "q", "type": "quickWidgets", "visible": true, "shortcuts": [{"id": "1", "feature": "gpa", "size": "large"}, {"id": "2", "feature": "parking", "size": "medium"}]},
                {"id": "today-courses", "type": "todayCourses", "visible": true, "shortcuts": []}], "format": 1, "at": "2026-11-01T00:00:00.000Z", "by": "iPhone"}}""",
        )
        val phone = Phone().apply { choices.start(STUDENT); sync() }
        assertEquals(listOf("q", "today-courses"), phone.prefs.homeSectionsShown.value.map { it.id })
        assertEquals(listOf(SCORE), phone.prefs.homeSections[0].widgets.map { it.feature })
        assertEquals(0, writes)

        phone.choices.setSections(phone.prefs.homeSections.reversed(), signIn)
        phone.sync()

        val entry = layout.document.getAsJsonObject("layout")
        assertEquals("iPhone", entry.get("by").asString)
        assertEquals(
            json("""{"id": "q", "type": "quickWidgets", "visible": true, "shortcuts": [{"id": "1", "feature": "gpa", "size": "large"}, {"id": "2", "feature": "parking", "size": "medium"}]}"""),
            entry.getAsJsonArray("value")[1],
        )
    }

    @Test
    fun `a layout with nothing in it, or nothing this build knows, never empties Home or the bar`() {
        layout.hold(
            """{"layout": {"value": [], "format": 1, "at": "2026-11-01T00:00:00.000Z"}, "tabs": {"value": ["parking"], "format": 1, "at": "2026-11-01T00:00:00.000Z"}}""",
        )
        val phone = Phone().apply { choices.start(STUDENT); sync() }
        assertEquals(HomeSection.defaults(), phone.prefs.homeSectionsShown.value)
        assertEquals(AppFeature.defaultTabs, phone.prefs.configuredTabsShown.value)
        assertEquals(0, writes)
    }

    @Test
    fun `a newer format's part is not written over, and the phone keeps and changes its own`() {
        val newer = """{"value": [{"group": ["gpa"]}], "format": 2, "at": "2026-11-01T00:00:00.000Z"}"""
        layout.hold("""{"tabs": $newer}""")
        val phone = Phone().apply { choices.start(STUDENT) }
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        phone.sync()
        assertEquals("nothing written for it alone", 0, writes)
        assertFalse(phone.unsent)
        assertEquals(listOf(HOME, CALENDAR), phone.restarted().prefs.configuredTabs)

        phone.choices.setSections(HomeSection.defaults().reversed(), signIn)
        phone.sync()
        assertEquals(json(newer), layout.document.get("tabs"))
        assertEquals(1, layout.document.getAsJsonObject("layout").get("format").asInt)
        assertEquals(listOf(HOME, CALENDAR), phone.prefs.configuredTabs)
    }

    @Test
    fun `a change made while a sync was out stays, and goes with the next one`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.PIN_TODAY] = true
        schedule.beforeWrite = { phone.minute = 5; phone[ClassTableSwitch.PIN_TODAY] = false }
        phone.sync()
        assertFalse(phone[ClassTableSwitch.PIN_TODAY])
        assertTrue(phone.unsent)
        phone.sync()
        assertFalse(schedule.document.getAsJsonObject("pin_today").get("value").asBoolean)
        assertFalse(phone.unsent)
    }

    @Test
    fun `a write another device got ahead of is merged with what that one wrote`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.PIN_TODAY] = true
        schedule.beforeWrite = { schedule.hold("""{"room": {"value": false, "at": "2026-11-01T00:00:00.000Z"}}""") }
        phone.sync()
        assertEquals(setOf("room", "pin_today"), schedule.document.keySet())
        assertFalse(phone[ClassTableSwitch.ROOM])
    }

    // ---- whose they are ----

    @Test
    fun `the same student finds their choices again after a sign-out, with a change not sent yet`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        val again = phone.restarted()
        again.choices.studentDidSignIn(STUDENT, signIn)
        assertFalse(again[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, CALENDAR), again.prefs.configuredTabs)
        again.sync()
        assertEquals(1, schedule.writes.size)
    }

    @Test
    fun `anyone else starts as on a new phone, and nothing of the student before is sent as theirs`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone[ClassTableSwitch.WITHDRAWN] = true
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        phone.choices.setSections(HomeSection.defaults() + custom, signIn)

        phone.choices.studentDidSignIn(OTHER, signIn)

        ClassTableSwitch.entries.forEach { assertEquals(it.name, it.default, phone[it]) }
        assertEquals(AppFeature.defaultTabs, phone.prefs.configuredTabsShown.value)
        assertFalse(phone.prefs.hasStoredConfiguredTabs)
        assertEquals(HomeSection.defaults(), phone.prefs.homeSectionsShown.value)
        phone.sync()
        assertEquals(0, writes)
    }

    /** The files of [context], whose process ends at the [edits]th write after [dying] is set. */
    private class DyingContext(private val files: JvmContext, private var edits: Int) : ContextWrapper(files) {
        var dying = false

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val file = files.getSharedPreferences(name, mode)
            return object : SharedPreferences by file {
                override fun edit(): SharedPreferences.Editor {
                    check(!dying || edits-- > 0) { "the process ended" }
                    return file.edit()
                }
            }
        }
    }

    @Test
    fun `a process that ends anywhere in the next student's sign-in leaves them nothing of the one before`() {
        for (edits in 0..12) {
            val files = JvmContext()
            Phone(files).apply {
                choices.start(STUDENT)
                ClassTableSwitch.entries.forEach { set(it, !it.default) }
                choices.setTabs(listOf(HOME, CALENDAR), signIn)
                choices.setSections(HomeSection.defaults() + custom, signIn)
            }
            val context = DyingContext(files, edits)
            val dying = DisplayChoices(AppPreferences(context), context.getSharedPreferences("tigerduck_prefs", 0), { null })
            context.dying = true
            val _ = runCatching { dying.studentDidSignIn(OTHER, signIn) }

            // The next start: the stored account is theirs, from before the choices were asked about.
            val next = Phone(files).apply { choices.start(OTHER) }

            ClassTableSwitch.entries.forEach { assertEquals("$it after $edits", it.default, next[it]) }
            assertEquals("after $edits", AppFeature.defaultTabs, next.prefs.configuredTabs)
            assertEquals("after $edits", HomeSection.defaults(), next.prefs.homeSections)
            next.sync()
            assertEquals("after $edits", 0, writes)
        }
    }

    @Test
    fun `a process that ends in the demo's sign-in leaves it nothing of the student before`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        val demo = phone.restarted().apply { choices.start("DEMO", sends = false) }
        assertTrue(demo[ClassTableSwitch.ROOM])
        assertFalse(demo.unsent)
    }

    @Test
    fun `a start as the same student, signed in or out, changes nothing`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        // As an older build may have stored the ID too, which a typed sign-in now puts in capitals.
        for (studentId in listOf(STUDENT, null, STUDENT.lowercase(), STUDENT)) assertFalse(phone.restarted().apply { choices.start(studentId) }[ClassTableSwitch.ROOM])
    }

    @Test
    fun `a process that ends anywhere in the update's step leaves it to the next start, whole`() {
        for (edits in 0..4) {
            val files = JvmContext()
            AppPreferences(files).apply {
                showClassroomInClassTable = false
                configuredTabs = listOf(HOME, CALENDAR)
            }
            val context = DyingContext(files, edits)
            val dying = DisplayChoices(AppPreferences(context), context.getSharedPreferences("tigerduck_prefs", 0), { null })
            context.dying = true
            val _ = runCatching { dying.start(STUDENT) }

            val next = Phone(files).apply { choices.start(STUDENT) }
            assertEquals("after $edits", listOf(false, true), listOf(next[ClassTableSwitch.ROOM], next.unsent))
            assertEquals("after $edits", setOf("room"), ScheduleDisplayCodec.json(next.choices.scheduleDisplay.toSend()).keySet())
            assertEquals("after $edits", setOf("tabs"), HomeLayoutCodec.json(next.choices.homeLayout.toSend()).keySet())
            next.choices.studentDidSignIn(OTHER, signIn)
            assertTrue("after $edits", next[ClassTableSwitch.ROOM])
        }
    }

    @Test
    fun `what the demo showed at the update, or arranged since, is not the next student's`() {
        val updated = Phone().apply { prefs.showClassroomInClassTable = false }
        updated.choices.start("DEMO", sends = false)
        assertFalse("the demo looks as it did", updated[ClassTableSwitch.ROOM])
        updated.choices.setTabs(listOf(HOME, CALENDAR), demo)

        val fresh = Phone().apply { choices.start(null); choices.studentDidSignIn("DEMO", demo) }
        fresh.choices.set(ClassTableSwitch.ROOM, false, demo)
        fresh.choices.setTabs(listOf(HOME, CALENDAR), demo)

        for (phone in listOf(updated, fresh)) {
            // Signed out of the demo, and at a start between: still the demo's.
            val next = phone.restarted().apply { choices.start(null) }
            next.choices.studentDidSignIn(STUDENT, signIn)
            assertTrue(next[ClassTableSwitch.ROOM])
            assertEquals(AppFeature.defaultTabs, next.prefs.configuredTabs)
            next.sync()
        }
        assertEquals(0, writes)
    }

    @Test
    fun `choices from before the update, or made signed out since, are the student's who signs in again, past a look at the demo`() {
        val phone = Phone().apply { prefs.showClassroomInClassTable = false }
        phone.choices.start(null)
        phone.choices.setTabs(listOf(HOME, SCORE), signIn)
        phone.choices.studentDidSignIn("DEMO", demo)
        val again = phone.restarted().apply { choices.start("DEMO", sends = false) }

        again.choices.studentDidSignIn(STUDENT, signIn)
        assertFalse(again[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, SCORE), again.prefs.configuredTabs)

        // Theirs from then on.
        again.choices.studentDidSignIn(OTHER, signIn)
        assertTrue(again[ClassTableSwitch.ROOM])
        assertEquals(AppFeature.defaultTabs, again.prefs.configuredTabs)
    }

    @Test
    fun `choices made signed out are their owner's, and no other student's`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        val signedOut = phone.restarted().apply { choices.start(null) }
        signedOut[ClassTableSwitch.ROOM] = false
        assertFalse(signedOut.restarted().apply { choices.start(STUDENT) }[ClassTableSwitch.ROOM])
        assertTrue(signedOut.restarted().apply { choices.studentDidSignIn(OTHER, signIn) }[ClassTableSwitch.ROOM])
    }

    @Test
    fun `a sign-in that has ended, another student's or the demo's, takes nothing`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        for (isDemo in listOf(false, true)) {
            val series = SignInSeries(demo = isDemo)
            val ended = series.current
            series.end()
            phone.choices.studentDidSignIn(OTHER, ended)
            assertFalse(phone[ClassTableSwitch.ROOM])
            assertTrue(phone.unsent)
        }
    }

    @Test
    fun `a read of them as another student finds none, and takes none from their owner`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone.stored = OTHER
        assertEquals(emptyMap<ClassTableSwitch, Any>(), phone.choices.scheduleDisplay.toSend().switches)
        phone.stored = STUDENT
        assertEquals(setOf(ClassTableSwitch.ROOM), phone.choices.scheduleDisplay.toSend().switches.keys)
        assertFalse(phone[ClassTableSwitch.ROOM])
        assertTrue(phone.unsent)
    }

    @Test
    fun `the demo's first edit, before its sign-in has taken the student's choices, takes them`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone.choices.setTabs(listOf(HOME, CALENDAR), demo)
        phone.choices.studentDidSignIn("DEMO", demo)
        assertTrue(phone[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, CALENDAR), phone.prefs.configuredTabs)
        assertFalse(phone.unsent)
    }

    @Test
    fun `a sync as another student than the choices' owner sends none of them, and takes them away`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        phone.stored = OTHER
        phone.sync()
        assertEquals(0, writes)
        assertTrue(phone[ClassTableSwitch.ROOM])
        assertEquals(AppFeature.defaultTabs, phone.prefs.configuredTabs)
    }

    @Test
    fun `an edit under a sign-in that has ended changes nothing, and one made signed out is kept`() {
        val series = SignInSeries()
        val departing = series.current
        val phone = Phone().apply { choices.start(STUDENT) }
        series.end()
        assertFalse(phone.choices.set(ClassTableSwitch.ROOM, false, departing))
        assertFalse(phone.choices.setTabs(listOf(HOME, CALENDAR), departing))
        assertFalse(phone.choices.setSections(HomeSection.defaults().reversed(), departing))
        assertTrue(phone[ClassTableSwitch.ROOM])
        assertEquals(AppFeature.defaultTabs, phone.prefs.configuredTabs)
        assertEquals(HomeSection.defaults(), phone.prefs.homeSections)
        assertFalse(phone.unsent)

        // Signed out: the time until the next sign-in is that one's.
        series.open()
        assertTrue(phone.choices.set(ClassTableSwitch.ROOM, false, series.current))
        assertTrue(phone.choices.setTabs(listOf(HOME, CALENDAR), series.current))
        assertFalse(phone[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, CALENDAR), phone.restarted().prefs.configuredTabs)
    }

    @Test
    fun `a fifth tab another device put on the bar stays through a reorder here, off the bar`() {
        layout.hold("""{"tabs": {"value": ["home", "classTable", "calendar", "parking", "library", "gpa"], "format": 1, "at": "2026-11-01T00:00:00.000Z"}}""")
        val phone = Phone().apply { choices.start(STUDENT); sync() }
        val four = listOf(HOME, CLASS_TABLE, CALENDAR, AppFeature.LIBRARY)
        assertEquals(four, phone.prefs.configuredTabs)
        assertFalse("the same four are no change", phone.choices.setTabs(four, signIn))

        phone.choices.setTabs(four.reversed(), signIn)
        phone.sync()

        assertEquals(
            listOf("library", "calendar", "parking", "classTable", "home", "gpa"),
            layout.document.getAsJsonObject("tabs").getAsJsonArray("value").map { it.asString },
        )
        val tablet = Phone().apply { choices.start(STUDENT); sync() }
        assertEquals("the four as they were put", four.reversed(), tablet.prefs.configuredTabs)
    }

    @Test
    fun `a run of the student before lands nothing once they are signed out`() {
        val series = SignInSeries()
        val departing = series.current
        val phone = Phone().apply { choices.start(STUDENT) }
        schedule.hold("""{"room": {"value": false, "at": "2026-11-01T00:00:00.000Z"}}""")
        series.end()
        phone.choices.studentDidSignIn(OTHER, signIn)
        phone.sync(departing)
        assertTrue(phone[ClassTableSwitch.ROOM])
    }

    @Test
    fun `updated while signed out, the phone looks as it did and sends nothing as the next student's until they change it`() {
        val phone = Phone()
        phone.prefs.showClassroomInClassTable = false
        phone.prefs.configuredTabs = listOf(HOME, CALENDAR)
        phone.choices.start(null)
        phone.choices.setTabs(listOf(HOME, SCORE), signIn)

        phone.choices.studentDidSignIn(STUDENT, signIn)
        phone.sync()
        assertFalse(phone[ClassTableSwitch.ROOM])
        assertEquals(listOf(HOME, SCORE), phone.prefs.configuredTabs)
        assertEquals(0, writes)

        phone[ClassTableSwitch.ROOM] = true
        phone.sync()
        assertEquals(setOf("room"), schedule.document.keySet())
    }

    @Test
    fun `the demo's changes stay here with nothing to send`() {
        val phone = Phone().apply { choices.start(STUDENT); choices.studentDidSignIn("DEMO", demo) }
        assertTrue(phone.choices.set(ClassTableSwitch.ROOM, false, demo))
        phone.choices.setTabs(listOf(HOME, CALENDAR), demo)
        assertFalse(phone[ClassTableSwitch.ROOM])
        assertFalse(phone.unsent)
    }

    @Test
    fun `a full reset takes them all`() {
        val phone = Phone().apply { choices.start(STUDENT) }
        phone[ClassTableSwitch.ROOM] = false
        phone.choices.setTabs(listOf(HOME, CALENDAR), signIn)
        phone.prefs.clearAllPrefs()
        assertFalse(phone.unsent)
        assertEquals(AppFeature.defaultTabs, phone.prefs.configuredTabsShown.value)
        phone.choices.studentDidSignIn(OTHER, signIn)
        phone.sync()
        assertEquals(0, writes)
    }

    @Test
    fun `a stored document the app cannot read is none, not a crash`() {
        val context = JvmContext()
        context.getSharedPreferences("tigerduck_prefs", 0).edit()
            .putString("scheduleDisplayDocument", "not json").putString("homeLayoutDocument", "[1]").apply()
        val phone = Phone(context)
        phone.choices.start(STUDENT)
        phone.sync()
        assertEquals(0, writes)
    }

    private companion object {
        const val OLDEST = "1970-01-01T00:00:00.000Z"
        const val STUDENT = "B11300000"
        const val OTHER = "B11300001"
    }
}
