package org.ntust.app.tigerduck.ui.screen.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.MoodleTokenWithheldException
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore
import org.ntust.app.tigerduck.network.moodle.MoodleLaunchToken
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckSecureTextField
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.screen.settings.SignOutLoss

/**
 * Settings › Developer › Moodle backend: points the app's Moodle at a developer's own, such as
 * moodle-selfhost's, from the next start, with the web service token and private token of one of
 * its users, got by signing in on Moodle's own form ([MoodleSignInPage]) or pasted. Save keeps them
 * ([MoodleSiteChange], which signs the school account out on a move) and restarts the app, whose
 * debug provider applies them at start. The page shows the tokens' lengths alone, never their text.
 *
 * Debug builds only: the route is registered inside `AppNavigation`'s `BuildConfig.DEBUG` block, and
 * only the debug source set reads what it keeps. Debug UI in this app is written in English.
 */
@Composable
fun MoodleBackendDebugScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val entry = remember(context) { EntryPointAccessors.fromApplication(context.applicationContext, MoodleBackendEntryPoint::class.java) }
    val change = remember(entry) { entry.moodleSiteChange() }
    val backend = remember(entry) { resolveAnnouncementEndpoint(entry.appPreferences()).url }
    val kept = remember { LocalMoodleStore.load(context) }
    val draft = remember { MoodleBackendDraft(kept ?: MoodleSite.local) }
    val scope = rememberCoroutineScope()
    var signingIn by remember { mutableStateOf<HttpUrl?>(null) }
    var question by remember { mutableStateOf<MoodleQuestion?>(null) }

    fun keep(target: MoodleSite.LocalMoodle?) {
        draft.busy = true
        scope.launch {
            if (!change.apply(target)) {
                draft.busy = false
                draft.error = "Could not keep the setting; nothing changed."
                return@launch
            }
            // The school's sign-out, if one ran, wipes the rest on the application scope: let it.
            withTimeoutOrNull(WIPE_WAIT_MS) { change.awaitSignOut() }
            restartApp(context)
        }
    }

    fun ask(target: MoodleSite.LocalMoodle?) {
        if (!change.asks(target)) return keep(target)
        scope.launch { question = MoodleQuestion(target, change.losses()) }
    }

    PageScaffold(title = "Moodle backend", onBack = onBack) { padding ->
        Column(
            modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MoodleBackendIntro()
            MoodleBackendInUse(kept, backend)
            HorizontalDivider()
            MoodleBackendForm(draft, onSignIn = { draft.origin?.let { signingIn = it } ?: draft.badSite() })
            HorizontalDivider()
            MoodleBackendActions(
                draft,
                canGoBack = kept != null || MoodleSite.local != null,
                onSave = { draft.target()?.let(::ask) },
                onBackToNtust = { ask(null) },
            )
        }
    }
    signingIn?.let { origin ->
        MoodleSignInPage(origin, onDone = { signingIn = null; draft.signedIn(it) }, onCancel = { signingIn = null })
    }
    question?.let { asked -> MoodleSwitchQuestion(asked, onConfirm = { question = null; keep(asked.target) }, onDismiss = { question = null }) }
}

