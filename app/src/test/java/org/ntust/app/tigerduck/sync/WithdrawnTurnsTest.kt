package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import java.io.File

class WithdrawnTurnsTest {

    @Test
    fun `each turn of the switch syncs, but while no course goes up`() = runTest {
        val turns = MutableSharedFlow<ClassTableSwitch>(extraBufferCapacity = 1)
        var uploads = true
        var syncs = 0
        val following = launch { syncAtEachTurn(turns, { uploads }) { syncs++ } }
        runCurrent()
        assertEquals("a launch is no turn", 0, syncs)

        turns.emit(ClassTableSwitch.WITHDRAWN)
        runCurrent()
        assertEquals(1, syncs)
        turns.emit(ClassTableSwitch.WITHDRAWN)
        runCurrent()
        assertEquals(2, syncs)

        uploads = false
        turns.emit(ClassTableSwitch.WITHDRAWN)
        runCurrent()
        assertEquals(2, syncs)
        following.cancel()
    }

    /** `WithdrawnTurnUploadTest` follows it from there to the backend. */
    @Test
    fun `the app follows the switch from its launch`() {
        val app = source("TigerDuckApp.kt")
        fun body(function: String) = app.substringAfter("fun $function() {\n").substringBefore("\n    }\n")
        assertTrue("startWithdrawnTurns(this, appScope, appPreferences, displayChoices)" in body("startDeviceReports"))
        assertTrue("\n        startDeviceReports()\n" in body("onCreate"))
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
