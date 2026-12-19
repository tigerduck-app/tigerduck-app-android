package org.ntust.app.tigerduck.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Share class table: the pairing code where the build pairs, else the share code while it has a term to carry (plan Q2). */
class ClassTableShareActionTest {

    private val pair: () -> Unit = {}
    private val export: () -> Unit = {}

    @Test
    fun `a build that pairs shares the pairing code, with or without terms`() {
        assertSame(pair, ClassTableSheets.shareAction(pairs = true, exportable = false, pair, export))
        assertSame(pair, ClassTableSheets.shareAction(pairs = true, exportable = true, pair, export))
    }

    @Test
    fun `the scanner's QR button closes the scanner, then shares, as iOS opens the code once the scanner is gone`() {
        val calls = mutableListOf<String>()

        ClassTableSheets.fromScanner(share = { calls += "share" }) { calls += "close" }!!.invoke()

        assertEquals(listOf("close", "share"), calls)
        assertNull(ClassTableSheets.fromScanner(share = null) { calls += "close" })
    }

    @Test
    fun `outside the page's menu, Share is offered signed in, with a student ID a share can name`() {
        assertSame(pair, ClassTableSheets.ownShare(pair, signedIn = true, studentId = "B11300000"))
        // As the class table tab's menu hides it, and the scanner's QR button, as iOS without a student ID.
        assertNull(ClassTableSheets.ownShare(pair, signedIn = false, studentId = "B11300000"))
        assertNull(ClassTableSheets.ownShare(pair, signedIn = true, studentId = null))
        assertNull(ClassTableSheets.ownShare(pair, signedIn = true, studentId = "B113-0000"))
        assertNull(ClassTableSheets.ownShare(null, signedIn = true, studentId = "B11300000"))
    }

    @Test
    fun `a build that cannot pair shares the share code, and nothing while it has no term to carry`() {
        assertSame(export, ClassTableSheets.shareAction(pairs = false, exportable = true, pair, export))
        assertNull(ClassTableSheets.shareAction(pairs = false, exportable = false, pair, export))
    }
}
