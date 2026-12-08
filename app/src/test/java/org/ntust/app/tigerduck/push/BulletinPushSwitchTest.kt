package org.ntust.app.tigerduck.push

import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The device's bulletin push switch (`bulletin_push_enabled`), as iOS's `sendBulletinPushEnabled`
 * (`Backend/Push/PushDeviceRequests+Preferences.swift`): on by default, turned by the preferences
 * PATCH, and kept only once the backend's answer names the new value.
 */
class BulletinPushSwitchTest {

    private val v4 = "http://127.0.0.1:9/v4"
    private val backend = RecordingBackend()
    private val context = JvmContext()
    private val preferences = "/v4/devices/device-1/preferences"

    private fun switch() = BulletinPushSwitch(context, { "device-1" }, pushApiClientAt(v4, backend.client))

    private val fdroid = BuildConfig.FLAVOR.equals("fdroid", ignoreCase = true)

    private fun sentBodies() = backend.sent.filter { it.method == "PATCH" }.map { JsonParser.parseString(it.body).asJsonObject }

    @Test
    fun `the switch is on until it is turned off`() {
        assertTrue(switch().enabled.value)
    }

    @Test
    fun `turning it off sends bulletin_push_enabled alone, and keeps it once the answer names it`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 200, """{"device_id":"device-1","bulletin_push_enabled":false}""")
        val switch = switch()

        switch.set(false, testSignIn())

        val body = sentBodies().single()
        assertEquals(setOf("bulletin_push_enabled"), body.keySet())
        assertFalse(body.get("bulletin_push_enabled").asBoolean)
        assertFalse(switch.enabled.value)
        assertFalse("the next launch reads it", switch().enabled.value)
    }

    @Test
    fun `an answer that leaves the field out keeps the switch where it was`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 200, """{"device_id":"device-1"}""")
        val switch = switch()

        val thrown = runCatching { switch.set(false, testSignIn()) }.exceptionOrNull()

        assertTrue("got $thrown", thrown is PushApiException)
        assertTrue(switch.enabled.value)
        assertTrue(switch().enabled.value)
    }

    @Test
    fun `a refused change keeps the switch where it was`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 503, """{"error":"unavailable"}""")
        val switch = switch()

        val thrown = runCatching { switch.set(false, testSignIn()) }.exceptionOrNull()

        assertTrue("got $thrown", thrown is PushApiException)
        assertTrue(switch.enabled.value)
    }

    @Test
    fun `turning it back on sends true and keeps it once answered`() = runTest {
        assumeFalse(fdroid)
        backend.answer(preferences, 200, """{"bulletin_push_enabled":false}""")
        backend.answer(preferences, 200, """{"bulletin_push_enabled":true}""")
        val switch = switch()

        switch.set(false, testSignIn())
        switch.set(true, testSignIn())

        assertEquals(listOf(false, true), sentBodies().map { it.get("bulletin_push_enabled").asBoolean })
        assertTrue(switch.enabled.value)
    }

    /** The registration reads the switch from the file the switch keeps it in ([bulletinPushEnabled]). */
    @Test
    fun `a registration reads what the switch kept`() = runTest {
        assumeFalse(fdroid)
        val stored = context.getSharedPreferences("push_diagnostics", 0)
        assertTrue(stored.bulletinPushEnabled())
        backend.answer(preferences, 200, """{"bulletin_push_enabled":false}""")

        switch().set(false, testSignIn())

        assertFalse(stored.bulletinPushEnabled())
    }

    /** F-Droid has no push: the client refuses the change before it leaves the device. */
    @Test
    fun `fdroid sends nothing and keeps the switch`() = runTest {
        assumeTrue(fdroid)
        val switch = switch()

        val thrown = runCatching { switch.set(false, testSignIn()) }.exceptionOrNull()

        assertTrue("got $thrown", thrown is PushApiException)
        assertTrue(backend.sent.isEmpty())
        assertTrue(switch.enabled.value)
    }
}
