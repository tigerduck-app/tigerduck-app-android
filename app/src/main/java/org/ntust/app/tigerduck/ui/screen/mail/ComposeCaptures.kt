package org.ntust.app.tigerduck.ui.screen.mail

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.File
import java.time.LocalDateTime

/** What the camera made for one mail, photos and scans, in [cache]'s attachment folders until its composer closes; a held send has copies of its own. */
internal class ComposeCaptures(
    private val cache: MailCache,
    /** The composer's, which says whether the scanner was opened for it: one made anew once the system ended the app under the scanner takes that scan. */
    private val saved: SavedStateHandle,
    private val io: CoroutineDispatcher,
    /** Whether a file may still join the mail: not one on its way out or closing, nor one whose student has left. */
    private val takesFiles: () -> Boolean,
) {
    private val slots = mutableListOf<File>()
    @Volatile private var closed = false

    /** The scanner on its way, kept here so that a page made anew goes on with it. */
    val scanner = ScannerOpening()

    /** What [cache] keeps the scanner's folder for while this mail waits for a scan. */
    private val scan = Any()

    /**
     * Where the scan waited for goes, made as the scanner opens. A sign-out deletes it, also while
     * the system has ended the app under the scanner: a scan that finds it gone is not for whoever
     * is signed in by then.
     */
    private var scanFolder: File? = saved.get<String>(SCANNING)?.let(cache::attachmentSlot)

    init {
        scanFolder?.let { slots += it; cache.awaitScan(scan) } ?: sweepScans()
    }

    val mayScan: Boolean get() = !closed && takesFiles()

    /** Whether the scan waited for may still join the mail. */
    val takesScan: Boolean get() = mayScan && scanFolder?.isDirectory == true

    fun newPhoto(): File = newFile("IMG_" + PHOTO_NAME_TIME.format(LocalDateTime.now()) + ".jpg")

    /** The scanner opens for this mail, until [scannerClosed]. */
    @Synchronized
    fun scannerOpens() {
        val folder = cache.newAttachmentSlot().also { slots += it }
        scanFolder = folder
        saved[SCANNING] = folder.name
        cache.awaitScan(scan)
    }

    /** The scanner has closed, and [takeScan] has had what it made. */
    @Synchronized
    fun scannerClosed() {
        saved.remove<String>(SCANNING)
        scanFolder?.takeIf { it.list().isNullOrEmpty() }?.let { slots -= it; deleteSlot(it) }
        scanFolder = null
        cache.scanEnded(scan)
        sweepScans()
    }

    /** The scan the scanner left in [file], as [name] in its folder; null when it is not there, or not [takesScan]. [file] is gone after. */
    @Synchronized
    fun takeScan(file: File, name: String): File? = cache.takeScanIf(file, scanFolder?.let { File(it, name) }) { takesScan }

    /** Deletes those of [uris] that are photos or scans of this mail's own: refused, nothing opens them any more. */
    fun discard(uris: List<Uri?>) {
        // The provider's addresses end in the file's folder, named at random, and its name.
        val folders = uris.mapNotNull { it?.pathSegments?.dropLast(1)?.lastOrNull() }.toSet()
        if (folders.isNotEmpty()) CoroutineScope(io).launch { discardFolders(folders) }
    }

    @Synchronized
    private fun discardFolders(names: Set<String>) {
        val refused = slots.filter { it.name in names }
        slots -= refused.toSet()
        refused.forEach(::deleteSlot)
    }

    private fun deleteSlot(slot: File) {
        slot.deleteRecursively()
        cache.releaseAttachmentSlot(slot)
    }

    private fun sweepScans() {
        CoroutineScope(io).launch { cache.sweepScans() }
    }

    @Synchronized
    private fun newFile(name: String): File {
        check(!closed) { "the composer has closed" }
        return File(cache.newAttachmentSlot().also { slots += it }, name)
    }

    @Synchronized
    fun delete() {
        closed = true
        slots.forEach(::deleteSlot)
        cache.scanEnded(scan)
        cache.sweepScans()
    }

    private companion object {
        /** In the composer's saved state while the scanner is open for it: the name of [scanFolder]. */
        const val SCANNING = "scanning"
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
