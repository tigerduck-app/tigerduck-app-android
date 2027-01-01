package org.ntust.app.tigerduck.push

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.startRouteOf
import org.ntust.app.tigerduck.ui.navigation.Screen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pushes about a pen pal: the page each opens, and the one row a pairing has in the shade. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalPushTest {

    private fun data(kind: String, title: String = "Title", body: String = "Body", pairing: String = "p1") =
        mapOf("kind" to kind, "title" to title, "body" to body, "pairing_id" to pairing)

    @Test
    fun `a request opens the requests and a new pen pal the pen pals, past the app's own gate`() {
        val routes = listOf("pen_pal_request", "pen_pal_paired").map { kind ->
            val intent = RuntimeEnvironment.getApplication().penPalIntent(PenPalPush.of(data(kind))!!)
            assertEquals(MainActivityHost::class.java.name, intent.component?.className)
            startRouteOf(intent)
        }

        assertEquals(listOf(PenPalRoutes.REQUESTS, Screen.PenPals.route), routes)
    }

    @Test
    fun `a pairing's pushes share a row, and another's has its own`() {
        val request = PenPalPush.of(data("pen_pal_request"))!!

        assertEquals(request.tag, PenPalPush.of(data("pen_pal_paired"))!!.tag)
        assertNotEquals(request.tag, PenPalPush.of(data("pen_pal_request", pairing = "p2"))!!.tag)
    }

    @Test
    fun `a push without its copy, or of another kind, shows nothing`() {
        assertNull(PenPalPush.of(data("pen_pal_request", title = " ")))
        assertNull(PenPalPush.of(data("pen_pal_paired", body = "")))
        assertNull(PenPalPush.of(data("sync_trigger")))
    }
}
