package org.ntust.app.tigerduck.files

import java.io.IOException

/**
 * The entries of one listing as they are found, whatever the archive's format: no more of them, and no
 * more of their names, than [limits] let the page hold. Names pack to almost nothing, so even a small
 * archive can have them by the gigabyte.
 */
internal class ArchiveItems(private val limits: ArchiveLimits) {
    private val items = ArrayList<ArchiveItem>()
    private var nameChars = 0L
    private var truncated = false

    /** Adds [item]; false, with nothing added, once there is no room for more, and the archive need not be read on. */
    fun add(item: ArchiveItem): Boolean {
        val length = item.path.length
        // First, so that a name too long to be one spoils no list that ends before it.
        if (items.size == limits.maxItems || nameChars + minOf(length, limits.maxNameChars) > limits.maxAllNameChars) {
            truncated = true
            return false
        }
        if (length > limits.maxNameChars) throw ArchiveProblemException(ArchiveProblem.BROKEN, IOException("A name of $length characters"))
        nameChars += length
        items += item
        return true
    }

    fun listing(format: ArchiveFormat) = ArchiveListing(format, items, truncated)
}
