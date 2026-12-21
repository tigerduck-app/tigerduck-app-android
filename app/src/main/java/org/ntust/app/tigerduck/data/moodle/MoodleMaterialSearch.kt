package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.util.SearchText

/**
 * A search of a course's [materials] on the device, as iOS's `sections(matching:)`: a section whose
 * name holds the query keeps all it has; any other keeps the items that hold it, and its summary if
 * that does, or goes. An item holds it by its name or, a file by the file's name, a folder by its
 * files' names, keeping only those, and a label by its text; a link by its name alone. Case and
 * accents aside ([fold], [SearchText] but in a test); a blank query keeps every section whole, and
 * one of marks alone, which folds to nothing, finds none.
 *
 * Every text a search reads is folded once, at the first query, and kept, so a keystroke folds only
 * the query and checks what it holds. A label's and a summary's text is the plain text of their
 * HTML ([org.ntust.app.tigerduck.network.model.moodle.MoodlePageText.text]).
 */
class MoodleMaterialSearch(
    val materials: MoodleCourseMaterials,
    private val fold: (String) -> String = SearchText::fold,
) {
    private val folded: List<FoldedSection> by lazy { materials.sections.map(::FoldedSection) }

    fun sections(matching: String): List<MoodleMaterialSection> {
        val query = SearchText.trimmed(matching)
        if (query.isEmpty()) return materials.sections
        // A query of marks alone, which the fold takes away, finds nothing, as on iOS.
        val needle = fold(query).ifEmpty { return emptyList() }
        return folded.mapNotNull { it.matching(needle) }
    }

    private inner class FoldedSection(val section: MoodleMaterialSection) {
        val name = fold(section.name)
        val summaryText = section.summary?.let { fold(it.text) }
        val items = section.materials.map(::FoldedItem)

        fun matching(needle: String): MoodleMaterialSection? {
            if (needle in name) return section
            val shown = items.mapNotNull { it.matching(needle) }
            val summary = section.summary?.takeIf { summaryText?.contains(needle) == true }
            return if (shown.isEmpty() && summary == null) null else section.copy(materials = shown, summary = summary)
        }
    }

    /** An item's folded name, and what else of it a search reads: a label's text, a file's name or a folder's files'. */
    private inner class FoldedItem(val material: MoodleMaterial) {
        val name = fold(material.name)
        val text = material.text?.takeIf { material.isLabel }?.let { fold(it.text) }
        val files: List<String> = when {
            material.isLabel || material.isLink -> emptyList()
            material.isFolder -> material.files.map { fold(it.name) }
            // A resource's row shows its first file.
            else -> listOfNotNull(material.files.firstOrNull()?.let { fold(it.name) })
        }

        fun matching(needle: String): MoodleMaterial? = when {
            needle in name -> material
            material.isFolder -> material.files.filterIndexed { i, _ -> needle in files[i] }
                .takeIf { it.isNotEmpty() }
                ?.let { material.copy(files = it) }
            else -> material.takeIf { text?.contains(needle) == true || files.any { needle in it } }
        }
    }
}
