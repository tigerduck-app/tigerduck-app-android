package org.ntust.app.tigerduck.apphome

import org.json.JSONObject

/**
 * An answer of `GET /v4/app-home` (docs/api-v4.md), as this build reads it: [iconOrder], the order
 * the Default icon follows, first choice first (MOCK-SPEC 3.5), and [greetings], the portal's
 * greeting rules for Home (MOCK-SPEC 3.4). [body] is the answer whole, as stored. [fetchedAtMs] is
 * this device's clock at the answer's last fetch, a 304 included. [snow] is the portal's Snow
 * switch (backend 4.19.0), which Home snows by. [minimumVersions] is the oldest version still served,
 * by channel ([org.ntust.app.tigerduck.update.MinimumVersion]).
 */
class AppHome(
    val iconOrder: List<String>,
    val greetings: List<GreetingRule>,
    val body: String,
    val fetchedAtMs: Long,
    val snow: Boolean = false,
    val minimumVersions: Map<String, String> = emptyMap(),
) {
    companion object {
        /**
         * [body] read: an object with an `icon_order` list, of which only the names are kept. Throws
         * on anything else, which is no answer of the backend's. The greetings are read as far as
         * they can be: without a list there are none, and a rule this build cannot read is left
         * out ([GreetingRule.list]), so neither costs the icon order. `snow` is true only as a JSON
         * true, as the iPhone reads it: absent, as from a backend before 4.19.0 or a copy stored
         * before it, or anything else, the string "true" too, is false.
         */
        fun decode(body: String, fetchedAtMs: Long): AppHome {
            val answer = JSONObject(body)
            val order = answer.getJSONArray("icon_order")
            val names = (0 until order.length()).mapNotNull { order.opt(it) as? String }
            val greetings = GreetingRule.list(answer.optJSONArray("greetings"))
            return AppHome(names, greetings, body, fetchedAtMs, snow = answer.opt("snow") as? Boolean ?: false, minimumVersions(answer))
        }

        // Null, absent or of another shape, as from a backend that names none: no minimum.
        private fun minimumVersions(answer: JSONObject): Map<String, String> {
            val versions = answer.opt("minimum_versions") as? JSONObject ?: return emptyMap()
            return versions.keys().asSequence()
                .mapNotNull { channel -> (versions.opt(channel) as? String)?.let { channel to it } }
                .toMap()
        }
    }
}
