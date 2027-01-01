package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.Intent
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.StartRoute
import org.ntust.app.tigerduck.ui.navigation.Screen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes

/**
 * What the backend says happened with a pen pal: a student asked to be one, or a request was
 * accepted. [title] and [body] come from the backend in the device's language, [route] is the page a
 * tap opens, as on the iPhone (AppRouter.swift), and [tag] is the pairing's own in the shade.
 */
internal data class PenPalPush(val title: String, val body: String, val route: String, val tag: String) {
    companion object {
        private const val REQUEST = "pen_pal_request"
        private const val PAIRED = "pen_pal_paired"

        /** The `kind` a pen pal push carries. */
        val KINDS = setOf(REQUEST, PAIRED)

        /** The push [data] carries; null for another kind, or without its copy, which the app never writes itself. */
        fun of(data: Map<String, String>): PenPalPush? {
            val route = when (data["kind"]) {
                REQUEST -> PenPalRoutes.REQUESTS
                PAIRED -> Screen.PenPals.route
                else -> return null
            }
            val title = data["title"].orEmpty()
            val body = data["body"].orEmpty()
            if (title.isBlank() || body.isBlank()) return null
            return PenPalPush(title, body, route, "pen_pal:${data["pairing_id"].orEmpty()}")
        }
    }
}

/** The tap of [push]: MainActivityHost by name, as the reauth notice's ([reauthIntent]), with the page to open. */
internal fun Context.penPalIntent(push: PenPalPush): Intent =
    Intent(this, MainActivityHost::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .putExtra(StartRoute.EXTRA, push.route)
