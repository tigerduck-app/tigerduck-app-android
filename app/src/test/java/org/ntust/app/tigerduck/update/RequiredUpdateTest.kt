package org.ntust.app.tigerduck.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.RequestStopRule

/** When a version must be updated before the app goes on (#611), and what frees it again. */
class RequiredUpdateTest {

    @get:Rule val requests = RequestStopRule()

    private val prefs = JvmContext().getSharedPreferences(AppPreferences.PREFS_FILE, 0)
    private val demo = MutableStateFlow(false)
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stop() = scopes.forEach { it.cancel() }

    /** The app started as a new process would, of [version] and [channel], over what is stored. */
    private fun start(version: String = "4.2.0", channel: String = "play"): RequiredUpdate {
        scopes.forEach { it.cancel() }
        ApiVersionGate.resetForTesting()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also(scopes::add)
        return RequiredUpdate(
            prefs, MinimumVersion(channel, version, OFFICIAL),
            endpoint = { prefs.getString(ENDPOINT, null) ?: OFFICIAL }, demo, scope,
        ).also { it.start() }
    }

    private val blocked get() = RequestStop.isStopped

    @Test
    fun `nothing stored and nothing said leaves the app free`() {
        start()
        assertFalse(blocked)
    }

    @Test
    fun `a minimum above this version blocks at once, one it meets, or none, frees it`() {
        val update = start()
        update.minimumAnswered(OFFICIAL, mapOf("play" to "4.2.1", "fdroid" to "1.0"))
        assertTrue(blocked)
        update.minimumAnswered(OFFICIAL, mapOf("play" to "4.2.0"))
        assertFalse(blocked)
        update.minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        assertTrue(blocked)
        update.minimumAnswered(OFFICIAL, emptyMap())
        assertFalse(blocked)
        start()
        assertFalse("nor does the next start remember the one taken back", blocked)
    }

    @Test
    fun `the last minimum blocks the next start before anything is asked, and an updated build starts free`() {
        start().minimumAnswered(OFFICIAL, mapOf("play" to "4.3.0"))
        RequestStop.set(false)

        start()
        assertTrue("offline, from the start", blocked)
        start("4.2.9-debug")
        assertTrue("a build still below it", blocked)
        start("4.3.0")
        assertFalse("updated", blocked)
        start("4.4.0-debug")
        assertFalse(blocked)
    }

    @Test
    fun `F-Droid goes by its own channel, past its suffix`() {
        start("4.2.0-fdroid", "fdroid").minimumAnswered(OFFICIAL, mapOf("play" to "9.0", "fdroid" to "4.2.0"))
        assertFalse(blocked)
        start("4.2.0-fdroid", "fdroid").minimumAnswered(OFFICIAL, mapOf("fdroid" to "4.2.1"))
        assertTrue(blocked)
        start("4.2.1-fdroid", "fdroid")
        assertFalse(blocked)
    }

    @Test
    fun `a stored minimum that cannot be read is none`() {
        for (version in listOf("", "latest", "99999999999999999999")) {
            prefs.edit().putString(MINIMUM, version).putString(FROM, OFFICIAL).commit()
            start()
            assertFalse(version, blocked)
        }
        prefs.edit().putInt(MINIMUM, 9).putString(FROM, OFFICIAL).commit()
        start()
        assertFalse("another type", blocked)
        prefs.edit().putString(MINIMUM, "9.0").remove(FROM).commit()
        start()
        assertFalse("no telling whose", blocked)
    }

    @Test
    fun `a minimum stored from another backend is not this one's`() {
        prefs.edit().putString(MINIMUM, "9.0").putString(FROM, "https://duck.example.test/v4").commit()
        start()
        assertFalse(blocked)
    }

    @Test
    fun `a self-hosted backend's minimum neither blocks nor takes the official one's place`() {
        start().minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        prefs.edit().putString(ENDPOINT, SELF_HOSTED).commit()
        val update = start()
        assertFalse("the endpoint setting names another backend", blocked)
        update.minimumAnswered(SELF_HOSTED, mapOf("play" to "99.0"))
        assertFalse(blocked)

        prefs.edit().remove(ENDPOINT).commit()
        assertTrue("back at the official one, which still says so", blocked)
    }

    @Test
    fun `a minimum the official backend answered as the setting moved away does not block`() {
        val update = start()
        prefs.edit().putString(ENDPOINT, SELF_HOSTED).commit()
        update.minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        assertFalse(blocked)

        prefs.edit().remove(ENDPOINT).commit()
        assertTrue("nor is it lost: it holds once back", blocked)
    }

    @Test
    fun `a 410 the official backend answered as the setting moved away holds once back`() {
        start()
        prefs.edit().putString(ENDPOINT, SELF_HOSTED).commit()
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        assertFalse(blocked)
        prefs.edit().remove(ENDPOINT).commit()
        assertTrue(blocked)
    }

    @Test
    fun `a 410 of the official backend that names what it retired blocks`() {
        for (code in listOf("app_version_retired", "api_retired")) {
            start()
            ApiVersionGate.note(BackendError(410, code), official = true)
            assertTrue(code, blocked)
            assertFalse("$code has a page of its own, not the notice too", ApiVersionGate.isRetired.value)
        }
    }

    @Test
    fun `a self-hosted backend's 410, and one with no code, keep the notice that can be closed`() {
        start()
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = false)
        assertFalse(blocked)
        assertTrue(ApiVersionGate.isRetired.value)

        start()
        ApiVersionGate.note(BackendError(410, null), official = true)
        assertFalse(blocked)
        assertTrue(ApiVersionGate.isRetired.value)
    }

    @Test
    fun `a minimum this version meets takes back a retired version, never a retired API`() {
        val update = start()
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        update.minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        assertTrue("it says the same", blocked)
        update.minimumAnswered(OFFICIAL, mapOf("play" to "4.2.0"))
        assertFalse(blocked)

        ApiVersionGate.note(BackendError(410, "api_retired"), official = true)
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        update.minimumAnswered(OFFICIAL, emptyMap())
        assertTrue(blocked)
        start()
        assertFalse("a new process asks again", blocked)
    }

    /** VersionReport's rule: the first 410 after an update may judge the build that ran before. */
    @Test
    fun `a retired version held back for a fresh update blocks nothing`() {
        start("4.3.0")
        ApiVersionGate.holdsVersionRetirement = { true }
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        assertFalse(blocked)

        ApiVersionGate.holdsVersionRetirement = { false }
        ApiVersionGate.note(BackendError(410, "app_version_retired"), official = true)
        assertTrue(blocked)
    }

    @Test
    fun `the demo is never blocked, and leaving it blocks if it still holds`() {
        demo.value = true
        start().minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        ApiVersionGate.note(BackendError(410, "api_retired"), official = true)
        assertFalse(blocked)

        demo.value = false
        assertTrue(blocked)
    }

    @Test
    fun `a full reset forgets the minimum, and the settings around it stay their own`() {
        start().minimumAnswered(OFFICIAL, mapOf("play" to "9.0"))
        assertEquals(setOf(MINIMUM, FROM), prefs.all.keys)
        prefs.edit().clear().commit()
        start()
        assertFalse(blocked)
    }

    private companion object {
        const val OFFICIAL = "https://api.example.test/v4"
        const val SELF_HOSTED = "https://duck.example.test/v4"
        const val ENDPOINT = "announcementApiBaseUrlOverride"
        const val MINIMUM = "minimumVersion"
        const val FROM = "minimumVersionFrom"
    }
}
