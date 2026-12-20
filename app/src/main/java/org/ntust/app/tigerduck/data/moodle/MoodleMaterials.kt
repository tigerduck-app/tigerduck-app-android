package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection

/** A row of a section of the materials screen. */
sealed interface MoodleMaterialRow {
    val material: MoodleMaterial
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
}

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

    /** [section]'s rows: a folder heads its files, which are listed under it. */
    fun rows(section: MoodleMaterialSection): List<MoodleMaterialRow> = section.materials.flatMap { material ->
        when {
            material.isLink -> listOfNotNull(material.link?.let { MoodleMaterialRow.Link(material, it) })
            material.isFolder -> listOf(MoodleMaterialRow.Folder(material, material.files.size)) +
                material.files.map { MoodleMaterialRow.File(material, it, inFolder = true) }
            else -> material.files.take(1).map { MoodleMaterialRow.File(material, it, inFolder = false) }
        }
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
