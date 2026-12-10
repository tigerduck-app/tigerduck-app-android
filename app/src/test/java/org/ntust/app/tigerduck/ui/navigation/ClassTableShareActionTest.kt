package org.ntust.app.tigerduck.ui.navigation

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
    fun `a build that cannot pair shares the share code, and nothing while it has no term to carry`() {
        assertSame(export, ClassTableSheets.shareAction(pairs = false, exportable = true, pair, export))
        assertNull(ClassTableSheets.shareAction(pairs = false, exportable = false, pair, export))
    }
}
