package org.ntust.app.tigerduck.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateStoreTest {
    @Test
    fun `opens the Play Store app on this app's listing`() {
        assertEquals(
            "market://details?id=org.ntust.app.tigerduck",
            UpdateStore.appUri("org.ntust.app.tigerduck"),
        )
    }

    @Test
    fun `falls back to the Play web page when no Play Store app answers`() {
        assertEquals(
            "https://play.google.com/store/apps/details?id=org.ntust.app.tigerduck",
            UpdateStore.webUri("org.ntust.app.tigerduck"),
        )
    }

    @Test
    fun `a debug suffix is stripped from the store id`() {
        assertEquals("org.ntust.app.tigerduck", UpdateStore.storeId("org.ntust.app.tigerduck.debug"))
        assertEquals("org.ntust.app.tigerduck", UpdateStore.storeId("org.ntust.app.tigerduck"))
    }
}
