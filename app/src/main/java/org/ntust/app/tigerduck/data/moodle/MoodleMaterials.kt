package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.util.SearchText

/** A row of a section of the materials screen. */
sealed interface MoodleMaterialRow {
    /** The module the row is of; null for a section's summary. */
    val material: MoodleMaterial?
    val key: String

    /** A resource's file, or one of a folder's, listed under it. */
    data class File(override val material: MoodleMaterial, val file: MoodleFile, val inFolder: Boolean) : MoodleMaterialRow {
        override val key: String get() = "f${material.id}${file.path ?: "/"}${file.name}"
        val ref: MoodleFileRef get() = MoodleFileRef(file, MoodleFileOwner.Module(material.id))
    }

    data class Link(override val material: MoodleMaterial, val url: String) : MoodleMaterialRow {
        override val key: String get() = "l${material.id}"
    }

    /** Not a button: a folder only heads the files listed under it. */
    data class Folder(override val material: MoodleMaterial, val fileCount: Int) : MoodleMaterialRow {
        override val key: String get() = "d${material.id}"
    }

    /** A label, or the section's summary with no [material], which opens a page of its whole text. */
    data class Text(override val material: MoodleMaterial?, val text: MoodlePageText) : MoodleMaterialRow {
        override val key: String get() = "t${material?.id ?: "summary"}"
    }
}

/**
 * A label's or a summary's text as its page shows it: the [section] it is in, whose name titles the
 * page, and the [anchor] Moodle's course page has for it, `module-<cmid>` or `section-<number>`.
 */
data class MoodlePageTextEntry(val section: MoodleMaterialSection, val text: MoodlePageText, val anchor: String?)

object MoodleMaterials {

    /**
     * What the course detail counts: every row the page lists, a folder by the files in it and a
     * section's summary as one.
     */
    fun count(materials: MoodleCourseMaterials): Int = materials.sections.sumOf { section ->
        val summary = if (section.summary != null) 1 else 0
        summary + section.materials.sumOf { if (it.isLink || it.isLabel) 1 else it.files.size }
    }

    fun fileRefs(material: MoodleMaterial): List<MoodleFileRef> =
        material.files.map { MoodleFileRef(it, MoodleFileOwner.Module(material.id)) }

    fun fileRefs(materials: MoodleCourseMaterials): List<MoodleFileRef> =
        materials.sections.flatMap { section -> section.materials.flatMap(::fileRefs) }

    /** [section]'s rows: its summary first, then its modules in order; a folder heads its files, which are listed under it. */
    fun rows(section: MoodleMaterialSection): List<MoodleMaterialRow> =
        listOfNotNull(section.summary?.let { MoodleMaterialRow.Text(null, it) }) + section.materials.flatMap(::rows)

    private fun rows(material: MoodleMaterial): List<MoodleMaterialRow> =
        when {
            material.isLabel -> listOfNotNull(material.text?.let { MoodleMaterialRow.Text(material, it) })
            material.isLink -> listOfNotNull(material.link?.let { MoodleMaterialRow.Link(material, it) })
            material.isFolder -> listOf(MoodleMaterialRow.Folder(material, material.files.size)) +
                material.files.map { MoodleMaterialRow.File(material, it, inFolder = true) }
            else -> material.files.take(1).map { MoodleMaterialRow.File(material, it, inFolder = false) }
        }

    /**
     * The sections a search for [matching] shows, on the device, as iOS's `sections(matching:)`: a
     * section whose name holds it keeps all it has; any other keeps the items that hold it, and its
     * summary if that does, or goes. An item holds it by its name or, a file by the file's name, a
     * folder by its files' names, keeping only those, and a label by its text; a link by its name
     * alone. Case and diacritics aside ([SearchText]); a blank query keeps every section whole.
     */
    fun sections(materials: MoodleCourseMaterials, matching: String): List<MoodleMaterialSection> {
        val query = matching.trim()
        if (query.isEmpty()) return materials.sections
        val needle = SearchText.fold(query)
        val holds = { text: String -> SearchText.fold(text).contains(needle) }
        return materials.sections.mapNotNull { section ->
            if (holds(section.name)) return@mapNotNull section
            val shown = section.materials.mapNotNull { matching(it, holds) }
            val summary = section.summary?.takeIf { holds(it.text) }
            if (shown.isEmpty() && summary == null) null else section.copy(materials = shown, summary = summary)
        }
    }

    /** [material] as a search that [holds] shows it; null for one it leaves out. */
    private fun matching(material: MoodleMaterial, holds: (String) -> Boolean): MoodleMaterial? = when {
        holds(material.name) -> material
        material.isLabel -> material.takeIf { material.text?.text?.let(holds) == true }
        material.isLink -> null
        material.isFolder -> material.files.filter { holds(it.name) }.takeIf { it.isNotEmpty() }?.let { material.copy(files = it) }
        else -> material.takeIf { material.files.firstOrNull()?.name?.let(holds) == true }
    }

    /** The module a summary's page is opened by: no module has 0 as its id. */
    const val SUMMARY = 0

    /**
     * The page text of [moduleId] in section [sectionId], or its summary for [SUMMARY]; null for
     * one the materials no longer have.
     */
    fun pageText(materials: MoodleCourseMaterials, sectionId: Int, moduleId: Int): MoodlePageTextEntry? {
        val section = materials.sections.firstOrNull { it.id == sectionId } ?: return null
        if (moduleId == SUMMARY) {
            return section.summary?.let { MoodlePageTextEntry(section, it, section.number?.let { number -> "section-$number" }) }
        }
        val label = section.materials.firstOrNull { it.id == moduleId && it.isLabel } ?: return null
        return label.text?.let { MoodlePageTextEntry(section, it, "module-$moduleId") }
    }

    /** The call that logs a view of each kind of module, with the name it takes the instance by. */
    val VIEW_CALLS: Map<String, Pair<String, String>> = mapOf(
        MoodleMaterial.RESOURCE to ("mod_resource_view_resource" to "resourceid"),
        MoodleMaterial.FOLDER to ("mod_folder_view_folder" to "folderid"),
        MoodleMaterial.URL to ("mod_url_view_url" to "urlid"),
    )

    /** A link's site for its row: the host without its `www.`, which says where it goes in fewer characters. */
    fun site(url: String): String {
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return url
        return if (host.lowercase().startsWith("www.")) host.substring(4) else host
    }
}
