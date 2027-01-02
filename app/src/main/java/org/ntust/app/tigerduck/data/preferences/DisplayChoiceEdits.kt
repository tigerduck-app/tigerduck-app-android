package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import com.google.gson.Gson
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection

// What the phone shows of the display choices, put in one edit of AppPreferences' file with what goes
// with it there; AppPreferences.reloadDisplayChoices then shows it. An edit by the user goes through
// DisplayEdits, which stamps it.

internal fun SharedPreferences.Editor.putSwitch(switch: ClassTableSwitch, on: Boolean) {
    putBoolean(switch.stored, on)
}

internal fun SharedPreferences.Editor.putSections(sections: List<HomeSection>) {
    putString("homeSections", Gson().toJson(sections))
}

internal fun SharedPreferences.Editor.putTabs(tabs: List<AppFeature>) {
    putString("configuredTabs", Gson().toJson(tabs.map { it.id }))
}

/** All of them back to what every install starts with. */
internal fun SharedPreferences.Editor.removeDisplayChoices() {
    ClassTableSwitch.entries.forEach { remove(it.stored) }
    remove("homeSections")
    remove("configuredTabs")
}
