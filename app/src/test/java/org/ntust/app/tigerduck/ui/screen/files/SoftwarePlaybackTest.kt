package org.ntust.app.tigerduck.ui.screen.files

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the file viewer turns from the phone's decoders to its own. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SoftwarePlaybackTest {

    private fun error(code: Int) = PlaybackException("", null, code)

    private fun track(mime: String, support: Int) =
        Tracks.Group(TrackGroup(Format.Builder().setSampleMimeType(mime).build()), false, intArrayOf(support), booleanArrayOf(false))

    @Test
    fun `a decoder that refuses the file or fails in it, and a container the player cannot open, turn to software`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            // A decoder that dies while the player is still setting it up.
            PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        )) {
            assertTrue(PlaybackException.getErrorCodeName(code), SoftwarePlayback.takesOver(error(code)))
        }
    }

    @Test
    fun `a file that cannot be read does not`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )) {
            assertFalse(PlaybackException.getErrorCodeName(code), SoftwarePlayback.takesOver(error(code)))
        }
    }

    @Test
    fun `a picture or a sound with no decoder at all, which the player leaves out without an error, turns to software`() {
        val sound = track(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED)
        val noDecoder = track(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE)

        assertTrue(SoftwarePlayback.takesOver(Tracks(listOf(noDecoder, sound))))
        assertTrue(SoftwarePlayback.takesOver(Tracks(listOf(track(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED), track(MimeTypes.AUDIO_AC3, C.FORMAT_UNSUPPORTED_SUBTYPE)))))
    }

    @Test
    fun `a file the phone plays in part is told from one it plays nothing of`() {
        val picture = track(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED)
        val noPicture = track(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE)
        val sound = track(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED)
        val noSound = track(MimeTypes.AUDIO_AC3, C.FORMAT_UNSUPPORTED_SUBTYPE)

        assertTrue(SoftwarePlayback.playsPartly(Tracks(listOf(picture, noSound))))
        assertTrue(SoftwarePlayback.playsPartly(Tracks(listOf(noPicture, sound))))
        assertFalse(SoftwarePlayback.playsPartly(Tracks(listOf(noPicture, noSound))))
        assertFalse(SoftwarePlayback.playsPartly(Tracks(listOf(noSound))))
    }

    @Test
    fun `a file whose picture and sound have a decoder does not, whatever else is in it`() {
        val picture = track(MimeTypes.VIDEO_H265, C.FORMAT_HANDLED)
        // As an iPhone records spatial audio: a second sound beside the AAC one.
        val sounds = listOf(track(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED), track("audio/apac", C.FORMAT_UNSUPPORTED_SUBTYPE))

        assertFalse(SoftwarePlayback.takesOver(Tracks(listOf(picture) + sounds)))
        // Beyond what the decoder declares: the player tries it, and says so if it fails.
        assertFalse(SoftwarePlayback.takesOver(Tracks(listOf(track(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES)))))
        assertFalse(SoftwarePlayback.takesOver(Tracks.EMPTY))
    }

    @Test
    fun `a library that does not load is no software decoder, and nothing worse`() {
        val asked = mutableListOf<String>()

        // libVLC ends the app over any of these it cannot load.
        for (missing in listOf("c++_shared", "vlc", "vlcjni")) {
            assertFalse(SoftwarePlayback.loads { asked += it; if (it == missing) throw UnsatisfiedLinkError(it) })
            assertEquals(missing, asked.last())
        }
        assertTrue(SoftwarePlayback.loads { })
    }

    @Test
    fun `a decoder that comes while the app runs is found, and then not loaded again`() {
        var there = false
        var tries = 0
        val libraries = SoftwarePlayback.Libraries { tries++; if (!there) throw UnsatisfiedLinkError(it) }
        assertFalse(libraries.loaded)

        there = true
        assertTrue(libraries.loaded)
        val afterLoading = tries
        assertTrue(libraries.loaded)
        assertEquals(afterLoading, tries)
    }

    @Test
    fun `a decoder Play can bring is offered on ARM only, and none where there is no store`() {
        val store = FakeDecoderInstaller()

        // None loads on the JVM: what is left is the store's.
        assertTrue(SoftwarePlayback.reachable(store, arrayOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertTrue(SoftwarePlayback.reachable(store, arrayOf("armeabi-v7a", "armeabi")))
        // An x86 emulator names ARM too, which it translates; the app runs as x86 there.
        assertFalse(SoftwarePlayback.reachable(store, arrayOf("x86_64", "arm64-v8a")))
        assertFalse(SoftwarePlayback.reachable(DecoderInstaller.None, arrayOf("arm64-v8a")))
    }

    @Test
    fun `the developer's line says which decoders play the file, and whether they are the phone's hardware`() {
        val hardware = setOf("c2.exynos.hevc.decoder")

        assertEquals(
            "Video: hardware (c2.exynos.hevc.decoder)\nSound: software (c2.android.aac.decoder)",
            DecodersInUse(video = "c2.exynos.hevc.decoder", sound = "c2.android.aac.decoder").describe(hardware::contains),
        )
        assertEquals("Sound: software (c2.android.mp3.decoder)", DecodersInUse(sound = "c2.android.mp3.decoder").describe(hardware::contains))
        assertEquals("Software (libVLC)", DecodersInUse.LIBVLC.describe(hardware::contains))
        assertEquals("No decoder yet", DecodersInUse().describe(hardware::contains))
    }

    @Test
    fun `only a developer's sample has that line`() {
        assertTrue(DecodersInUse.shownFor(android.net.Uri.parse("content://org.ntust.app.tigerduck.fileprovider/viewer_samples/bundled/h264.mp4")))
        assertFalse(DecodersInUse.shownFor(android.net.Uri.parse("content://org.ntust.app.tigerduck.fileprovider/moodle/viewer_samples/h264.mp4")))
    }

    @Test
    fun `an upright video is as tall as it is recorded wide`() {
        assertEquals(1920 to 1080, SoftwarePlayback.shownSize(1920, 1080, 1, 1, orientation = 0))
        assertEquals(1080 to 1920, SoftwarePlayback.shownSize(1920, 1080, 1, 1, orientation = 6))
        assertEquals("not square pixels", 1024 to 576, SoftwarePlayback.shownSize(720, 576, 64, 45, orientation = 0))
        assertEquals("none told", 720 to 576, SoftwarePlayback.shownSize(720, 576, 0, 0, orientation = 0))
    }
}
