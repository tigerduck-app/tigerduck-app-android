package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.mime.TextCleaning
import org.ntust.app.tigerduck.mail.model.MailAddress

/**
 * Lists the phone's contacts by email address in the contacts app itself, which grants the app
 * the one row picked: no contacts permission is asked for.
 */
internal object PickEmailAddress : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent = Intent(Intent.ACTION_PICK).setType(Email.CONTENT_TYPE)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

/**
 * Opens the contacts and hands [onPicked] the one chosen, read on [io]. [onReading] hears true once
 * one is chosen and false once all of them are handed over, [onUnread] of one that could not be read.
 */
@Composable
internal fun rememberContactPicker(
    io: CoroutineDispatcher,
    onReading: (Boolean) -> Unit,
    onUnread: () -> Unit,
    onPicked: (MailAddress) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    // Every one picked, as text until it is read in its turn: a rotation meanwhile only reads it again.
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val latestOnPicked by rememberUpdatedState(onPicked)
    val latestOnReading by rememberUpdatedState(onReading)
    val latestOnUnread by rememberUpdatedState(onUnread)
    fun failed() = Toast.makeText(context, R.string.school_mail_error_generic, Toast.LENGTH_SHORT).show()
    val launcher = rememberLauncherForActivityResult(PickEmailAddress) { uri ->
        if (uri != null) {
            latestOnReading(true)
            picked = picked + uri.toString()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val next = snapshotFlow { picked.firstOrNull() }.filterNotNull().first()
            // Told again after the app was ended, when the view model is a new one.
            latestOnReading(true)
            val contact = withContext(io) { runCatching { context.contentResolver.emailContact(Uri.parse(next)) }.getOrNull() }
            picked = picked.drop(1)
            if (contact != null) {
                latestOnPicked(contact)
            } else {
                failed()
                latestOnUnread()
            }
            if (picked.isEmpty()) latestOnReading(false)
        }
    }
    // A phone may have no contacts app.
    return { runCatching { launcher.launch(Unit) }.onFailure { failed() } }
}

private fun ContentResolver.emailContact(uri: Uri): MailAddress? =
    query(uri, arrayOf(Email.ADDRESS, Email.DISPLAY_NAME_PRIMARY), null, null, null)?.use { row ->
        if (!row.moveToFirst()) return@use null
        val address = row.getString(0)?.trim().orEmpty()
        // A contact with no name of its own is named by its address.
        val name = TextCleaning.clean(row.getString(1)).trim().takeIf { it.isNotEmpty() && !it.equals(address, ignoreCase = true) }
        address.takeIf { it.isNotEmpty() }?.let { MailAddress(name, it) }
    }
