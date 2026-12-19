package org.ntust.app.tigerduck.data.cache

import android.content.Context
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File

/**
 * `course_lookups.json` keeps QueryCourse's rows as they came, and Gson writes no key for a null:
 * a course the school named no teacher for is on disk without `CourseTeacher`, from this build or
 * an older one. Read back, its rows are as the query's own are, so a lookup the cache answers
 * builds the course instead of throwing. Made-up names.
 */
class DataCacheCourseLookupsTest {

    private lateinit var context: Context
    private lateinit var cache: DataCache

    @Before
    fun setUp() {
        context = JvmContext()
        cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
    }

    private fun write(json: String) = File(File(context.cacheDir, "TigerDuckCache"), "course_lookups.json").writeText(json)

    @Test
    fun `a cached row with no teacher, or a null one, reads as none`() = runTest {
        write(
            """{
              "1152_AI6002301_zh":{"results":[{"Semester":"1152","CourseNo":"AI6002301","CourseName":"Made-up Seminar","CreditPoint":"3","Node":"T6,T7"}],"cachedAt":5},
              "1152_AS5026701_zh":{"results":[{"Semester":"1152","CourseNo":"AS5026701","CourseName":"Made-up Lab","CourseTeacher":null,"CreditPoint":"2","Node":"M3"}],"cachedAt":6},
              "1152_CS1001301_zh":{"results":[{"Semester":"1152","CourseNo":"CS1001301","CourseName":"Made-up Course","CourseTeacher":"Made-up Teacher","CreditPoint":"3","Node":"R2"}],"cachedAt":7}
            }""",
        )

        val lookups = cache.loadCourseLookups()

        assertEquals(setOf("1152_AI6002301_zh", "1152_AS5026701_zh", "1152_CS1001301_zh"), lookups.keys)
        assertEquals("", lookups.getValue("1152_AI6002301_zh").results.single().courseTeacher)
        assertEquals("T6,T7", lookups.getValue("1152_AI6002301_zh").results.single().node)
        assertEquals(5L, lookups.getValue("1152_AI6002301_zh").cachedAt)
        assertEquals("", lookups.getValue("1152_AS5026701_zh").results.single().courseTeacher)
        assertEquals("Made-up Teacher", lookups.getValue("1152_CS1001301_zh").results.single().courseTeacher)
    }

    /** An entry with nothing usable is left out, so the next lookup asks the school again. */
    @Test
    fun `rows with no number or name are left out, and an entry left with none is dropped`() = runTest {
        write(
            """{
              "1152_AI6002301_zh":{"results":[{"CourseName":"No number"},{"Semester":"1152","CourseNo":"AI6002301","CourseName":"Made-up Seminar"}],"cachedAt":5},
              "1152_XX0000001_zh":{"results":[{"CourseNo":"XX0000001"}],"cachedAt":5},
              "1152_XX0000002_zh":{"cachedAt":5},
              "1152_XX0000003_zh":null
            }""",
        )

        val lookups = cache.loadCourseLookups()

        assertEquals(setOf("1152_AI6002301_zh"), lookups.keys)
        assertEquals(listOf("AI6002301"), lookups.getValue("1152_AI6002301_zh").results.map { it.courseNo })
    }

    @Test
    fun `what a lookup saves reads back the same`() = runTest {
        write("""{"1152_AI6002301_zh":{"results":[{"Semester":"1152","CourseNo":"AI6002301","CourseName":"Made-up Seminar","CourseTeacher":null}],"cachedAt":5}}""")
        val loaded = cache.loadCourseLookups()

        cache.saveCourseLookups(loaded, testSignIn())

        assertEquals(loaded, cache.loadCourseLookups())
    }
}
