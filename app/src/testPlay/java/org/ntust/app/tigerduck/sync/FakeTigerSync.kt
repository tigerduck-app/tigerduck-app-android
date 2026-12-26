package org.ntust.app.tigerduck.sync

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

/**
 * TigerSync's `/v4` course and mark store, kept by the backend's rules (`docs/api-v4.md`,
 * `server/sync/membership.py`): each edit wins by its stamp, a hide or a reset leaves a stamped
 * tombstone, an override needs its course's row, and [dropAll] is the cleanup once no device syncs a
 * kind, which leaves nothing. Every other request goes on to the next interceptor.
 */
internal class FakeTigerSync : Interceptor {
    class Stamped<T>(val value: T, val hlc: Long)
    class Row(val course: JSONObject, val addedHlc: Long?)
    class Tombstone(val kind: String, val hlc: Long)
    class Override {
        var color: Stamped<String?>? = null
        var ignore: Stamped<Boolean>? = null
        val names = mutableMapOf<String, Stamped<String>>()
    }

    val rows = linkedMapOf<String, Row>()
    val tombstones = linkedMapOf<String, Tombstone>()
    val overrides = linkedMapOf<String, Override>()
    val marks = linkedMapOf<String, Stamped<String>>()
    val resets = linkedMapOf<String, Long>()

    /** Assignments the backend has no row of: a mark of one is 404 `assignment_not_found`. */
    val unlistedAssignments = mutableSetOf<String>()

    /** `users.courses_reset_at`: the reset of every term, which [dropAll] leaves. */
    var fullReset: Long? = null

    /** Runs ahead of each request, by its method and path after `/v4/sync/`: what another device did meanwhile. */
    var before: (method: String, path: String) -> Unit = { _, _ -> }

    /** Runs once each request is answered, before the answer leaves: what is later than the snapshot it holds. */
    var after: (method: String, path: String) -> Unit = { _, _ -> }

    private val startedNs = System.nanoTime()
    private var clock = 1_793_000_000_000_000L

    /** The time now, which runs as this device's does, and later at each call. */
    fun now(): Long = synchronized(this) {
        clock = maxOf(clock + 1, 1_793_000_000_000_000L + (System.nanoTime() - startedNs) / 1_000)
        clock
    }

