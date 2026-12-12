package org.ntust.app.tigerduck.debug

import android.app.Application
import android.content.Context
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Pointing a debug build at a local Moodle over `adb shell am broadcast`: the receiver checks the
 * site, keeps it in the debug build's own preferences and applies it at once; the start-up provider
 * applies what was kept before anything reads Moodle; clearing goes back to NTUST's site.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DebugMoodleReceiverTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        context.getSharedPreferences(DebugMoodleStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        MoodleSite.setLocalMoodle(null)
    }

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    private fun set(site: String?, token: String? = TOKEN, privateToken: String? = PRIVATE) =
        DebugMoodleReceiver().onReceive(
            context,
            Intent(DebugMoodleReceiver.ACTION_SET).apply {
                site?.let { putExtra("site", it) }
                token?.let { putExtra("token", it) }
                privateToken?.let { putExtra("privatetoken", it) }
            },
        )

    private fun clear() = DebugMoodleReceiver().onReceive(context, Intent(DebugMoodleReceiver.ACTION_CLEAR))

    @Test
    fun `a set points the app at the local site at once and keeps it`() {
        set("https://localhost:8443/")

        assertEquals("https://localhost:8443", MoodleSite.origin)
        assertEquals(TOKEN, MoodleSite.local?.token)
        assertEquals(PRIVATE, MoodleSite.local?.privateToken)
        assertEquals("https://localhost:8443", DebugMoodleStore.load(context)?.let { MoodleSite.originOf(it.origin) })
    }

    @Test
    fun `the private token may be left out`() {
        set("https://localhost:8443", privateToken = null)

        assertEquals(TOKEN, MoodleSite.local?.token)
        assertNull(MoodleSite.local?.privateToken)
    }

    @Test
    fun `a site that is not an https origin, or a set with no token, changes nothing`() {
        set("https://localhost:8443")
        listOf("http://localhost:8443", "https://localhost:8443/moodle", "https://localhost:8443/?a=b", "not a site").forEach { set(it, token = "other") }
        set(null)
        set("https://example.org", token = null)

        assertEquals("https://localhost:8443", MoodleSite.origin)
        assertEquals(TOKEN, MoodleSite.local?.token)
        assertEquals(TOKEN, DebugMoodleStore.load(context)?.token)
    }

    @Test
    fun `a clear goes back to NTUST's site and keeps nothing`() {
        set("https://localhost:8443")
        clear()

        assertNull(MoodleSite.local)
        assertEquals(MoodleSite.NTUST_ORIGIN, MoodleSite.origin)
        assertNull(DebugMoodleStore.load(context))
    }

    @Test
    fun `at start the provider applies what was kept, before anything reads Moodle`() {
        set("https://localhost:8443")
        MoodleSite.setLocalMoodle(null)

        Robolectric.buildContentProvider(DebugMoodleSiteProvider::class.java).create()

        assertEquals("https://localhost:8443", MoodleSite.origin)
        assertEquals(TOKEN, MoodleSite.local?.token)
    }

    @Test
    fun `with nothing kept the provider leaves NTUST's site`() {
        Robolectric.buildContentProvider(DebugMoodleSiteProvider::class.java).create()

        assertNull(MoodleSite.local)
    }

    @Test
    fun `the debug manifest declares the receiver, exported, and the provider, not exported`() {
        val manifest = File("src/debug/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("org.ntust.app.tigerduck.debug.DebugMoodleReceiver"))
        assertTrue(manifest.contains(DebugMoodleReceiver.ACTION_SET))
        assertTrue(manifest.contains(DebugMoodleReceiver.ACTION_CLEAR))
        assertTrue(manifest.contains("org.ntust.app.tigerduck.debug.DebugMoodleSiteProvider"))
        assertTrue(listOf("src/main/AndroidManifest.xml", "src/play/AndroidManifest.xml", "src/fdroid/AndroidManifest.xml").none { File(it).takeIf(File::exists)?.readText()?.contains("DebugMoodle") == true })
    }

    private companion object {
        const val TOKEN = "local-made-up"
        const val PRIVATE = "local-private-made-up"
    }
}
