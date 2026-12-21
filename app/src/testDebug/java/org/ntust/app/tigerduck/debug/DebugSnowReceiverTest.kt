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

    @Test
    fun `the merged debug manifest declares the receiver behind DUMP, and no release manifest does`() {
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, DebugSnowReceiver::class.java), 0)
        assertTrue(receiver.exported)
        assertEquals("android.permission.DUMP", receiver.permission)

        listOf("src/main/AndroidManifest.xml", "src/play/AndroidManifest.xml", "src/fdroid/AndroidManifest.xml")
            .map(::File).filter(File::exists)
            .forEach { assertFalse(it.path, it.readText().contains("DebugSnow")) }
    }
}
