package org.ntust.app.tigerduck.push

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The notification permission the backend holds for this device (`notification_permission`,
 * backend 4.10.0), as iOS's `NotificationPermissionReport`: sent at each return to the app when it
 * differs from the last one sent, by a registration or by an earlier report, with a session only,
 * one report at a time.
 */
class NotificationPermissionReportTest {

    private val backend = RecordingBackend()
    private val context = JvmContext()
    private val preferences = "/v4/devices/device-1/preferences"

    /** The permission as the system reports it now. */
    private var permission: String? = "allowed"
    private var hasSession = true

    private fun report() = NotificationPermissionReport(
        context, { permission }, { "device-1" }, pushApiClientAt("http://127.0.0.1:9/v4", backend.client), { hasSession },
    )

    private fun patches() = backend.sent.filter { it.method == "PATCH" }.map { JsonParser.parseString(it.body).asJsonObject }

    private fun sentPermissions() = patches().map { it.get("notification_permission").asString }

    @Test
    fun `allowed when the app may post notifications, none before it has asked, denied after`() {
        assertEquals("allowed", notificationPermission(enabled = true, canAsk = false))
        assertNull(notificationPermission(enabled = false, canAsk = true))
        assertEquals("denied", notificationPermission(enabled = false, canAsk = false))
    }

    @Test
    fun `a return with a permission none has sent yet reports it, alone`() = runTest {
        report().sendIfChanged(testSignIn())

        assertEquals(setOf("notification_permission"), patches().single().keySet())
        assertEquals(listOf("allowed"), sentPermissions())
    }

    @Test
    fun `a return with the permission last sent sends nothing`() = runTest {
        val report = report()
        report.sendIfChanged(testSignIn())

        report.sendIfChanged(testSignIn())
        report().sendIfChanged(testSignIn())

        assertEquals("the next launch reads what was sent", listOf("allowed"), sentPermissions())
    }

    @Test
    fun `a change reports the new permission once`() = runTest {
        val report = report()
        report.sendIfChanged(testSignIn())

        permission = "denied"
        report.sendIfChanged(testSignIn())
        report.sendIfChanged(testSignIn())

        assertEquals(listOf("allowed", "denied"), sentPermissions())
    }

    @Test
    fun `before the app has asked there is nothing to report`() = runTest {
        permission = null

        report().sendIfChanged(testSignIn())

        assertTrue(backend.sent.isEmpty())
    }

    /** No session, as signed out or in the demo, which has none: the PATCH would have none to go with. */
    @Test
    fun `without a session nothing is sent`() = runTest {
        hasSession = false

        report().sendIfChanged(testSignIn())

        assertTrue(backend.sent.isEmpty())
    }

    @Test
    fun `a report the backend refused goes again at the next return`() = runTest {
        backend.answer(preferences, 503, """{"error":"unavailable"}""")
        val report = report()

        report.sendIfChanged(testSignIn())
        report.sendIfChanged(testSignIn())

        assertEquals(listOf("allowed", "allowed"), sentPermissions())
    }

    /** A registration that landed carried the permission: the backend holds it, and a return sends it no more. */
    @Test
    fun `a landed registration counts as sent`() = runTest {
        val report = report()

        report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), testSignIn()) { _, _ -> }
        report.sendIfChanged(testSignIn())

        assertTrue(patches().isEmpty())
    }

    /** One sent before the app asked carried none, which leaves the first permission known to the next return. */
    @Test
    fun `a landed registration with no permission leaves it to the next return`() = runTest {
        val report = report()

        report.registering(DeviceRegisterRequest("device-1"), testSignIn()) { _, _ -> }
        report.sendIfChanged(testSignIn())

        assertEquals(listOf("allowed"), sentPermissions())
    }

    @Test
    fun `a registration that did not land counts as nothing sent`() = runTest {
        val report = report()

        runCatching { report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), testSignIn()) { _, _ -> error("refused") } }
        report.sendIfChanged(testSignIn())

        assertEquals(listOf("allowed"), sentPermissions())
    }

    /** What a sign-in that has ended sent is the departed account's row, not the one a return reports to. */
    @Test
    fun `what went under a sign-in that has ended is not kept`() = runTest {
        val report = report()
        val ended = SignInSeries().end()

        report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), ended) { _, _ -> }
        report.sendIfChanged(testSignIn())

        assertEquals(listOf("allowed"), sentPermissions())
    }

    /** Two returns close together: the second waits for the first, and finds the permission sent. */
    @Test
    fun `two returns at once send one report`() = runTest {
        val held = backend.holdNext()
        val report = report()

        val first = async(Dispatchers.Default) { report.sendIfChanged(testSignIn()) }
        held.out.await()
        val second = async(Dispatchers.Default) { report.sendIfChanged(testSignIn()) }
        held.release()
        first.await()
        second.await()

        assertEquals(listOf("allowed"), sentPermissions())
    }
}
