package org.ntust.app.tigerduck.inbox

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * [InboxDocument] as its file, written and read by hand: nothing here goes through reflection, so a
 * missing field starts empty, and an item of a kind another version lists is left out alone.
 */
internal object InboxJson {
    fun encode(document: InboxDocument): String = JsonObject().apply {
        add("items", array(document.items.map(::item)))
        add("reads", JsonObject().also { reads ->
            for ((source, read) in document.reads) {
                reads.add(source.stored, JsonObject().apply {
                    addProperty("at", read.atMs)
                    add("seen", strings(read.seen))
                })
            }
        })
        add("newsForums", JsonObject().also { for ((id, isNews) in document.isNewsForum) it.addProperty(id.toString(), isNews) })
        add("courses", array(document.courses.values.map(::course)))
        document.gradesAskedAtMs?.let { addProperty("gradesAskedAt", it) }
        document.reportAskedAtMs?.let { addProperty("reportAskedAt", it) }
        add("untold", strings(document.untold))
    }.toString()

    /** Null for a file that is no list at all. */
    fun decode(json: String): InboxDocument? {
        val root = attempt { JsonParser.parseString(json).asJsonObject } ?: return null
        return InboxDocument(
            items = root.list("items").mapNotNull { attempt { readItem(it.asJsonObject) } },
            reads = InboxSource.entries.mapNotNull { source ->
                attempt {
                    root.getAsJsonObject("reads").getAsJsonObject(source.stored)
                        .let { source to InboxDocument.Read(it["at"].asLong, it.strings("seen")) }
                }
            }.toMap(),
            isNewsForum = attempt {
                root.getAsJsonObject("newsForums").entrySet().associate { it.key.toInt() to it.value.asBoolean }
            }.orEmpty(),
            courses = root.list("courses").mapNotNull { attempt { readCourse(it.asJsonObject) } }.associateBy { it.moodleId },
            gradesAskedAtMs = attempt { root["gradesAskedAt"].asLong },
            reportAskedAtMs = attempt { root["reportAskedAt"].asLong },
            untold = attempt { root.strings("untold") }.orEmpty(),
        )
    }

    private fun item(item: InboxItem) = JsonObject().apply {
        when (val content = item.content) {
            is InboxContent.Announcement -> kind("announcement", content.discussionId)
            is InboxContent.NewAssignment -> kind("assignment", content.id, content.cmid)
            is InboxContent.Graded -> kind("graded", content.id, content.cmid)
            is InboxContent.TermGrade -> {
                addProperty("kind", "termGrade")
                addProperty("term", content.term)
                addProperty("courseNo", content.courseNo)
            }
            is InboxContent.PenPalRequest -> {
                addProperty("kind", "penPalRequest")
                addProperty("id", content.id)
            }
            is InboxContent.PenPalPaired -> {
                addProperty("kind", "penPalPaired")
                addProperty("id", content.id)
            }
        }
        addProperty("title", item.title)
        item.course?.let { add("course", course(it)) }
        item.detail?.let { addProperty("detail", it) }
        addProperty("at", item.atMs)
        addProperty("read", item.isRead)
    }

    private fun JsonObject.kind(kind: String, id: Int, cmid: Int? = null) {
        addProperty("kind", kind)
        addProperty("id", id)
        cmid?.let { addProperty("cmid", it) }
    }

    private fun readItem(item: JsonObject): InboxItem? {
        val content = when (item["kind"].asString) {
            "announcement" -> InboxContent.Announcement(item["id"].asInt)
            "assignment" -> InboxContent.NewAssignment(item["id"].asInt, item["cmid"].asInt)
            "graded" -> InboxContent.Graded(item["id"].asInt, item["cmid"].asInt)
            "termGrade" -> InboxContent.TermGrade(item["term"].asString, item["courseNo"].asString)
            "penPalRequest" -> InboxContent.PenPalRequest(item["id"].asString)
            "penPalPaired" -> InboxContent.PenPalPaired(item["id"].asString)
            else -> return null
        }
        return InboxItem(
            content, item["title"].asString, item["course"]?.asJsonObject?.let(::readCourse), item["detail"]?.asString,
            item["at"].asLong, item["read"]?.asBoolean == true,
        )
    }

    private fun course(course: InboxCourse) = JsonObject().apply {
        addProperty("id", course.moodleId)
        addProperty("courseNo", course.courseNo)
        addProperty("name", course.name)
    }

    private fun readCourse(course: JsonObject) = InboxCourse(course["id"].asInt, course["courseNo"].asString, course["name"].asString)

    private fun array(values: Collection<JsonElement>) = JsonArray().apply { values.forEach(::add) }

    private fun strings(values: Collection<String>) = JsonArray().apply { values.forEach(::add) }

    private fun JsonObject.list(name: String): List<JsonElement> = attempt { getAsJsonArray(name).toList() }.orEmpty()

    private fun JsonObject.strings(name: String): Set<String> = getAsJsonArray(name).mapTo(LinkedHashSet()) { it.asString }

    /** Null for what is missing or of another type, which Gson and Kotlin both throw for. */
    private inline fun <T> attempt(read: () -> T): T? = try {
        read()
    } catch (_: RuntimeException) {
        null
    }
}
