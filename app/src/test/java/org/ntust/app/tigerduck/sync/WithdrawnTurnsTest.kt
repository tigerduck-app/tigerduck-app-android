package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class WithdrawnTurnsTest {

    @Test
    fun `each turn of the switch syncs, but while no course goes up`() = runTest {
        val shows = MutableStateFlow(true)
        var uploads = true
        var syncs = 0
        val following = launch { syncAtEachTurn(shows, { uploads }) { syncs++ } }
        runCurrent()
        assertEquals("a launch is no turn", 0, syncs)

        shows.value = false
        runCurrent()
        assertEquals(1, syncs)
        shows.value = true
        runCurrent()
        assertEquals(2, syncs)

        uploads = false
        shows.value = false
        runCurrent()
        assertEquals(2, syncs)
        following.cancel()
    }

    /** `WithdrawnTurnUploadTest` follows it from there to the backend. */
    @Test
    fun `the app follows the switch from its launch`() {
        val app = source("TigerDuckApp.kt")
        assertEquals(1, Regex("""startWithdrawnTurns\(this, appScope, appPreferences\)""").findAll(app).count())
        assertEquals("called from onCreate", 1, Regex("""\n        startDeviceReports\(\)""").findAll(app).count())
        assertEquals(
            "the worker's fetch sends a term withdrawn from whole", 1,
            Regex("""pushApiClient\.uploadOwedWithdrawn\(dataCache, semester""").findAll(source("notification/TermCourseSync.kt")).count(),
        )
    }

    private fun source(path: String): String {
        val rel = "src/main/java/org/ntust/app/tigerduck/$path"
        return generateSequence(File("").absoluteFile) { it.parentFile }.flatMap { sequenceOf(File(it, rel), File(it, "app/$rel")) }.first { it.exists() }.readText()
    }
}
