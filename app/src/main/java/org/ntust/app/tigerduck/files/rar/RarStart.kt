package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveProblem

/**
 * A RAR archive's first bytes: that it is one, and the two things they say that rule it out,
 * so no process is started for it. Of its two formats, RAR 5 since 2013 and the one before it.
 */
internal object RarStart {
    private val RAR5 = bytesOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
    private val RAR4 = bytesOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00)

    fun isRar(head: ByteArray): Boolean = head.startsWith(RAR5) || head.startsWith(RAR4)

    /**
     * [ArchiveProblem.PASSWORD] when the names of its files are encrypted too,
     * [ArchiveProblem.UNSUPPORTED] when it is one of several volumes, which each hold a part of the
     * files; else null, as for a head too short to say, which whatever reads on finds out.
     */
    fun problem(head: ByteArray): ArchiveProblem? = if (head.startsWith(RAR5)) problemOf5(head) else problemOf4(head)

    private fun problemOf5(head: ByteArray): ArchiveProblem? {
        // Past the checksum of its first header, whose fields are numbers of varying length.
        var at = RAR5.size + 4
        fun number(): Int {
            var value = 0
            for (shift in 0..28 step 7) {
                val byte = head.getOrNull(at++)?.toInt() ?: return 0
                value = value or ((byte and 0x7F) shl shift)
                if (byte and 0x80 == 0) break
            }
            return value
        }
        number() // its size
        val type = number()
        val flags = number()
        if (flags and RAR5_HAS_EXTRA != 0) number() // how large its extra area is
        return when (type) {
            RAR5_ENCRYPTION -> ArchiveProblem.PASSWORD
            RAR5_MAIN -> if (number() and RAR5_VOLUME != 0) ArchiveProblem.UNSUPPORTED else null
            else -> null
        }
    }

    private fun problemOf4(head: ByteArray): ArchiveProblem? {
        // Its main header: a checksum of two bytes, its type, then its flags.
        val at = RAR4.size + 2
        if (head.size < at + 3 || head[at].toInt() != RAR4_MAIN) return null
        val flags = (head[at + 1].toInt() and 0xFF) or ((head[at + 2].toInt() and 0xFF) shl 8)
        return when {
            flags and RAR4_PASSWORD != 0 -> ArchiveProblem.PASSWORD
            flags and RAR4_VOLUME != 0 -> ArchiveProblem.UNSUPPORTED
            else -> null
        }
    }

    private const val RAR5_MAIN = 1
    private const val RAR5_ENCRYPTION = 4
    private const val RAR5_HAS_EXTRA = 0x01
    private const val RAR5_VOLUME = 0x01
    private const val RAR4_MAIN = 0x73
    private const val RAR4_VOLUME = 0x0001
    private const val RAR4_PASSWORD = 0x0080

    private fun bytesOf(vararg bytes: Int) = ByteArray(bytes.size) { bytes[it].toByte() }

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}
