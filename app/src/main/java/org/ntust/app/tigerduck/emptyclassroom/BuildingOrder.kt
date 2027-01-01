package org.ntust.app.tigerduck.emptyclassroom

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The order the user dragged the finder's buildings into, on this device alone, whoever is signed in; empty until they do. */
@Singleton
class BuildingOrder @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("empty_classroom", Context.MODE_PRIVATE)

    var codes: List<String>
        get() = prefs.getString("buildingOrder", null)?.split(",").orEmpty().filter { it.isNotEmpty() }
        set(value) = prefs.edit().putString("buildingOrder", value.joinToString(",")).apply()
}
