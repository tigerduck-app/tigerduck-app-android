package org.ntust.app.tigerduck.data.preferences

import android.content.Context

/**
 * A full reset the user has still to confirm: the credential store could not be opened and was
 * deleted ([CredentialManager]), so every account is signed out with its data still on the phone.
 * Kept on disk, as that often happens in a process Android started in the background, with nobody
 * there to ask. The reset's wipe of [AppPreferences]' file (`FullReset`) takes it away, last.
 */
internal object FullResetOwed {

    private fun prefs(context: Context) = context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE)

    fun isOwed(context: Context): Boolean = prefs(context).getBoolean("fullResetOwed", false)

    /** On disk when this returns. */
    fun owe(context: Context) {
        val _ = prefs(context).edit().putBoolean("fullResetOwed", true).commit()
    }
}
