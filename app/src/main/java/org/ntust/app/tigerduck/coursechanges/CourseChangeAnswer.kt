package org.ntust.app.tigerduck.coursechanges

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.Response
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.shared.timeline.CourseChanges

/** What the backend answered a request of [CourseChangeStore]'s, and what the store does with it. */
internal sealed interface CourseChangeAnswer {
    /** A 304, or `unchanged`: the copy holds. */
    data object Same : CourseChangeAnswer

    /** A feed to keep, with a GET's ETag or a POST's version. */
    class Feed(
        val body: String,
        val read: CourseChanges,
        val etag: String?,
        val version: String?,
    ) : CourseChangeAnswer

    /** F-Droid's GET refused, as the backend asks for a session, which that build never sends: the copy goes. */
    data object Refused : CourseChangeAnswer

    /** Any other answer: the copy stays. */
    data object Failed : CourseChangeAnswer

    companion object {
        /**
         * The POST's body (`docs/api-v4.md` 28a): [list]'s term and courses, the kinds this build
         * reads beyond the first five, one to an item, and [version], the stored copy's, if any.
         */
        fun body(list: CourseChangeList, version: String?) = JsonObject().apply {
            addProperty("term", list.term)
            add("kinds", JsonArray().apply { CourseChangeStore.KINDS.split(',').forEach(::add) })
            add("courses", JsonArray().apply { list.courses.forEach(::add) })
            if (version != null) addProperty("version", version)
        }

        /**
         * The POST's [response]. A 401 is thrown, for the session to sign in again once; a second
         * keeps the copy, as any other failure does. A 2xx body of another shape throws.
         */
        fun posted(response: Response): CourseChangeAnswer = when {
            response.code == HTTP_UNAUTHORIZED ->
                throw BackendException(BackendError.of(response), "course changes failed: HTTP 401")
            !response.isSuccessful -> Failed
            else -> posted(response.body.string())
        }

        /** The POST's 2xx [body], `{term, version, unchanged, changes}`; throws for another shape. */
        private fun posted(body: String): CourseChangeAnswer {
            val answer = JsonParser.parseString(body).asJsonObject
            if (answer.get("unchanged")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) return Same
            val version = answer.get("version")?.takeIf { it.isJsonPrimitive }?.asString
            return Feed(body, CourseChanges.decode(body), etag = null, version = version)
        }

        /** The GET's [response], the whole term with its ETag; throws for a body of another shape. */
        fun got(response: Response): CourseChangeAnswer = when {
            response.code == HTTP_NOT_MODIFIED -> Same
            response.code == HTTP_UNAUTHORIZED -> Refused
            response.isSuccessful -> response.body.string().let { body ->
                Feed(body, CourseChanges.decode(body), etag = response.header("ETag").orEmpty(), version = null)
            }
            else -> Failed
        }

        private const val HTTP_NOT_MODIFIED = 304
        private const val HTTP_UNAUTHORIZED = 401
    }
}
