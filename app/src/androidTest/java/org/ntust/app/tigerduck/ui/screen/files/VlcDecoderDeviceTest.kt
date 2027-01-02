package org.ntust.app.tigerduck.ui.screen.files

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * libVLC on a device, with a video slow phones decode no picture of in time (4K, 60 a second, 10 bits):
 * whatever it is at, the page goes on.
 */
@RunWith(AndroidJUnit4::class)
class VlcDecoderDeviceTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val video = File(context.cacheDir, "vlc_device_test.mov")
    private val fonts = File(context.getDir("vlc", 0), ".cache/fontconfig")

    @Before
    fun copyVideo() {
        context.assets.open("viewer-samples/hevc-main10-4k60.mov").use { from -> video.outputStream().use(from::copyTo) }
        fonts.deleteRecursively() // as on a phone that never played one
    }

    @After
    fun deleteVideo() = check(video.delete())

    /** What the page waits for as its view goes, comes back and is closed, [after] so long into the video. */
    private fun longestStandstill(after: Long): Long {
        var longest = 0L
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var decoder: VlcDecoder
            lateinit var page: FrameLayout
            lateinit var view: SurfaceView
            scenario.onActivity {
                page = FrameLayout(it)
                it.setContentView(page)
                view = SurfaceView(it)
                page.addView(view, ViewGroup.LayoutParams(MATCH, MATCH))
                decoder = VlcDecoder(it, video.toUri())
                decoder.show(view)
                decoder.open(0, playing = true)
            }
            Thread.sleep(after)
            val over = CountDownLatch(1)
            val watch = thread {
                val main = Handler(Looper.getMainLooper())
                while (over.count > 0) {
                    val asked = SystemClock.uptimeMillis()
                    val answered = CountDownLatch(1)
                    main.post(answered::countDown)
                    answered.await()
                    longest = maxOf(longest, SystemClock.uptimeMillis() - asked)
                    over.await(5, TimeUnit.MILLISECONDS)
                }
            }
            scenario.onActivity { page.removeView(view) }
            scenario.onActivity { page.addView(view) }
            Thread.sleep(300)
            scenario.onActivity { decoder.pause() }
            scenario.onActivity { decoder.seekTo(0) }
            scenario.onActivity { decoder.stop() }
            scenario.onActivity { page.removeView(view) }
            scenario.onActivity { decoder.release() }
            over.countDown()
            watch.join()
        }
        return longest
    }

    @Test
    fun thePageNeverStandsStillForIt() {
        val waits = listOf(100L, 1_000L, 2_500L).associateWith(::longestStandstill)

        assertTrue("stood still, after so long: $waits", waits.values.all { it < LONGEST_MS })
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        /** Well below the seconds it took, and above what a slow phone takes for its own views. */
        const val LONGEST_MS = 700L
    }
}
