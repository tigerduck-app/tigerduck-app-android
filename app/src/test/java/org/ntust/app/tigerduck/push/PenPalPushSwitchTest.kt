package org.ntust.app.tigerduck.push

import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/** The pen pal notifications' switch, which the backend needs told: it sends none to a device that never said. */
class PenPalPushSwitchTest {

    private val backend = RecordingBackend()
    private val context = JvmContext()
    private val preferences = "/v4/devices/device-1/preferences"
    private val kept get() = context.getSharedPreferences("push_diagnostics", 0)

    private fun switch() = PenPalPushSwitch(context, { "device-1" }, pushApiClientAt("http://127.0.0.1:9/v4", backend.client))

    private val fdroid = BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true)

    @Test
    fun `it is on until turned off, and every registration says so`() {
        assertTrue(switch().state.value.on)

        val registration = DeviceRegisterRequest("device-1").withPushSwitches(kept)

        assertEquals(true, registration.penPalPushEnabled)
        assertEquals(true, registration.bulletinPushEnabled)
    }

    @Test
    fun `turning it off sends pen_pal_push_enabled alone, and leaves the bulletins' switch as it was`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 200, """{"pen_pal_push_enabled":false,"bulletin_push_enabled":true}""")
        val switch = switch()

        switch.set(false, testSignIn())

        val body = JsonParser.parseString(backend.sent.single { it.method == "PATCH" }.body).asJsonObject
        assertEquals("""{"pen_pal_push_enabled":false}""", body.toString())
        assertFalse(switch.state.value.on)
        assertFalse("the next launch reads it", switch().state.value.on)
        val registration = DeviceRegisterRequest("device-1").withPushSwitches(kept)
        assertEquals(false to true, registration.penPalPushEnabled to registration.bulletinPushEnabled)
    }

    @Test
    fun `an answer that does not name the switch keeps it where it was, and says so`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 200, """{"bulletin_push_enabled":false}""")
        val switch = switch()

        assertTrue(runCatching { switch.set(false, testSignIn()) }.exceptionOrNull() is PushApiException)

        assertEquals(DevicePushSwitch.State(on = true, failed = true), switch.state.value)
    }
}
