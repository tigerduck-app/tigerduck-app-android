package org.ntust.app.tigerduck.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.StringRes

/** Opens the picker, or says [otherwise] on a phone with no app to answer it: one whose files app is off or removed. */
internal fun <I> ActivityResultLauncher<I>.launchOrSay(context: Context, input: I, @StringRes otherwise: Int) {
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, otherwise, Toast.LENGTH_SHORT).show()
    }
}
