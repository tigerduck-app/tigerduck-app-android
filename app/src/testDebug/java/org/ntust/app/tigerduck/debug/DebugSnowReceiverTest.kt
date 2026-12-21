package org.ntust.app.tigerduck.debug

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Home's snow forced on over `adb shell am broadcast` in a debug build (tigerduck-app-android#957):
 * kept across restarts until cleared, and declared in the debug manifest alone, behind DUMP.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DebugSnowReceiverTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @After
    fun clear() = HomeSnowOverride.set(context, false)

    @Test
    fun `SET_SNOW snows whatever the portal says, and CLEAR_SNOW hands it back`() {
        val on = HomeSnowOverride.on(context)
        assertFalse(on.value)

        DebugSnowReceiver().onReceive(context, Intent(DebugSnowReceiver.ACTION_SET))
        assertTrue(on.value)
        assertTrue("kept for the next start", context.getSharedPreferences("debug_home_snow", 0).getBoolean("on", false))

        DebugSnowReceiver().onReceive(context, Intent(DebugSnowReceiver.ACTION_CLEAR))
        assertFalse(on.value)
        assertFalse(context.getSharedPreferences("debug_home_snow", 0).getBoolean("on", true))
    }

    @Test
    fun `another action changes nothing`() {
        DebugSnowReceiver().onReceive(context, Intent("org.ntust.app.tigerduck.debug.SET_CLOCK"))

        assertFalse(HomeSnowOverride.on(context).value)
    }

    /**
     * The broadcasts as the docs and a script send them, resolved through the merged manifest's
     * intent filters, so a typo in a declared action, or in the receiver's own, fails here.
     */
    @Test
    fun `SET_SNOW and CLEAR_SNOW sent to the app reach the receiver`() {
        val set = "org.ntust.app.tigerduck.debug.SET_SNOW"
        val clear = "org.ntust.app.tigerduck.debug.CLEAR_SNOW"
        assertEquals(set, DebugSnowReceiver.ACTION_SET)
        assertEquals(clear, DebugSnowReceiver.ACTION_CLEAR)

        listOf(set, clear).forEach { action ->
            val found = context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0)
            assertEquals(action, listOf(DebugSnowReceiver::class.java.name), found.map { it.activityInfo.name })
        }
    }

    @Test
    fun `the merged debug manifest declares the receiver behind DUMP`() {
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, DebugSnowReceiver::class.java), 0)
        assertTrue(receiver.exported)
        assertEquals("android.permission.DUMP", receiver.permission)
    }

    /**
     * A debug unit test cannot read the release-merged manifest, so it reads every manifest a release
     * build merges: each source set under `src/` that is not a debug or a test one, found by listing
     * `src/` rather than from a fixed list, so `main`, the flavors' and a `release`, `playRelease` or
     * `fdroidRelease` set added later are all read. None may name the receiver or its actions, and
     * its class is in debug source sets alone, so no release build could declare it.
     */
    @Test
    fun `no manifest or source a release build merges has the receiver`() {
        val sets = File("src").listFiles().orEmpty().filter(File::isDirectory)
        val release = sets.filterNot { it.name.contains("debug", ignoreCase = true) || it.name.startsWith("test") || it.name.startsWith("androidTest") }
        assertTrue("main is read: ${release.map { it.name }}", release.any { it.name == "main" })

        val manifests = release.map { File(it, "AndroidManifest.xml") }.filter(File::exists)
        assertTrue(manifests.isNotEmpty())
        manifests.forEach { manifest ->
            val text = manifest.readText()
            listOf("DebugSnowReceiver", "SET_SNOW", "CLEAR_SNOW").forEach { assertFalse("${manifest.path} names $it", it in text) }
        }
        val sources = release.flatMap { set -> set.walkTopDown().filter { it.name == "DebugSnowReceiver.kt" }.toList() }
        assertEquals("the receiver's class is a debug build's alone", emptyList<File>(), sources)
        assertTrue(File("src/debug/AndroidManifest.xml").readText().contains("DebugSnowReceiver"))
    }
}
