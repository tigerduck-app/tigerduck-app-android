package org.ntust.app.tigerduck.crash

import org.json.JSONObject

/** A JSON object's keys: android.jar's JSONObject, which the tests compile against, has no keySet(). */
internal fun JSONObject.keyNames(): Set<String> = keys().asSequence().toSet()
