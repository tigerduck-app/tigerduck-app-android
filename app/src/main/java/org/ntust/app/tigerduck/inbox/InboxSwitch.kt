package org.ntust.app.tigerduck.inbox

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Settings' Course notifications: whether the notifications page's news is told. This phone's own, on until turned off. */
@Singleton
class InboxSwitch @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("inbox_settings", Context.MODE_PRIVATE)
    private val _isOn by lazy { MutableStateFlow(prefs.getBoolean("tellsNews", true)) }

    val isOn: StateFlow<Boolean> get() = _isOn.asStateFlow()

    fun set(value: Boolean) {
        _isOn.value = value
        prefs.edit().putBoolean("tellsNews", value).apply()
    }
}
