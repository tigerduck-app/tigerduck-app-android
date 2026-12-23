package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.model.moodle.MoodleSectionName

/** A course's materials from Moodle's `core_course_get_contents` answer. */
object MoodleMaterialsJson {

    /**
     * `core_course_get_contents`: the sections the account can open that hold a summary, a file, a
     * folder, a link or a label, in Moodle's order. A section or module Moodle says the account
     * cannot see is left out; a hidden or restricted one the account sees shows.
     */
    fun materials(json: JsonElement): MoodleCourseMaterials {
        val sections = json.arrayOrThrow("sections")
        return MoodleCourseMaterials(sections.mapNotNull(::materialSection), sections.mapNotNull(::sectionName))
    }

    /** A section as Moodle listed it, whether or not it has anything to show or the account may open it. */
    private fun sectionName(json: JsonElement): MoodleSectionName? {
        val o = json.objOrNull() ?: return null
        return MoodleSectionName(o.int("id") ?: return null, o.int("section"), shownName(o.str("name").orEmpty()))
    }

    private fun materialSection(json: JsonElement): MoodleMaterialSection? {
        val o = json.objOrNull() ?: return null
        if (o.bool("uservisible") == false) return null
        val rawName = o.str("name").orEmpty()
        val place = o.int("section")?.let { MoodleSectionPlace(it, rawName) }
        val reportable = isReportable(o)
        val materials = o.array("modules").orEmpty().mapNotNull { material(it, place, reportable) }
        val summary = pageText(o, "summary", place, reportable)
        if (materials.isEmpty() && summary == null) return null
        return MoodleMaterialSection(
            id = o.int("id") ?: return null,
            name = shownName(rawName),
            materials = materials,
            number = o.int("section"),
            summary = summary,
        )
    }

    /**
     * A file, folder, link or label the account can open, else null. A resource shows its first
     * file, which Moodle lists as the main one; a link only an http or https address, kept without
     * credentials ([MoodleJson.keptLink]); a label its text, when it shows any. [place] and [sectionReportable] are its section's.
     */
    private fun material(json: JsonElement, place: MoodleSectionPlace?, sectionReportable: Boolean): MoodleMaterial? {
        val o = json.objOrNull() ?: return null
        if (o.bool("uservisible") == false) return null
        val contents = o.array("contents").orEmpty().mapNotNull { it.objOrNull() }
        val files = contents.filter { it.str("type") == "file" }.mapNotNull(::file)
        val module = o.str("modname") ?: return null
        var link: String? = null
        var text: MoodlePageText? = null
        val shown = when (module) {
            MoodleMaterial.RESOURCE -> listOf(files.firstOrNull() ?: return null)
            MoodleMaterial.FOLDER -> files.ifEmpty { return null }
            MoodleMaterial.URL -> {
                val address = contents.firstOrNull { it.str("type") == "url" }?.str("fileurl") ?: return null
                val scheme = runCatching { java.net.URI(address).scheme }.getOrNull()?.lowercase()
                if (scheme != "http" && scheme != "https") return null
                link = MoodleJson.keptLink(address)
                emptyList()
            }
            MoodleMaterial.LABEL -> {
                text = pageText(o, "description", place, sectionReportable && isReportable(o)) ?: return null
                emptyList()
            }
            else -> return null
        }
        return MoodleMaterial(
            id = o.int("id") ?: return null,
            instance = o.int("instance") ?: return null,
            module = module,
            name = shownName(o.str("name").orEmpty()),
            files = shown,
            link = link,
            text = text,
        )
    }

    /** A module's file, its name and folder without the credentials page text loses. Its address has none ([MoodleJson.file]). */
    private fun file(json: JsonObject): MoodleFile? = MoodleJson.file(json)?.let { file ->
        file.renamed(MoodleCredentialScrub.strippedFreeText(file.name), file.path?.let(MoodleCredentialScrub::strippedFreeText))
    }

    /** [o]'s HTML under [key] as page text; a missing `visible` counts as visible, as iOS reads it. */
    private fun pageText(o: JsonObject, key: String, place: MoodleSectionPlace?, reportable: Boolean): MoodlePageText? =
        MoodlePageTexts.decoded(o.str(key).orEmpty(), place, visible = o.int("visible") != 0, reportable = reportable)

    private fun isReportable(o: JsonObject): Boolean =
        MoodlePageTexts.isReportable(o.int("visible"), o.bool("uservisible"), o.str("availabilityinfo"))

    /**
     * A name as Moodle sent it: entities decoded, whitespace collapsed and credentials removed as in
     * page text, another site's URLs as written but for their user information. The report version
     * hashes the name as Moodle sent it (MoodlePageTexts.reportVersion), not this.
     */
    fun shownName(raw: String): String = MoodleCredentialScrub.strippedFreeText(MoodleHtmlText.plainText(raw))
}
