package org.ntust.app.tigerduck.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateStoreTest {
    @Test
    fun `opens this app's F-Droid page`() {
        assertEquals(
            "https://f-droid.org/packages/org.ntust.app.tigerduck.fdroid/",
            UpdateStore.pageUrl("org.ntust.app.tigerduck.fdroid"),
        )
    }
}
