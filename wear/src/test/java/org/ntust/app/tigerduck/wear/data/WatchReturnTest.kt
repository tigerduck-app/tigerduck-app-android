package org.ntust.app.tigerduck.wear.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * An activity kept from before comes back through onStart alone, so what a watch missed is looked
 * for there: in the Data Layer, and by asking the phone, whose last send may have failed.
 */
class WatchReturnTest {

    @Test
    fun `the watch app catches up and asks the phone at every return to the front`() {
        val source = File("src/main/java/org/ntust/app/tigerduck/wear/MainActivity.kt").readText()
        val onStart = source.substringAfter("override fun onStart()").substringBefore("\n    }\n")

        assertTrue("PhoneInbox.get(this).catchUp()" in onStart)
        assertTrue("SyncRequester.request(" in onStart)
    }

    @Test
    fun `the watch asks however fresh its schedule is`() {
        val source = File("src/main/java/org/ntust/app/tigerduck/wear/data/SyncRequester.kt").readText()

        assertTrue("suspend fun request(context: Context)" in source)
        assertTrue("syncedAt" !in source)
    }
}
