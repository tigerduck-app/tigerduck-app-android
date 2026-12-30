package org.ntust.app.tigerduck.ui.screen.files

import android.media.MediaCodecList
import android.net.Uri
import org.ntust.app.tigerduck.debug.ViewerSamples

/**
 * The decoders playing a file, by the names Android gives them. Shown under a file opened from the
 * Developer menu's File viewer samples, and in English, as that menu is.
 */
internal data class DecodersInUse(val video: String? = null, val sound: String? = null, private val libVlc: Boolean = false) {

    fun describe(isHardware: (String) -> Boolean = ::isHardware): String {
        if (libVlc) return "Software (libVLC)"
        fun line(of: String, name: String) = "$of: ${if (isHardware(name)) "hardware" else "software"} ($name)"
        return listOfNotNull(video?.let { line("Video", it) }, sound?.let { line("Sound", it) })
            .joinToString("\n")
            .ifEmpty { "No decoder yet" }
    }

    companion object {
        val LIBVLC = DecodersInUse(libVlc = true)

        fun shownFor(uri: Uri): Boolean = uri.pathSegments.firstOrNull() == ViewerSamples.CACHE_DIR

        private fun isHardware(name: String): Boolean =
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { it.name == name && it.isHardwareAccelerated }
    }
}
