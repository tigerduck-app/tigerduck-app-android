package org.ntust.app.tigerduck.ui.screen.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix.Preference
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries

/**
 * The Moodle notification preferences page's state, as iOS's MoodleNotificationSettingsTests: one
 * read or write at a time, a switch put back when its write fails, and what the server holds shown
 * after each write. Moodle is a stand-in here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoodleNotificationSettingsTest {

    private class Site(
        matrix: MoodleNotificationMatrix,
        private val gate: CompletableDeferred<Unit>? = null,
        private val failure: Failure? = null,
        private val afterWrite: MoodleNotificationMatrix? = null,
    ) : MoodleNotificationApi {
        sealed interface Failure {
            val error: Throwable
        }

        class BeforeStoring(override val error: Throwable) : Failure
        class AfterStoring(override val error: Throwable) : Failure

        var held = matrix
        val saves = mutableListOf<Preference>()
        var loads = 0
        var readFailure: Throwable? = null

        override suspend fun load(): MoodleNotificationMatrix {
            loads++
            readFailure?.let { throw it }
            return held
        }

        override suspend fun save(preference: Preference, signIn: SignIn) {
            saves += preference
            gate?.await()
            if (failure is BeforeStoring) throw failure.error
            held = afterWrite ?: held.replacing(preference)
            if (failure is AfterStoring) throw failure.error
        }
    }

    private val processors = listOf("popup", "email", "airnotifier")

    private fun preference(key: String, enabled: Set<String>, locked: Set<String> = emptySet()) =
        Preference("message_provider_$key", key, processors, enabled, locked)

    private fun matrix(preferences: List<Preference>, disablesAll: Boolean = false) = MoodleNotificationMatrix(
        methods = listOf(MoodleNotificationMatrix.Method("popup", "Web"), MoodleNotificationMatrix.Method("email", "Email")),
        components = listOf(MoodleNotificationMatrix.Component("Assignment", preferences)),
        disablesAll = disablesAll,
    )

    private val forum = preference("mod_forum_posts", enabled = setOf("popup"))
    private val digest = preference("mod_forum_digests", enabled = emptySet())

    private suspend fun TestScope.loaded(site: Site, signIn: SignIn = SignInSeries().current): MoodleNotificationSettings {
        val settings = MoodleNotificationSettings(signIn, site, backgroundScope)
        settings.load()
        return settings
    }

    private fun MoodleNotificationSettings.shown(key: String): Preference = checkNotNull(page.value.matrix?.preference(key))

    private fun MoodleNotificationSettings.isOn(key: String) = page.value.isOn(shown(key))

    @Test
    fun `a switch moves at once and every switch stays off until the write and its reload end`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val site = Site(matrix(listOf(forum, digest)), gate = gate)
        val settings = loaded(site)
        settings.choose("email")

        val write = settings.set(true, forum.key)
        assertNotNull(write)

        assertTrue(settings.isOn(forum.key))
        assertFalse(settings.page.value.canChange(digest))
        assertNull(settings.set(true, digest.key))
        runCurrent()
        gate.complete(Unit)
        write!!.join()

        assertEquals(listOf(forum.setting("email", on = true)), site.saves)
        assertTrue(settings.page.value.canChange(digest))
    }

    @Test
    fun `after a write the page shows what the server holds`() = runTest {
        val serverSide = matrix(listOf(forum.setting("email", on = true), digest.setting("popup", on = true)))
        val site = Site(matrix(listOf(forum, digest)), afterWrite = serverSide)
        val settings = loaded(site)

        settings.set(false, forum.key)!!.join()

        assertEquals(2, site.loads)
        assertEquals(serverSide, settings.page.value.matrix)
    }

    @Test
    fun `a failed write puts the switch back and says why`() = runTest {
        val failure = MoodleWebserviceError.MalformedResponse("nopermission")
        val settings = loaded(Site(matrix(listOf(forum)), failure = Site.BeforeStoring(failure)))

        settings.set(false, forum.key)!!.join()

        assertTrue(settings.isOn(forum.key))
        assertEquals(failure, settings.page.value.saveFailure)
        assertTrue(settings.page.value.canChange(forum))
        settings.dismissSaveFailure()
        assertNull(settings.page.value.saveFailure)
    }

    @Test
    fun `a write that fails after Moodle stored it shows what Moodle holds`() = runTest {
        val failure = MoodleWebserviceError.TransientNetwork("timed out")
        val site = Site(matrix(listOf(forum)), failure = Site.AfterStoring(failure))
        val settings = loaded(site)

        settings.set(false, forum.key)!!.join()

        assertEquals(2, site.loads)
        assertFalse(settings.isOn(forum.key))
        assertEquals(failure, settings.page.value.saveFailure)
    }

    @Test
    fun `after a write that timed out once stored and a failed read, nothing can change until a read shows Moodle`() = runTest {
        val offline = MoodleWebserviceError.TransientNetwork("offline")
        val site = Site(matrix(listOf(forum, digest)), failure = Site.AfterStoring(MoodleWebserviceError.TransientNetwork("timed out")))
        val settings = loaded(site)
        settings.choose("email")
        site.readFailure = offline

        settings.set(true, forum.key)!!.join()

        assertNull(settings.page.value.matrix)
        assertEquals(offline, settings.page.value.loadFailure)
        assertNull(settings.set(true, digest.key))
        assertEquals(1, site.saves.size)
        site.readFailure = null
        settings.load()
        assertTrue(settings.isOn(forum.key))
        assertTrue(settings.page.value.canChange(digest))
    }

    @Test
    fun `a load while a write runs sends no read of its own, and the write's read shows the server`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val site = Site(matrix(listOf(forum)), gate = gate)
        val settings = loaded(site)
        val write = settings.set(false, forum.key)!!
        runCurrent()

        settings.load()

        assertEquals(1, site.loads)
        gate.complete(Unit)
        write.join()
        assertEquals(2, site.loads)
        assertFalse(settings.isOn(forum.key))
    }

    @Test
    fun `a load after its sign-in ended sends no read and tells the page its sign-in ended`() = runTest {
        val site = Site(matrix(listOf(forum)))
        val settings = loaded(site, signIn = SignInSeries().also { it.end() }.current)

        assertEquals(0, site.loads)
        assertTrue(settings.page.value.signInEnded)
        assertNull(settings.page.value.loadFailure)
    }

    @Test
    fun `a load failure keeps the error for the page and shows no list`() = runTest {
        val site = Site(matrix(listOf(forum))).apply { readFailure = MoodleWebserviceError.TransientNetwork("offline") }
        val settings = loaded(site)

        assertNull(settings.page.value.matrix)
        assertEquals(MoodleWebserviceError.TransientNetwork("offline"), settings.page.value.loadFailure)
    }

    @Test
    fun `a locked switch and every switch under Disable notifications cannot change`() = runTest {
        val locked = preference("moodle_reportbuilderschedule", enabled = setOf("email"), locked = setOf("email"))
        val settings = loaded(Site(matrix(listOf(forum, locked))))
        val disabled = loaded(Site(matrix(listOf(forum), disablesAll = true)))

        assertTrue(settings.page.value.canChange(locked))
        settings.choose("email")
        assertFalse(settings.page.value.canChange(locked))
        assertNull(settings.set(false, locked.key))
        assertFalse(disabled.page.value.canChange(forum))
        assertNull(disabled.set(true, forum.key))
    }

    @Test
    fun `a row that does not list the method shown cannot change, as Moodle's own page draws no switch for it`() = runTest {
        val webOnly = Preference("message_provider_mod_forum_digests", "digests", listOf("popup"), setOf("popup"), emptySet())
        val none = Preference("message_provider_moodle_insights", "insights", emptyList(), emptySet(), emptySet())
        val site = Site(matrix(listOf(forum, webOnly, none)))
        val settings = loaded(site)

        assertTrue(settings.page.value.canChange(webOnly))
        assertFalse(settings.page.value.canChange(none))
        assertNull(settings.set(true, none.key))
        settings.choose("email")
        assertFalse(settings.page.value.canChange(webOnly))
        assertNull(settings.set(true, webOnly.key))
        assertTrue(settings.page.value.canChange(forum))
        assertTrue(site.saves.isEmpty())
    }

    @Test
    fun `a method the matrix no longer has reads as its first`() = runTest {
        val settings = loaded(Site(matrix(listOf(forum))))

        assertEquals("popup", settings.page.value.method)
        settings.choose("sms")
        assertEquals("popup", settings.page.value.method)
        settings.choose("email")
        assertEquals("email", settings.page.value.method)
    }

    @Test
    fun `a write stopped because its sign-in ended puts the switch back and says nothing`() = runTest {
        val site = Site(matrix(listOf(forum)), failure = Site.BeforeStoring(CancellationException("the sign-in ended")))
        val settings = loaded(site)

        settings.set(false, forum.key)!!.join()

        assertTrue(settings.isOn(forum.key))
        assertNull(settings.page.value.saveFailure)
        assertEquals(1, site.loads)
        assertFalse(settings.page.value.isBusy)
    }

    @Test
    fun `nothing read for an ended sign-in is shown`() = runTest {
        val series = SignInSeries()
        val gate = CompletableDeferred<Unit>()
        val site = object : MoodleNotificationApi {
            override suspend fun load(): MoodleNotificationMatrix {
                gate.await()
                return matrix(listOf(forum))
            }

            override suspend fun save(preference: Preference, signIn: SignIn) = Unit
        }
        val settings = MoodleNotificationSettings(series.current, site, backgroundScope)
        val load = backgroundScope.async { settings.load() }
        runCurrent()

        series.end()
        gate.complete(Unit)
        load.await()

        assertNull(settings.page.value.matrix)
    }
}
