package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.camera.core.CameraState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the scanner offers Retry over its picture, and when it goes on by itself. */
class CameraLostTest {

    private fun state(type: CameraState.Type, error: Int? = null) =
        CameraState.create(type, error?.let(CameraState.StateError::create))

    @Test
    fun `camera access switched off takes the camera away`() {
        assertEquals(true, cameraLost(state(CameraState.Type.CLOSED, CameraState.ERROR_CAMERA_DISABLED)))
        assertEquals(true, cameraLost(state(CameraState.Type.CLOSING, CameraState.ERROR_CAMERA_FATAL_ERROR)))
    }

    @Test
    fun `an open camera is back`() {
        assertEquals(false, cameraLost(state(CameraState.Type.OPEN)))
    }

    @Test
    fun `a camera closed in the background, opening, or held by another app is waited for`() {
        assertNull(cameraLost(state(CameraState.Type.CLOSED)))
        assertNull(cameraLost(state(CameraState.Type.OPENING)))
        assertNull(cameraLost(state(CameraState.Type.PENDING_OPEN, CameraState.ERROR_CAMERA_IN_USE)))
    }
}