@Composable
private fun MoodleBackendIntro() {
    Text(
        "TigerDuck uses NTUST's Moodle (${MoodleSite.NTUST_HOST}). For testing you can point it at your own Moodle: " +
            "moodle-selfhost (https://github.com/tigerduck-app/moodle-selfhost) runs NTUST's Moodle version in Docker " +
            "with test data (./moodle seed). A self-hosted Moodle has no NTUST SSO: it signs in with Moodle's own login " +
            "form, so the app signs in there differently, with the web service token and private token of one of its users.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "The setting applies from the next start: saving restarts the app. Moving to another site, or to another " +
            "user's token, signs your school account out first and deletes its data on this phone, so NTUST's and " +
            "the local site's records never mix.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MoodleBackendInUse(kept: MoodleSite.LocalMoodle?, backend: String) {
    val inUse = MoodleSite.local
    Text("In use: ${describe(inUse)}", style = MaterialTheme.typography.bodyMedium)
    if (keyOf(kept) != keyOf(inUse)) Text("Kept for the next start: ${describe(kept)}", style = MaterialTheme.typography.bodyMedium)
    Text("TigerDuck backend: $backend", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (MoodleTokenWithheldException.isProduction(backend) && (inUse != null || kept != null)) {
        Text(
            "This is TigerDuck's production backend. While a local Moodle is in use no Moodle token goes there, so " +
                "the backend sign-in and sync stay off. Point Settings › Other settings › API endpoint at a backend of " +
                "your own (a debug build's default is the local one) to use them.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun MoodleBackendForm(draft: MoodleBackendDraft, onSignIn: () -> Unit) {
    TigerDuckTextField(
        value = draft.site,
        onValueChange = { draft.site = it },
        label = { Text("Site address") },
        supportingText = {
            Text(
                "Exactly Moodle's wwwroot, https only, e.g. https://moodle-sam.samloc.org:8443. A LAN name or IP works " +
                    "directly from the emulator, no adb reverse needed; localhost needs adb reverse tcp:8443 tcp:8443 " +
                    "first. Trust a local CA on the device: ./moodle trust android.",
            )
        },
        singleLine = true, shape = FieldShape,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    Text("1. Sign in in the browser", style = MaterialTheme.typography.titleSmall)
    Text(
        "Opens the site's sign-in for the Moodle app in a page of the app's. Sign in on Moodle's own form as a seed " +
            "user who is not an admin: Moodle gives an admin no private token. Your password stays in Moodle's page; " +
            "the app takes only the tokens Moodle hands the Moodle app.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = onSignIn, enabled = !draft.busy) { Text("Sign in in the browser") }
    Text("2. Paste tokens", style = MaterialTheme.typography.titleSmall)
    TigerDuckSecureTextField(
        value = draft.token,
        onValueChange = draft::typeToken,
        label = { Text("Token") },
        supportingText = { Text("${draft.token.length} chars. ./moodle token <user> --private prints \"token privatetoken\": paste that line here.") },
        shape = FieldShape,
        modifier = Modifier.fillMaxWidth(),
    )
    TigerDuckSecureTextField(
        value = draft.privateToken,
        onValueChange = { draft.privateToken = it.trim() },
        label = { Text("Private token") },
        supportingText = { Text("${draft.privateToken.length} chars") },
        shape = FieldShape,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun MoodleBackendActions(draft: MoodleBackendDraft, canGoBack: Boolean, onSave: () -> Unit, onBackToNtust: () -> Unit) {
    draft.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    draft.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    Button(onClick = onSave, enabled = !draft.busy, modifier = Modifier.fillMaxWidth()) { Text("Save and restart") }
    OutlinedButton(onClick = onBackToNtust, enabled = !draft.busy && canGoBack, modifier = Modifier.fillMaxWidth()) {
        Text("Back to NTUST (restart)")
    }
}

@Composable
private fun MoodleSwitchQuestion(asked: MoodleQuestion, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = "Sign out to switch Moodle?",
        message = (
            listOf("Your school account signs out first, and its data on this phone is deleted, so NTUST's and the local site's records never mix.") +
                asked.losses.sortedBy { it.ordinal }.map { stringResource(it.message) }
            ).joinToString("\n"),
        confirmText = "Sign out and restart",
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        onConfirm = onConfirm,
        dismissText = stringResource(R.string.action_cancel),
    )
}

/** What the page holds as it is filled in: kept only by Save, and gone with the page. */
@Stable
private class MoodleBackendDraft(start: MoodleSite.LocalMoodle?) {
    var site by mutableStateOf(start?.let { MoodleSite.originOf(it.origin) } ?: "")
    var token by mutableStateOf("")
    var privateToken by mutableStateOf("")
    var note by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    val origin: HttpUrl? get() = MoodleSite.LocalMoodle.originUrl(site)

    /** The token field, which also takes the token and private token pasted on one line. */
    fun typeToken(text: String) {
        val (first, second) = MoodleLaunchToken.pasted(text)
        if (second == null) token = text.trim() else {
            token = first
            privateToken = second
        }
    }

    fun badSite() = fail("Enter the site's https address: scheme, host and port, with nothing after.")

    /** What Save keeps, or null with the reason shown: an https origin and both tokens. */
    fun target(): MoodleSite.LocalMoodle? {
        val origin = origin ?: return badSite()
        if (token.isBlank() || privateToken.isBlank()) return fail("Both tokens are needed: sign in in the browser, or paste them.")
        return MoodleSite.LocalMoodle(origin, token.trim(), privateToken.trim())
    }

    fun signedIn(launch: MoodleLaunchToken.Launch) {
        when (launch) {
            is MoodleLaunchToken.Launch.Tokens -> {
                token = launch.token
                privateToken = launch.privateToken
                error = null
                note = "Signed in: token ${launch.token.length} chars, private token ${launch.privateToken.length} chars. Save and restart to use them."
            }
            MoodleLaunchToken.Launch.NoPrivateToken -> fail(
                "Moodle gave no private token. It gives none to a site admin, and none without a fresh sign-in: " +
                    "sign in as a seed user who is not an admin. Both tokens are needed.",
            )
            MoodleLaunchToken.Launch.OtherSite -> fail(
                "Moodle signed the token for another address: enter exactly the site's wwwroot (scheme, host and port).",
            )
            MoodleLaunchToken.Launch.Unreadable -> fail("Moodle's answer could not be read.")
        }
    }

    private fun fail(message: String): MoodleSite.LocalMoodle? {
        error = message
        note = null
        return null
    }
}

private class MoodleQuestion(val target: MoodleSite.LocalMoodle?, val losses: Set<SignOutLoss>)

private fun describe(moodle: MoodleSite.LocalMoodle?): String = moodle?.let {
    "${MoodleSite.originOf(it.origin)} (token ${it.token.length} chars, private token ${it.privateToken?.let { p -> "${p.length} chars" } ?: "none"})"
} ?: "NTUST's Moodle (${MoodleSite.NTUST_HOST})"

private fun keyOf(moodle: MoodleSite.LocalMoodle?) = moodle?.let { MoodleSite.originOf(it.origin) to it.token }

/** How long a restart waits for a sign-out's wipe; past it, the next start finishes the wipe. */
private const val WIPE_WAIT_MS = 10_000L

@EntryPoint
@InstallIn(SingletonComponent::class)
private interface MoodleBackendEntryPoint {
    fun appPreferences(): AppPreferences
    fun moodleSiteChange(): MoodleSiteChange
}
