package org.ntust.app.tigerduck.ui.screen.home.snow

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display

/**
 * The phone's tilt toward the ground across the screen ([Snow.screenTilt]), which turns the fall's
 * gravity, as the iPhone's `CMMotionManager` gravity: from the gravity sensor, else the rotation
 * vector, read 30 times a second, and none on a phone with neither. The screen's turn is read as it
 * changes, so a landscape phone flipped over turns it the right way. Readings come on the main
 * thread.
 *
 * Listens only between [start] and [stop], which the fall calls as the app starts and stops.
 */
internal class TiltSensor(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val sensor: Sensor? = sensors?.let { it.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: it.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    private val rotation = FloatArray(9)
    private var display: Display? = null
    private var quarterTurns = 0

    /** The latest tilt, radians toward the right; 0 before the first reading and without a sensor. */
    var tilt = 0f
        private set

    private val turned = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            val shown = display ?: return
            if (displayId == shown.displayId) quarterTurns = shown.rotation
        }

        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    /** Starts listening, with the screen on [display] for its turn. */
    fun start(display: Display?) {
        this.display = display
        quarterTurns = display?.rotation ?: 0
        tilt = 0f
        val sensor = sensor ?: return
        sensors?.registerListener(this, sensor, SAMPLING_MICROS)
        displays?.registerDisplayListener(turned, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        sensors?.unregisterListener(this)
        displays?.unregisterDisplayListener(turned)
        display = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        tilt = if (event.sensor.type == Sensor.TYPE_GRAVITY) {
            Snow.screenTilt(values[0], values[1], values[2], quarterTurns)
        } else {
            // Up in the device's axes is the rotation matrix's last row.
            SensorManager.getRotationMatrixFromVector(rotation, values)
            Snow.screenTilt(rotation[6], rotation[7], rotation[8], quarterTurns)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        /** 30 readings a second, as the iPhone's 1/30 s device motion. */
        const val SAMPLING_MICROS = 33_333
    }
}
