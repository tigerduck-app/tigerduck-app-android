package org.ntust.app.tigerduck.push

import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The notification permission the backend holds for this device (`notification_permission`,
 * backend 4.10.0), as iOS's `NotificationPermissionReport`: sent at each return to the app when it
 * differs from the last one sent, by a registration or by an earlier report, with a session only,
 * one report at a time.
 */
class NotificationPermissionReportTest {

    private val backend = RecordingBackend()
    private val preferences = "/v4/devices/device-1/preferences"

    /** The permission as the system reports it now. */
    private var permission: String? = "allowed"
    private var hasSession = true
    private var consented = true

    private fun report() = NotificationPermissionReport(
        { permission }, { "device-1" }, pushApiClientAt("http://127.0.0.1:9/v4", backend.client), { hasSession }, { consented },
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
        val signIn = testSignIn()
        report.sendIfChanged(signIn)

        report.sendIfChanged(signIn)

        assertEquals(listOf("allowed"), sentPermissions())
    }

    /**
     * What was sent is the row of the sign-in it went under: a sign-out deletes that row, and the
     * next sign-in's gets the permission at its first return, on F-Droid too, where no registration
     * with a token follows the sign-in. A new process reports once as well.
     */
    @Test
    fun `the next sign-in, or the next launch, reports again`() = runTest {
        val series = SignInSeries()
        val report = report()
        report.sendIfChanged(series.current)

        series.end()
        series.open()
        report.sendIfChanged(series.current)
        report().sendIfChanged(series.current)

        assertEquals(listOf("allowed", "allowed", "allowed"), sentPermissions())
    }

    /**
     * A registration made while a report is on the wire goes once it is answered, and carries the
     * permission as it stands then: one built before the permission changed would otherwise put the
     * stale one on the backend after the report, and keep it over the report's.
     */
    @Test
    fun `a registration waits for a report on the wire, and carries the permission as it stands then`() = runTest {
        val held = backend.holdNext()
        val report = report()
        val signIn = testSignIn()
        // Held open past the report's end until the registration went: its answer lets the registration
        // go, which a busy machine can run before the report's own caller has gone on.
        val registrationWent = CompletableDeferred<Unit>()
        val reporting = async(Dispatchers.Default) {
            report.sendIfChanged(signIn)
            registrationWent.await()
        }
        held.out.await()

        var sentWhileOut: Boolean? = null
        var registered: String? = null
        val registering = async(Dispatchers.Default) {
            // Built before the student allowed notifications.
            report.registering(DeviceRegisterRequest("device-1", notificationPermission = "denied"), signIn) { request, _ ->
                // The backend keeps the report once it is let go, so none kept is one still out.
                sentWhileOut = patches().isEmpty()
                registered = request.notificationPermission
            }
        }
        // Time for the registration to go, were it not waiting for the report.
        withContext(Dispatchers.Default) { delay(300) }
        held.release()
        registering.await()
        registrationWent.complete(Unit)
        reporting.await()
        report.sendIfChanged(signIn)

        assertEquals(false, sentWhileOut)
        assertEquals("allowed", registered)
        assertEquals(listOf("allowed"), sentPermissions())
    }

    /** What a registration sends and keeps is the permission when it goes, not when it was built. */
    @Test
    fun `a registration carries the permission as it stands when it goes`() = runTest {
        val report = report()
        val signIn = testSignIn()
        var registered: String? = "unsent"

        report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), signIn) { request, _ ->
            registered = request.notificationPermission
        }
        permission = "denied"
        report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), signIn) { request, _ ->
            registered = request.notificationPermission
        }
        report.sendIfChanged(signIn)

        assertEquals("denied", registered)
        assertTrue("the registration's permission counts as sent", patches().isEmpty())
    }

    /** Nothing identifying leaves the device before onboarding's consent, as the version report holds too. */
    @Test
    fun `before onboarding's consent nothing is reported`() = runTest {
        consented = false

        report().sendIfChanged(testSignIn())

        assertTrue(backend.sent.isEmpty())
    }

    @Test
    fun `a change reports the new permission once`() = runTest {
        val report = report()
        val signIn = testSignIn()
        report.sendIfChanged(signIn)

        permission = "denied"
        report.sendIfChanged(signIn)
        report.sendIfChanged(signIn)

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
        val signIn = testSignIn()

        report.sendIfChanged(signIn)
        report.sendIfChanged(signIn)

        assertEquals(listOf("allowed", "allowed"), sentPermissions())
    }

    /** A registration that landed carried the permission: the backend holds it, and a return sends it no more. */
    @Test
    fun `a landed registration counts as sent`() = runTest {
        val report = report()
        val signIn = testSignIn()

        report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), signIn) { _, _ -> }
        report.sendIfChanged(signIn)

        assertTrue(patches().isEmpty())
    }

    /** One sent before the app asked carried none, which leaves the first permission known to the next return. */
    @Test
    fun `a landed registration with no permission leaves it to the next return`() = runTest {
        val report = report()
        val signIn = testSignIn()
        permission = null

        report.registering(DeviceRegisterRequest("device-1"), signIn) { _, _ -> }
        permission = "allowed"
        report.sendIfChanged(signIn)

        assertEquals(listOf("allowed"), sentPermissions())
    }

    @Test
    fun `a registration that did not land counts as nothing sent`() = runTest {
        val report = report()
        val signIn = testSignIn()

        val _ = runCatching { report.registering(DeviceRegisterRequest("device-1", notificationPermission = "allowed"), signIn) { _, _ -> error("refused") } }
        report.sendIfChanged(signIn)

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
        val signIn = testSignIn()

        val first = async(Dispatchers.Default) { report.sendIfChanged(signIn) }
        held.out.await()
        val second = async(Dispatchers.Default) { report.sendIfChanged(signIn) }
        held.release()
        first.await()
        second.await()

        assertEquals(listOf("allowed"), sentPermissions())
    }
}
