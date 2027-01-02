package org.ntust.app.tigerduck.files.rar

import org.ntust.app.tigerduck.files.ArchiveProblem
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream

/** One thing the process that reads a RAR archive says of it. */
internal sealed interface RarFrame {
    /** An entry of the archive: one after another in a listing, or the one asked for, before its bytes. */
    class Entry(val entry: RarEntry) : RarFrame

    /** The next bytes of the entry asked for. */
    class Bytes(val bytes: ByteArray) : RarFrame

    /** Nothing new, but that it gets on, where it would be silent for long. */
    data object GettingOn : RarFrame

    /** All of it was said: an answer that stops without this one was cut short. */
    data object End : RarFrame

    /** Nothing more can be read, for [problem]; [detail] is the decoder's own word on it. */
    class Problem(val problem: ArchiveProblem, val detail: String) : RarFrame
}

/**
 * How the process that reads a RAR archive tells the app what it found, over a pipe: a byte for the
 * kind of [RarFrame], then what it holds. Whatever reads the archive may have been taken over by
 * it, so the app's side ([read]) takes nothing larger than an archive could hold.
 */
internal object RarFrames {
    private const val ENTRY = 1
    private const val BYTES = 2
    private const val END = 3
    private const val PROBLEM = 4
    private const val GETTING_ON = 5

    /** Twice what RAR 5 lets a name have, and as long as Android's own paths may be. */
    private const val MAX_NAME_BYTES = 4 shl 10

    /** The most of a file's bytes in one frame. */
    const val MAX_BYTES = 64 shl 10

    private const val MAX_DETAIL_CHARS = 200

    class Writer(out: OutputStream) {
        /** Written out once per frame, so each arrives as it is said. */
        private val out = DataOutputStream(out.buffered())

        fun entry(entry: RarEntry) {
            out.writeByte(ENTRY)
            out.writeInt(entry.name.size)
            out.write(entry.name)
            out.writeByte(entry.kind.ordinal)
            out.writeBoolean(entry.encrypted)
            out.writeLong(entry.size ?: -1)
            out.writeLong(entry.modifiedSeconds ?: -1)
            out.flush()
        }

        fun bytes(bytes: ByteArray, count: Int) {
            out.writeByte(BYTES)
            out.writeInt(count)
            out.write(bytes, 0, count)
            out.flush()
        }

        fun gettingOn() {
            out.writeByte(GETTING_ON)
            out.flush()
        }

        fun end() {
            out.writeByte(END)
            out.flush()
        }

        fun problem(problem: ArchiveProblem, detail: String?) {
            out.writeByte(PROBLEM)
            out.writeByte(problem.ordinal)
            out.writeUTF(detail.orEmpty().take(MAX_DETAIL_CHARS))
            out.flush()
        }
    }

    /** The next frame of [input], an [IOException] when it is none, or when nothing more comes. */
    fun read(input: DataInputStream): RarFrame = when (val kind = input.read()) {
        -1 -> throw EOFException("The process reading the archive ended")
        ENTRY -> RarFrame.Entry(
            RarEntry(
                name = bytes(input, MAX_NAME_BYTES),
                kind = one(RarEntryKind.entries, input.readUnsignedByte()),
                encrypted = input.readBoolean(),
                size = input.readLong().takeIf { it >= 0 },
                modifiedSeconds = input.readLong().takeIf { it >= 0 },
            ),
        )
        BYTES -> RarFrame.Bytes(bytes(input, MAX_BYTES))
        GETTING_ON -> RarFrame.GettingOn
        END -> RarFrame.End
        PROBLEM -> RarFrame.Problem(
            one(ArchiveProblem.entries, input.readUnsignedByte()),
            // Shown on the page, so nothing but plain text of it.
            input.readUTF().filter { it in ' '..'~' }.take(MAX_DETAIL_CHARS),
        )
        else -> throw IOException("No frame: $kind")
    }

    private fun bytes(input: DataInputStream, most: Int): ByteArray {
        val count = input.readInt()
        if (count !in 0..most) throw IOException("A frame of $count bytes")
        return ByteArray(count).also(input::readFully)
    }

    private fun <T> one(of: List<T>, ordinal: Int): T = of.getOrNull(ordinal) ?: throw IOException("No such kind: $ordinal")
}
