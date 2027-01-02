package org.ntust.app.tigerduck.util

import android.app.Application
import android.content.BroadcastReceiver
import org.robolectric.Shadows.shadowOf

/**
 * Gives the [T] the manifest declares, as a broadcast reaches it, what [set] does: Hilt, which does
 * that in the app, has nothing to take it from under a plain [Application].
 */
internal inline fun <reified T : BroadcastReceiver> Application.manifestReceiver(set: T.() -> Unit) {
    // Hilt's own superclass, where the build puts it in, asks by this field and only once.
    val injected = generateSequence<Class<*>>(T::class.java) { it.superclass }
        .firstNotNullOfOrNull { type -> type.declaredFields.firstOrNull { it.name == "injected" } }
        ?.apply { isAccessible = true }
    // One for each of its intent filters.
    val receivers = shadowOf(this).registeredReceivers.mapNotNull { it.broadcastReceiver as? T }
    check(receivers.isNotEmpty()) { "the manifest has no ${T::class.java.simpleName}" }
    receivers.forEach {
        it.set()
        injected?.setBoolean(it, true)
    }
}
