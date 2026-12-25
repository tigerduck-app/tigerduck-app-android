package org.ntust.app.tigerduck

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class UserGuideBuildTest {

    @Test
    fun `this build opens the guide on its own steps`() {
        assertEquals("https://wiki.tigerduck.app/?platform=android", AppUrls.userGuide(Locale.TAIWAN))
    }
}
