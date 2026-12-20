package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonElement
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection

/** A course's materials from Moodle's `core_course_get_contents` answer. */
object MoodleMaterialsJson {

    /**
     * `core_course_get_contents`: the sections the account can open that hold a file, a folder
     * or a link, in Moodle's order.
     */
    fun materials(json: JsonElement): MoodleCourseMaterials =
        MoodleCourseMaterials(json.arrayOrThrow("sections").mapNotNull(::materialSection))

    private fun materialSection(json: JsonElement): MoodleMaterialSection? {
        val o = json.objOrNull() ?: return null
        if (o.bool("uservisible") == false) return null
        val materials = o.array("modules").orEmpty().mapNotNull(::material)
        if (materials.isEmpty()) return null
        return MoodleMaterialSection(
            id = o.int("id") ?: return null,
            name = MoodleHtmlText.plainText(o.str("name").orEmpty()),
            materials = materials,
            number = o.int("section"),
        )
    }

    /**
     * A file, folder or link the account can open, else null. A resource shows its first file,
     * which Moodle lists as the main one; a link only an http or https address.
     */
    private fun material(json: JsonElement): MoodleMaterial? {
        val o = json.objOrNull() ?: return null
        if (o.bool("uservisible") == false) return null
        val contents = o.array("contents").orEmpty().mapNotNull { it.objOrNull() }
        val files = contents.filter { it.str("type") == "file" }.mapNotNull(MoodleJson::file)
        val module = o.str("modname") ?: return null
        var link: String? = null
        val shown = when (module) {
            MoodleMaterial.RESOURCE -> listOf(files.firstOrNull() ?: return null)
            MoodleMaterial.FOLDER -> files.ifEmpty { return null }
            MoodleMaterial.URL -> {
                val address = contents.firstOrNull { it.str("type") == "url" }?.str("fileurl") ?: return null
                val scheme = runCatching { java.net.URI(address).scheme }.getOrNull()?.lowercase()
                if (scheme != "http" && scheme != "https") return null
                link = address
                emptyList()
            }
            else -> return null
        }
        return MoodleMaterial(
            id = o.int("id") ?: return null,
            instance = o.int("instance") ?: return null,
            module = module,
            name = MoodleHtmlText.plainText(o.str("name").orEmpty()),
            files = shown,
            link = link,
        )
    }
}
