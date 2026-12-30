package org.ntust.app.tigerduck.push

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/** The department's upload: the major alone, only when it changed, and only while the class table syncs (tigerduck-app#1318). */
class DepartmentUploadTest {

    private val backend = ScriptedBackend(under = "/v4")
    private val signIn = SignInSeries().current
    private lateinit var prefs: AppPreferences
    private lateinit var api: PushApiClient

    @Before
    fun setUp() {
        val context = JvmContext()
        prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
        // Never the real backend, even past the scripted one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-department-upload-test", Context.MODE_PRIVATE))
        tokens.save("access", "refresh", Long.MAX_VALUE)
        api = PushApiClient(backend.client, prefs, AuthTokenManager(tokens, backend.client, prefs, "device-1"))
    }

    private fun uploads() = backend.received(UPLOAD).map { it.body }

    @Test
    fun `it goes up as the major alone, and again only once it changes or the uploads are forgotten`() = runTest {
        // TigerSync is off for good on F-Droid, where no upload goes out at all.
        assumeTrue(prefs.cloudSyncEnabled)
        repeat(2) { api.uploadDepartment("資訊工程系", signIn) }
        assertEquals(listOf("""{"major":"資訊工程系"}"""), uploads())

        repeat(2) { api.uploadDepartment("電機工程系", signIn) }
        assertEquals(2, uploads().size)
        prefs.forgetUploads()
        api.uploadDepartment("電機工程系", signIn)
        assertEquals(3, uploads().size)
    }

    @Test
    fun `nothing goes while the class table does not sync, on F-Droid ever`() = runTest {
        prefs.syncCourses = false
        api.uploadDepartment("資訊工程系", signIn)
        assertEquals(0, uploads().size)
    }

    private companion object {
        const val UPLOAD = "PATCH /departments"
    }
}
