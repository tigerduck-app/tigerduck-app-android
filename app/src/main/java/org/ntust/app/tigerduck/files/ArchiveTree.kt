package org.ntust.app.tigerduck.files

/** A folder's entry in the viewer's list. */
sealed interface ArchiveNode {
    val name: String

    data class Folder(val path: String, override val name: String) : ArchiveNode

    data class File(val item: ArchiveItem, override val name: String) : ArchiveNode
}

/** An archive's entries as folders: those its files sit in count, whether or not it lists them. */
object ArchiveTree {

    /** What's directly in [folder] (`""` for the top): its folders first, then its files, each by name. */
    fun children(items: List<ArchiveItem>, folder: String): List<ArchiveNode> {
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val folders = linkedMapOf<String, ArchiveNode.Folder>()
        val files = ArrayList<ArchiveNode.File>()
        for (item in items) {
            if (!item.path.startsWith(prefix) || item.path == folder) continue
            val rest = item.path.substring(prefix.length)
            val slash = rest.indexOf('/')
            when {
                slash >= 0 -> rest.substring(0, slash).let { name -> val _ = folders.getOrPut(name) { ArchiveNode.Folder(prefix + name, name) } }
                item.isDirectory -> { val _ = folders.getOrPut(rest) { ArchiveNode.Folder(prefix + rest, rest) } }
                else -> files += ArchiveNode.File(item, rest)
            }
        }
        return byName(folders.values) + byName(files)
    }

    /** [nodes] by name, whatever its case, which is taken once for each and not for every two compared: names can be long. */
    private fun byName(nodes: Collection<ArchiveNode>): List<ArchiveNode> =
        nodes.map { it.name.lowercase() to it }.sortedWith(compareBy({ it.first }, { it.second.name })).map { it.second }

    /** The folder [folder] is in, `""` for the top. */
    fun parent(folder: String): String = folder.substringBeforeLast('/', missingDelimiterValue = "")
}
