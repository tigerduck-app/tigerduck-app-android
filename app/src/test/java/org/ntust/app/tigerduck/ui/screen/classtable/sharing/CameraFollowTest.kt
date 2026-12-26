package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraState
import androidx.camera.core.TorchState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.MutableLiveData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** What the scanner hears of its bound camera: Retry comes up as the camera is lost and goes as it returns, the flashlight's toggle the other way round. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CameraFollowTest {

    private val cameraState = MutableLiveData(CameraState.create(CameraState.Type.OPEN))
    private val torchState = MutableLiveData(TorchState.OFF)
    private val torch = ScannerTorch()
    private var retryShown = false

    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    /** An interface of CameraX's answering by its methods' names; any other call fails the test. */
    private inline fun <reified T> fake(answers: Map<String, Any?>): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            check(method.name in answers) { "${method.name} is not expected" }
            answers[method.name]
        } as T

    private val camera: Camera = fake(
        mapOf(
            "getCameraInfo" to fake<CameraInfo>(
                mapOf("getCameraState" to cameraState, "getTorchState" to torchState, "hasFlashUnit" to true),
            ),
            "getCameraControl" to fake<CameraControl>(mapOf("enableTorch" to null)),
        ),
    )

    private fun lose() {
        cameraState.value = CameraState.create(
            CameraState.Type.CLOSING, CameraState.StateError.create(CameraState.ERROR_CAMERA_DISABLED),
        )
    }

    @Test
    fun `a camera taken away shows Retry and hides the flashlight, until it is back`() {
        camera.follow(owner, torch) { retryShown = it }
        assertFalse(retryShown)
        assertTrue(torch.isAvailable)

        lose()
        assertTrue(retryShown)
        assertFalse(torch.isAvailable)

        cameraState.value = CameraState.create(CameraState.Type.OPENING)
        assertTrue("gone before the camera is back", retryShown)

        cameraState.value = CameraState.create(CameraState.Type.OPEN)
        assertFalse(retryShown)
        assertTrue(torch.isAvailable)
        torchState.value = TorchState.ON
        assertTrue(torch.isOn)
    }

    @Test
    fun `nothing is heard once the page has left the camera`() {
        val leave = camera.follow(owner, torch) { retryShown = it }
        leave()

        lose()

        assertFalse(retryShown)
        assertEquals(false, cameraState.hasObservers() || torchState.hasObservers())
    }
}
