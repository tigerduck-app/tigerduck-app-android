package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.File
import java.time.LocalDateTime

/** What the camera made for one mail, photos and scans, in [cache]'s attachment folders until its composer closes; a held send has copies of its own. */
internal class ComposeCaptures(private val cache: MailCache) {
    private val slots = mutableListOf<File>()
    private var closed = false

    /** The scanner on its way, kept here so that a page made anew goes on with it. */
    val scanner = ScannerOpening()

    fun newPhoto(): File = newFile("IMG_" + PHOTO_NAME_TIME.format(LocalDateTime.now()) + ".jpg")

    /** The scan the scanner left in [file], as [name] in a folder of this mail's. [file] is gone after, also when this fails. */
    fun takeScan(file: File, name: String): File = try {
        newFile(name).also { if (!file.renameTo(it)) file.copyTo(it) }
    } finally {
        file.delete()
    }

    @Synchronized
    private fun newFile(name: String): File {
        check(!closed) { "the composer has closed" }
        return File(cache.newAttachmentSlot().also { slots += it }, name)
    }

    @Synchronized
    fun delete() {
        closed = true
        slots.forEach {
            it.deleteRecursively()
            cache.releaseAttachmentSlot(it)
        }
    }
}

/** Whether the document scanner is being opened, and how much of it is [downloaded] while it downloads, null while it does not. */
internal class ScannerOpening {
    var isOn by mutableStateOf(false)
        private set
    var downloaded by mutableStateOf<Float?>(null)
        private set

    fun begin() { isOn = true }

    fun downloading(part: Float) { if (isOn) downloaded = part }

    fun end() {
        isOn = false
        downloaded = null
    }
}