    /** No device syncs courses or assignments any more: their rows, overrides, tombstones, term resets and marks go. */
    fun dropAll() = synchronized(this) {
        listOf(rows, tombstones, overrides, marks, resets).forEach { it.clear() }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath.removePrefix("/v4/sync/")
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }?.takeIf { it.isNotEmpty() }?.let(::JSONObject) ?: JSONObject()
        val answer = synchronized(this) {
            before(request.method, path)
            when {
                request.method == "GET" && path == "full" -> 200 to snapshot()
                request.method == "POST" && path == "courses/upload" -> 200 to upload(body)
                request.method == "POST" && path == "assignments/upload" -> 200 to uploadAssignments(body)
                request.method == "DELETE" && path == "courses" -> 200 to reset(request)
                request.method == "DELETE" && path.startsWith("courses/") -> 200 to delete(request, path.removePrefix("courses/"))
                request.method == "PATCH" && path.startsWith("courses/") ->
                    override(path.removePrefix("courses/").removeSuffix("/override"), body)
                request.method == "PATCH" && path.startsWith("assignments/") ->
                    mark(path.removePrefix("assignments/").removeSuffix("/override"), body)
                else -> null
            }.also { after(request.method, path) }
        } ?: return chain.proceed(request)
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(answer.first).message("")
            .header("X-TigerSync-Clock", now().toString())
            .body(answer.second.toString().toResponseBody("application/json".toMediaType())).build()
    }

    private fun termOf(key: String) = key.split(':')[1]

    private fun covering(term: String): Long? = listOfNotNull(resets[term], fullReset).maxOrNull()

    // server/sync/merge.py `edit_time`: an age counts for a year at most.
    private fun aged(ageMs: Long): Long = now() - ageMs.coerceIn(0, 365L * 86_400_000) * 1_000

    private fun stampOf(json: JSONObject): Long = if (json.has("age_ms")) aged(json.getLong("age_ms")) else json.getLong("hlc")

    private fun stored(key: String): Long? = listOfNotNull(rows[key]?.addedHlc, tombstones[key]?.hlc, covering(termOf(key))).maxOrNull()

    private fun upload(body: JSONObject): JSONObject {
        val courses = body.getJSONArray("courses").let { all -> List(all.length()) { all.getJSONObject(it) } }
        val adds = body.optJSONArray("adds")?.let { all -> List(all.length()) { all.getJSONObject(it) } }.orEmpty()
            .associate { it.getString("course_key") to stampOf(it) }
        val answers = JSONArray()
        val accepted = JSONArray()
        for (course in courses) {
            val key = "client:${course.getString("semester")}:${course.getString("course_no")}"
            val added = adds[key]
            if (added != null) {
                val applied = stored(key)?.let { added > it } ?: true
                answers.put(JSONObject().put("course_key", key).put("applied", applied))
                if (!applied) continue
                tombstones.remove(key)
            } else {
                if (tombstones[key]?.kind == "hide") continue
                if (tombstones[key]?.kind == "reset") tombstones.remove(key)
            }
            course.put("course_key", key).put("source", if (added != null) "user_added" else "roster")
            rows[key] = Row(course, added ?: rows[key]?.addedHlc)
            accepted.put(key)
        }
        // As server/sync/withdrawn_courses.py: dropped and marked, beside a hide.
        val withdrawn = body.optJSONArray("withdrawn_courses")?.let { all -> List(all.length()) { all.getJSONObject(it) } }.orEmpty()
        for (course in withdrawn) {
            val key = "client:${course.getString("semester")}:${course.getString("course_no")}"
            if (rows[key]?.addedHlc != null) continue
            rows[key] = Row(course.put("course_key", key).put("source", "roster").put("enrollment_status", "dropped").put("withdrawn", true), null)
        }
        return JSONObject().put("accepted_keys", accepted).put("adds", answers).put("skipped_tombstoned", courses.size - accepted.length())
    }

    private fun delete(request: Request, key: String): JSONObject {
        val stamp = queryStamp(request)
        val stored = stored(key)
        if (stored != null && stamp <= stored) return JSONObject().put("applied", false).put("hlc", stored)
        val row = rows.remove(key)
        overrides.remove(key)
        val kind = request.url.queryParameter("kind") ?: if (row?.course?.optString("source") == "user_added") "remove" else "hide"
        tombstones[key] = Tombstone(kind, stamp)
        return JSONObject().put("applied", true).put("hlc", stamp)
    }

    private fun reset(request: Request): JSONObject {
        val stamp = queryStamp(request)
        resetTerm(checkNotNull(request.url.queryParameter("semester")), stamp)
        return JSONObject().put("applied", true).put("reset_hlc", stamp)
    }

    /** An app from before 4.0 resets every term, which leaves its own stamp and no tombstone. */
    fun resetAll() = synchronized(this) {
        listOf(rows, tombstones, overrides).forEach { it.clear() }
        fullReset = now()
    }

    /** A class table reset of [term], which any device may make. */
    fun resetTerm(term: String, stamp: Long = now()) = synchronized(this) {
        resets[term] = stamp
        for (key in rows.keys.filter { termOf(it) == term }) {
            rows.remove(key)
            overrides.remove(key)
            tombstones[key] = Tombstone("reset", stamp)
        }
    }

    private fun queryStamp(request: Request): Long =
        request.url.queryParameter("age_ms")?.let { aged(it.toLong()) } ?: checkNotNull(request.url.queryParameter("hlc")).toLong()

    private fun override(key: String, body: JSONObject): Pair<Int, JSONObject> {
        if (key !in rows) return 404 to JSONObject().put("error", "course_not_found").put("message", "no such course")
        val stamp = stampOf(body)
        val held = overrides.getOrPut(key) { Override() }
        val applied = JSONArray()
        val open = covering(termOf(key))?.let { stamp > it } ?: true
        if (body.has("color_hex")) {
            if (open && held.color.isBefore(stamp)) held.color = Stamped(body.getString("color_hex"), stamp)
            if (open && held.color?.value == body.getString("color_hex")) applied.put("color_hex")
        }
        if (body.has("custom_name")) {
            val locale = body.getString("locale")
            if (open && held.names[locale].isBefore(stamp)) held.names[locale] = Stamped(body.getString("custom_name"), stamp)
            if (open && held.names[locale]?.value == body.getString("custom_name")) applied.put("custom_name")
        }
        if (body.has("ignore_assignments")) {
            if (open && held.ignore.isBefore(stamp)) held.ignore = Stamped(body.getBoolean("ignore_assignments"), stamp)
            if (open && held.ignore?.value == body.getBoolean("ignore_assignments")) applied.put("ignore_assignments")
        }
        return 200 to overrideJson(held).put("applied", applied)
    }

    private fun Stamped<*>?.isBefore(stamp: Long) = this == null || hlc < stamp

    private fun uploadAssignments(body: JSONObject): JSONObject {
        val sent = body.getJSONArray("assignments")
        for (i in 0 until sent.length()) unlistedAssignments -= sent.getJSONObject(i).getInt("moodle_assignment_id").toString()
        return JSONObject().put("upserted", sent.length())
    }

    private fun mark(id: String, body: JSONObject): Pair<Int, JSONObject> {
        if (id in unlistedAssignments) return 404 to JSONObject().put("error", "assignment_not_found").put("message", "no such assignment")
        val stamp = stampOf(body)
        if (marks[id].isBefore(stamp)) marks[id] = Stamped(body.getString("local_status"), stamp)
        val held = marks.getValue(id)
        return 200 to JSONObject().put("local_status", held.value).put("local_status_hlc", held.hlc).put("applied", held.value == body.getString("local_status"))
    }

    private fun overrideJson(held: Override) = JSONObject()
        .put("color_hex", held.color?.value ?: JSONObject.NULL).put("color_hex_hlc", held.color?.hlc ?: JSONObject.NULL)
        .put("custom_names", JSONObject(held.names.mapValues { it.value.value }))
        .put("custom_names_hlc", JSONObject(held.names.mapValues { it.value.hlc }))
        .put("ignore_assignments", held.ignore?.value ?: false).put("ignore_assignments_hlc", held.ignore?.hlc ?: JSONObject.NULL)

    private fun snapshot(): JSONObject {
        val courses = JSONArray()
        for ((key, row) in rows) {
            val copy = JSONObject(row.course.toString())
            if (copy.isNull("moodle_id")) copy.put("moodle_id", termOf(key) + key.substringAfterLast(':'))
            courses.put(copy.put("id", 1 + (key.hashCode() and 0xFFFFF)).put("added_hlc", row.addedHlc ?: JSONObject.NULL))
        }
        val settings = JSONArray()
        for ((key, held) in overrides) {
            val no = key.substringAfterLast(':')
            settings.put(overrideJson(held).put("course_key", key).put("moodle_id", termOf(key) + no).put("course_no", no).put("semester", termOf(key)))
        }
        val taken = JSONArray()
        for ((key, t) in tombstones) {
            taken.put(
                JSONObject().put("course_key", key).put("course_no", key.substringAfterLast(':')).put("semester", termOf(key))
                    .put("deleted_at", "2026-10-20T02:00:00+00:00").put("hlc", t.hlc).put("kind", t.kind),
            )
        }
        val held = JSONArray()
        for ((id, mark) in marks) {
            held.put(JSONObject().put("moodle_assignment_id", id.toInt()).put("local_status", mark.value).put("local_status_hlc", mark.hlc))
        }
        return JSONObject().put("current_revision", 1).put("server_hlc", now()).put("assignments", JSONArray())
            .put("assignment_overrides", held).put("courses", courses).put("course_overrides", settings).put("course_tombstones", taken)
            .put("term_resets", JSONObject(resets.toMap())).put("courses_reset_hlc", fullReset ?: JSONObject.NULL)
    }
}
