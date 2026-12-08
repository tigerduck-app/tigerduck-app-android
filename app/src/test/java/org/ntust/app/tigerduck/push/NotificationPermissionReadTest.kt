package org.ntust.app.tigerduck.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The notification permission as the app reads it from the system for the backend (#851): allowed
 * while the app may post notifications, none until it has asked on Android 13 and later, denied
 * after a refusal or with the app's notifications switched off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NotificationPermissionReadTest {

    private val context: Application = RuntimeEnvironment.getApplication()

    // Nothing here is sent: the report is only read.
    private fun report(): NotificationPermissionReport {
        val prefs = AppPreferences(context)
        val client = OkHttpClient()
        val auth = AuthTokenManager(V3TokenStore(context.getSharedPreferences("v3-tokens-read", Context.MODE_PRIVATE)), client, prefs, "device-1")
        val identity = PushIdentity(prefs, context, CredentialManager(context.getSharedPreferences("credentials-read", Context.MODE_PRIVATE)))
        return NotificationPermissionReport(context, SystemPermissions(context), identity, PushApiClient(client, prefs, auth), auth, prefs)
    }

    private fun appNotificationsOff() = shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

    @Test
    fun `before the app has asked there is none`() {
        assertNull(report().current())
    }

    @Test
    fun `allowed once granted`() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertEquals("allowed", report().current())
    }

    @Test
    fun `denied once the app's prompt was turned down`() {
        SystemPermissions(context).recordDeclined(AppPermission.NOTIFICATIONS)

        assertEquals("denied", report().current())
    }

    @Test
    fun `denied with the app's notifications switched off, the permission granted`() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        appNotificationsOff()

        assertEquals("denied", report().current())
    }

    /** Below Android 13 there is no permission to ask for: the app's switch alone decides. */
    @Config(sdk = [30])
    @Test
    fun `below Android 13 the app's switch alone decides`() {
        assertEquals("allowed", report().current())
        appNotificationsOff()
        assertEquals("denied", report().current())
    }
}
