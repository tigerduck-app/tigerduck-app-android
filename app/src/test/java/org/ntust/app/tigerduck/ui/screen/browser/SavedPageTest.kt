package org.ntust.app.tigerduck.ui.screen.browser

import android.app.Application
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The page a recreated browser puts back, kept whole until the browser has started it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SavedPageTest {

    private fun webState() = Bundle().apply { putString("url", "https://moodle2.ntust.edu.tw/my/") }

    @Test
    fun `a saved page reads back as it was written`() {
        val out = Bundle()
        SavedPage(webState(), session = 3, signInTarget = "https://moodle2.ntust.edu.tw/user/edit.php").writeTo(out)

        val read = SavedPage.readFrom(out)!!
        assertEquals(3, read.session)
        assertEquals("https://moodle2.ntust.edu.tw/my/", read.webState.getString("url"))
        assertEquals("https://moodle2.ntust.edu.tw/user/edit.php", read.signInTarget)
    }

    @Test
    fun `a page saved again before it was started is written again whole`() {
        // Recreated, then stopped before its first frame: the page being put back is saved once more.
        val pending = SavedPage.readFrom(Bundle().also { SavedPage(webState(), session = 5, signInTarget = null).writeTo(it) })!!
        val out = Bundle()
        pending.writeTo(out)

        assertEquals(5, SavedPage.readFrom(out)!!.session)
    }

    /** Course selection's server session ends with the app, though its sign-in cookie stays: put back, the page is blank (#1038). */
    @Test
    fun `course selection's page is put back in the same run of the app alone, and another site's in any`() {
        fun saved(url: String, process: String?) = Bundle().also {
            SavedPage(webState(), session = 3, signInTarget = null, url = url).writeTo(it)
            if (process != null) it.putString("process", process)
        }.let { SavedPage.readFrom(it)!! }
        val selection = "https://courseselection.ntust.edu.tw/ChooseList/D01/D01"
        val moodle = "https://moodle2.ntust.edu.tw/my/"

        assertTrue(saved(selection, process = null).returnsTo(3))
        assertFalse(saved(selection, process = "an earlier run").returnsTo(3))
        assertTrue(saved(moodle, process = "an earlier run").returnsTo(3))
        assertFalse("a sign-out came between", saved(moodle, process = null).returnsTo(4))
    }

    @Test
    fun `nothing is read from a state without a page`() {
        assertNull(SavedPage.readFrom(null))
        assertNull(SavedPage.readFrom(Bundle()))
        assertNull(SavedPage.readFrom(Bundle().apply { putInt("session", 2) }))
    }
}
