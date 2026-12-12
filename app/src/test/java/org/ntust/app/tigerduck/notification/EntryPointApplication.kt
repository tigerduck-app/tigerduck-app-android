package org.ntust.app.tigerduck.notification

import android.app.Application
import dagger.hilt.internal.GeneratedComponentManager

/**
 * A stand-in for the Hilt application, which hands a receiver its
 * dependencies the way EntryPointAccessors asks for them.
 */
class EntryPointApplication : Application(), GeneratedComponentManager<Any> {
    lateinit var component: Any
    override fun generatedComponent(): Any = component
}
