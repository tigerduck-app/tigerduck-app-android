package org.ntust.app.tigerduck.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File

/**
 * The schema 7 → 8 step as an upgrade runs it, over copies where [DataCache] itself keeps them.
 * What [MoodleUncheckedCopies] takes and leaves is [MoodleUncheckedCopiesTest]'s.
 */
class DataMigrationMoodleCopiesTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)

    /** The app's first launch after an upgrade from a build of [schema]. */
    private fun upgrade(schema: Int) {
        prefs.dataSchemaVersion = schema
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val sessions = AccountSessions(
                DebugFixtureStore(context), scope,
                SignOutOwed(context.getSharedPreferences("wipe", Context.MODE_PRIVATE)), SharedPrefsMailStateStore(context),
            )
            val credentials = CredentialManager(context.getSharedPreferences("credentials", Context.MODE_PRIVATE))
            assertEquals(DataMigration.Outcome.Ok, DataMigration(context, prefs, credentials, sessions).run())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `an upgrade from schema 6 or 7 deletes the Materials lists and the course files, and nothing else of Moodle's`() = runTest {
        val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))
        val signIn = SignInSeries().current
        for (schema in listOf(6, 7)) {
            cache.saveMoodleData(MoodleCourseMaterials(emptyList()), 1L, "courses/20119/materials", ACCOUNT, signIn)
            cache.saveMoodleData(MoodleCourseGrades(emptyList()), 1L, "courses/20119/grades", ACCOUNT, signIn)
            val list = File(cache.moodleFilesDir(ACCOUNT), "courses/20119/materials.json")
            val grades = File(cache.moodleFilesDir(ACCOUNT), "courses/20119/grades.json")
            val downloads = cache.moodleDownloadsDir(ACCOUNT)
            val file = File(downloads, "20119/m9301/0123456789abcdef/1/slides.pdf")
            val picture = File(downloads, "pictures/42-3/A.jpg")
            for (copy in listOf(file, picture)) {
                copy.parentFile!!.mkdirs()
                copy.writeText("x")
            }
            assertTrue("$schema: kept where the step looks", list.exists() && grades.exists())

            upgrade(schema)

            assertEquals(8, prefs.dataSchemaVersion)
            assertFalse("$schema: the list", list.exists())
            assertFalse("$schema: the file", file.exists())
            assertTrue("$schema: the rest", grades.exists() && picture.exists())
        }
    }

    private companion object {
        const val ACCOUNT = "B11300001"
    }
}
