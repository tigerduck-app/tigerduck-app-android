package org.ntust.app.tigerduck.debug

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.ui.screen.debug.MoodleSiteChange
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Pointing a debug build at a local Moodle over `adb shell am broadcast`: the receiver checks the
 * site and keeps it, signing the school account out on a move, and the process then stops; nothing
 * changes in the running process. The start-up provider applies what was kept before anything reads
 * Moodle. The merged manifest declares both, the receiver behind DUMP, which only the shell holds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DebugMoodleReceiverTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val steps = mutableListOf<String>()

    private val change = MoodleSiteChange(
        applied = { MoodleSite.local },
        store = { LocalMoodleStore.save(context, it) },
        holdsSchoolAccount = { true },
        signOutLosses = { emptySet() },
        signOutSchool = { steps += "sign out" },
        awaitWipe = {},
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    @Before
    fun setUp() {
        context.getSharedPreferences(LocalMoodleStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        MoodleSite.setLocalMoodle(null)
    }

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    private fun set(site: String?, token: String? = TOKEN, privateToken: String? = PRIVATE): Boolean =
        DebugMoodleReceiver.handle(
            Intent(DebugMoodleReceiver.ACTION_SET).apply {
                site?.let { putExtra("site", it) }
                token?.let { putExtra("token", it) }
                privateToken?.let { putExtra("privatetoken", it) }
            },
            change,
        )

    private fun clear() = DebugMoodleReceiver.handle(Intent(DebugMoodleReceiver.ACTION_CLEAR), change)

    @Test
    fun `a set keeps the local site for the next start, and changes nothing now`() {
        assertTrue("the process stops", set("https://localhost:8443/"))

        assertNull(MoodleSite.local)
        val kept = LocalMoodleStore.load(context)!!
        assertEquals("https://localhost:8443", MoodleSite.originOf(kept.origin))
        assertEquals(TOKEN, kept.token)
        assertEquals(PRIVATE, kept.privateToken)
        assertEquals(listOf("sign out"), steps)
    }

    @Test
    fun `the private token may be left out`() {
        set("https://localhost:8443", privateToken = null)

        assertNull(LocalMoodleStore.load(context)?.privateToken)
    }

    @Test
    fun `a site that is not an https origin, or a set with no token, keeps nothing and stops nothing`() {
        listOf("http://localhost:8443", "https://localhost:8443/moodle", "https://localhost:8443/?a=b", "not a site").forEach {
            assertFalse(it, set(it))
        }
        assertFalse(set(null))
        assertFalse(set("https://example.org", token = null))

        assertNull(LocalMoodleStore.load(context))
        assertEquals(emptyList<String>(), steps)
    }

    @Test
    fun `a certificate pin from an older script is ignored, the site kept`() {
        val intent = Intent(DebugMoodleReceiver.ACTION_SET).putExtra("site", "https://192.168.1.20:8443")
            .putExtra("token", TOKEN).putExtra("privatetoken", PRIVATE).putExtra("certsha256", "ab".repeat(32))

        assertTrue(DebugMoodleReceiver.handle(intent, change))
        assertEquals("https://192.168.1.20:8443", LocalMoodleStore.load(context)?.let { MoodleSite.originOf(it.origin) })
    }

    @Test
    fun `NTUST's or TigerDuck's site is never kept`() {
        assertFalse(set("https://moodle2.ntust.edu.tw"))
        assertFalse(set("https://api.tigerduck.app"))

        assertNull(LocalMoodleStore.load(context))
        assertEquals(emptyList<String>(), steps)
    }

    @Test
    fun `a clear keeps nothing, signing a local site's account out`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://localhost:8443", TOKEN, PRIVATE))
        LocalMoodleStore.save(context, MoodleSite.local)

        assertTrue(clear())

        assertNull(LocalMoodleStore.load(context))
        assertEquals(listOf("sign out"), steps)
    }

    @Test
    fun `at start the provider applies what was kept, before anything reads Moodle`() {
        set("https://localhost:8443")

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
    fun `the merged debug manifest declares the receiver behind DUMP and the provider first in line`() {
        val packages = context.packageManager
        val receiver = packages.getReceiverInfo(ComponentName(context, DebugMoodleReceiver::class.java), 0)
        val provider = packages.getProviderInfo(ComponentName(context, DebugMoodleSiteProvider::class.java), 0)

        assertTrue(receiver.exported)
        assertEquals("android.permission.DUMP", receiver.permission)
        assertFalse(provider.exported)
        assertEquals(1000, provider.initOrder)
    }

    /**
     * The release manifests can't be read from a debug unit test, so their sources are: only
     * `src/debug` declares either; `src/main`, `src/play` and `src/fdroid` name neither.
     */
    @Test
    fun `no release source manifest declares either`() {
        val release = listOf("src/main/AndroidManifest.xml", "src/play/AndroidManifest.xml", "src/fdroid/AndroidManifest.xml")
            .map(::File).filter(File::exists)

        assertTrue(release.isNotEmpty())
        release.forEach { assertFalse(it.path, it.readText().contains("DebugMoodle")) }
        assertTrue(File("src/debug/AndroidManifest.xml").readText().contains("DebugMoodleSiteProvider"))
    }

    private companion object {
        const val TOKEN = "local-made-up"
        const val PRIVATE = "local-private-made-up"
    }
}
