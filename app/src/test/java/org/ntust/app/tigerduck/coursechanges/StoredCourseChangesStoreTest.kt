package org.ntust.app.tigerduck.coursechanges

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture.thursday
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The store's side of the stored copy: the fixture `:shared` decodes, put where the current build
 * puts it, is what a new store reads off the disk.
 */
class StoredCourseChangesStoreTest {

    private val stored = File("../shared/src/test/resources/timeline/course_changes_v1.json").readText()

    /**
     * The demo's feed written as the store reads 4.1.x's copy for the first time: the old copy goes
     * first, and the demo's is what stays on the disk.
     */
    @Test
    fun `a feed written while the old build's copy is being dropped stays`() {
        val disk = JvmContext().getSharedPreferences("stored_course_changes_race", 0).also { it.edit().clear().commit() }
        disk.edit().putString("payload", stored).putString("etag", "W/\"1\"").putString("endpoint", BASE).commit()
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        // Holds the first read of whose copy it is, after the value is read, as a slow first read would.
        val prefs = object : SharedPreferences by disk {
            private var held = false

            override fun getString(key: String?, defValue: String?): String? {
                val value = disk.getString(key, defValue)
                if (key == "account" && !held) {
                    held = true
                    reading.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                return value
            }
        }
        val store = CourseChangeStore(prefs, okhttp3.OkHttpClient(), { BASE }, { true })

        val first = thread { store.current() }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        val writing = thread { store.replaceFeed(DEMO) }
        Thread.sleep(100)
        release.countDown()
        first.join(5_000)
        writing.join(5_000)

        assertEquals("1151", store.current().term)
        assertEquals(1, CourseChangeStore(disk, okhttp3.OkHttpClient(), { BASE }, { true }).current().changes("CC900", thursday).size)
    }

    @Test
    fun `the store reads a stored copy from the current build off the disk`() {
        val prefs = JvmContext().getSharedPreferences("stored_course_changes_test", 0).also { it.edit().clear().commit() }
        prefs.edit().putString("payload", stored).putString("etag", "W/\"1\"").putString("endpoint", "https://api.example.test/v3")
            .putString("account", "school").commit()

        val store = CourseChangeStore(prefs, okhttp3.OkHttpClient(), { "https://api.example.test/v3" }, { true })

        assertEquals("1151", store.current().term)
        assertEquals(4, store.current().changes("CC900", thursday).size)
    }

    private companion object {
        const val BASE = "https://api.example.test/v3"
        const val DEMO = """{"term":"1151","changes":[{"id":7,"course_no":"CC900","kind":"cancelled","periods":null,"class_days":["2026-11-05"]}]}"""
    }
}
