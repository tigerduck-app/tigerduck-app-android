package org.ntust.app.tigerduck.ui.screen.home.snow

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The fall follows battery saver from the moment it starts ([watchPowerSave]): its receiver is in
 * place before the state is read, so a switch while it is being registered is not missed, and every
 * switch after is heard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PowerSaveWatchTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val power = shadowOf(app.getSystemService(PowerManager::class.java))

    /** A context on which battery saver switches on as a receiver is being registered, before any broadcast could reach it. */
    private val switchingAsItRegisters = object : ContextWrapper(app) {
        private fun switched() = power.setIsPowerSaveMode(true)

        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? =
            switched().let { super.registerReceiver(receiver, filter) }

        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, flags: Int): Intent? =
            switched().let { super.registerReceiver(receiver, filter, flags) }

        override fun registerReceiver(
            receiver: BroadcastReceiver?, filter: IntentFilter?, permission: String?, scheduler: Handler?,
        ): Intent? = switched().let { super.registerReceiver(receiver, filter, permission, scheduler) }

        override fun registerReceiver(
            receiver: BroadcastReceiver?, filter: IntentFilter?, permission: String?, scheduler: Handler?, flags: Int,
        ): Intent? = switched().let { super.registerReceiver(receiver, filter, permission, scheduler, flags) }
    }

    @Test
    fun `a switch while the receiver is being registered is seen`() {
        power.setIsPowerSaveMode(false)
        val seen = mutableListOf<Boolean>()

        val receiver = watchPowerSave(switchingAsItRegisters) { seen += it }

        assertEquals(true, seen.last())
        app.unregisterReceiver(receiver)
    }

    @Test
    fun `the state at the start, then every switch after, is handed on`() {
        power.setIsPowerSaveMode(false)
        val seen = mutableListOf<Boolean>()
        val receiver = watchPowerSave(app) { seen += it }
        assertEquals(listOf(false), seen)

        power.setIsPowerSaveMode(true)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false, true), seen)

        app.unregisterReceiver(receiver)
        power.setIsPowerSaveMode(false)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("nothing once let go", listOf(false, true), seen)
    }
}
