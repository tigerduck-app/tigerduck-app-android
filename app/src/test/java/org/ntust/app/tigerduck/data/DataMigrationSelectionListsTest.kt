package org.ntust.app.tigerduck.data

import android.content.Context
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File

/**
 * The schema 6 → 7 step: course selection split its list on 2026-12-21, and builds before it
 * filed D01's courses, the term in session's (1151), under the term selection is open for (1152).
 * The step drops what they kept of that, told by the files themselves: a later term's course
 * selection answer, with its time, and its course cache, when they hold 1151's courses. Run as an
 * upgrade runs it, from schema 6. Made-up course numbers.
 */
class DataMigrationSelectionListsTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private lateinit var cacheDir: File
    private lateinit var userDataDir: File

    @Before
    fun setUp() {
        cacheDir = File(context.cacheDir, "TigerDuckCache").apply { mkdirs() }
        userDataDir = File(context.filesDir, "TigerDuckData").apply { mkdirs() }
    }

    /** The app's first launch after an upgrade from a schema 6 build. */
    private fun upgrade(finishes: Boolean = true) {
        prefs.dataSchemaVersion = 6
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sessions = AccountSessions(
            DebugFixtureStore(context), scope,
            SignOutOwed(context.getSharedPreferences("wipe", Context.MODE_PRIVATE)), SharedPrefsMailStateStore(context),
        )
        val credentials = CredentialManager(context.getSharedPreferences("credentials", Context.MODE_PRIVATE))
        assertEquals(DataMigration.Outcome.Ok, DataMigration(context, prefs, credentials, sessions).run())
        scope.cancel()
        assertEquals(if (finishes) DataMigration.CURRENT_SCHEMA else 6, prefs.dataSchemaVersion)
    }

    private fun write(dir: File, name: String, body: String) = File(dir, name).apply { writeText(body) }

    private fun courses(term: String, vararg nos: String) =
        write(cacheDir, "courses_$term.json", nos.joinToString(",", "[", "]") { """{"courseNo":"$it","courseName":"A"}""" })

    private fun rosters(body: String) = write(userDataDir, "selection_rosters.json", body)

    private fun answeredAt(body: String) = write(userDataDir, "selection_answered_at.json", body)

    private fun assertJson(expected: String, file: File) =
        assertEquals(JsonParser.parseString(expected), JsonParser.parseString(file.readText()))

    @Test
    fun `an upgrade drops 1151's courses filed under 1152, and keeps 1151's own`() {
        val rosters = rosters("""{"1142":["XC0000003"],"1151":["XA0000001","XB0000002"],"1152":["XA0000001","XB0000002"]}""")
        val answeredAt = answeredAt("""{"1151":1790000000000,"1152":1797800000000}""")
        val misfiled = courses("1152", "XA0000001")
        val kept = listOf(courses("1151", "XA0000001", "XB0000002"), courses("1142", "XC0000003"))

        upgrade()

        assertFalse(misfiled.exists())
        assertEquals(listOf(true, true), kept.map { it.exists() })
        assertJson("""{"1142":["XC0000003"],"1151":["XA0000001","XB0000002"]}""", rosters)
        assertJson("""{"1151":1790000000000}""", answeredAt)
    }

    /** The catalogue last read says 1151 on a phone that has not asked since, and 1161 on one that upgrades late. */
    @Test
    fun `the term the catalogue last gave does not matter`() {
        for (selection in listOf("1151", "1152", "1161", null)) {
            prefs.semesterCatalogSelection = selection
            val inSession = courses("1151", "XA0000001")
            val misfiled = courses("1152", "XA0000001")
            rosters("""{"1151":["XA0000001"],"1152":["XA0000001"]}""")

            upgrade()

            assertTrue("$selection", inSession.exists())
            assertFalse("$selection", misfiled.exists())
        }
    }

    /** DataCache leaves out such a row alone; the rest still say what 1151 holds. */
    @Test
    fun `a row with no course number does not hide the rest of 1151's`() {
        write(cacheDir, "courses_1151.json", """[{"courseNo":null},{"courseNo":"XA0000001","courseName":"A"}]""")
        answeredAt("""{"1152":1803000000000}""")
        val own = courses("1152", "XN0000005")

        upgrade()

        assertTrue(own.exists())
    }

    @Test
    fun `a null in 1151's answer does not hide the rest of it`() {
        rosters("""{"1151":[null,"XA0000001"],"1152":["XN0000005"]}""")
        answeredAt("""{"1152":1803000000000}""")
        val own = courses("1152", "XN0000005")

        upgrade()

        assertTrue(own.exists())
    }

    @Test
    fun `answers that cannot be written again stay whole, and the next launch drops the misfiled term`() {
        val rosters = rosters("""{"1151":["XA0000001"],"1152":["XA0000001"]}""")
        val before = rosters.readText()
        // In the way of the write's temporary file, as storage that has run out is.
        val inTheWay = File(userDataDir, rosters.name + DataCache.TEMP_SUFFIX).apply { mkdirs() }
        File(inTheWay, "x").writeText("x")

        upgrade(finishes = false)
        assertEquals(before, rosters.readText())

        inTheWay.deleteRecursively()
        upgrade()
        assertJson("""{"1151":["XA0000001"]}""", rosters)
    }

    /** 1151 last synced with other courses than D01 listed later: no course in common says nothing. */
    @Test
    fun `a later term answered while D01 still listed 1151 goes with no course in common`() {
        val rosters = rosters("""{"1151":["XA0000001"],"1152":["XB0000002"]}""")
        val answeredAt = answeredAt("""{"1151":1790000000000,"1152":1797800000000}""")
        val misfiled = courses("1152", "XB0000002")

        upgrade()

        assertFalse(misfiled.exists())
        assertJson("""{"1151":["XA0000001"]}""", rosters)
        assertJson("""{"1151":1790000000000}""", answeredAt)
    }

    /** One a build before this read once D01 listed 1152: right, and with the colors picked on it. */
    @Test
    fun `a later term's list with none of 1151's courses stays`() {
        val rosters = rosters("""{"1151":["XA0000001"],"1152":["XN0000005"]}""")
        val answeredAt = answeredAt("""{"1151":1790000000000,"1152":1803000000000}""")
        val own = courses("1152", "XN0000005")
        val before = listOf(rosters, answeredAt, own).map { it.readText() }

        upgrade()

        assertEquals(before, listOf(rosters, answeredAt, own).map { it.readText() })
    }

    /** The cache keeps only the courses the later term also offers; the answer lists all of 1151's. */
    @Test
    fun `the answer and the cache of a term are judged together`() {
        val rosters = rosters("""{"1151":["XA0000001"],"1152":["XA0000001","XN0000005"]}""")
        val cached = courses("1152", "XN0000005")

        upgrade()

        assertFalse(cached.exists())
        assertJson("""{"1151":["XA0000001"]}""", rosters)
    }

    @Test
    fun `with nothing known of 1151 a later term's list goes`() {
        val cached = courses("1152", "XN0000005")
        val rosters = rosters("""{"1152":["XN0000005"]}""")

        upgrade()

        assertFalse(cached.exists())
        assertJson("{}", rosters)
    }

    /** A build before the answers were kept, or with 1151's answer never given: the caches tell. */
    @Test
    fun `with no answer kept the caches tell`() {
        val inSession = courses("1151", "XA0000001", "XB0000002")
        val misfiled = courses("1152", "XB0000002")
        val untold = courses("1161", "XN0000005")

        upgrade()

        // No time either, so none is known to be its own.
        assertEquals(listOf(true, false, false), listOf(inSession, misfiled, untold).map { it.exists() })
    }

    @Test
    fun `answers that cannot be read go, and the caches still tell`() {
        val unreadable = listOf(rosters("""{"1152":["""), answeredAt("[]"))
        val inSession = courses("1151", "XA0000001")
        val misfiled = courses("1152", "XA0000001")

        upgrade()

        assertEquals(listOf(false, false), unreadable.map { it.exists() })
        assertEquals(listOf(true, false), listOf(inSession, misfiled).map { it.exists() })
    }

    /**
     * The drop list keeps a course 加退選 dropped off the backend's copy, and the next answer clears
     * any it lists again; hand-added courses have nowhere else to come back from.
     */
    @Test
    fun `keeps the drops, the courses added by hand and every other file`() {
        val kept = listOf(
            write(userDataDir, "selection_dropped.json", """{"1152":["XD0000004"]}"""),
            write(userDataDir, "server_dropped.json", """{"1152":["XD0000004"]}"""),
            write(userDataDir, "manual_courses_1152.json", """[{"courseNo":"XA0000001","courseName":"H","isManual":true}]"""),
            write(userDataDir, "deleted_courses.json", """["1152:XE0000005"]"""),
            write(cacheDir, "assignments.json", "[]"),
            write(cacheDir, "courses.json", """[{"courseNo":"XA0000001","courseName":"A"}]"""),
            write(cacheDir, "courses_later.json", """[{"courseNo":"XA0000001","courseName":"A"}]"""),
        )
        courses("1151", "XA0000001")

        upgrade()

        assertEquals(kept.map { true }, kept.map { it.exists() })
    }

    @Test
    fun `an install with nothing kept is left as it is`() {
        cacheDir.delete()
        userDataDir.delete()

        upgrade()

        assertFalse(cacheDir.exists())
        assertFalse(userDataDir.exists())
    }
}
