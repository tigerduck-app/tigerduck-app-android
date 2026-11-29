package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.OutlinedAccountIdField
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.usesStandardKeyboard
import org.ntust.app.tigerduck.ui.component.hardwareKeyboardInUse
import org.ntust.app.tigerduck.ui.component.rememberStandardKeyboardChoice
import org.ntust.app.tigerduck.ui.component.PasswordTrailingIcons
import org.ntust.app.tigerduck.ui.component.SecureScreen

/**
 * What a sign-in field shows: what the user has put in it, or the prefill while they have
 * put nothing in it at all.
 *
 * [typed] is null until the field is edited, and that is what makes "only ever fill an
 * empty field" exact rather than approximate. A field the user *cleared* holds `""`, not
 * null, so nothing comes back into it; and a prefill that changes while the form is up —
 * signing in to the NTUST account in another screen, say — cannot land on top of a
 * correction already typed here.
 */
internal fun signInFieldValue(typed: String?, prefill: String): String = typed ?: prefill

/**
 * Login prompt rendered as a custom Dialog wrapping a Material 3 Surface so the
 * dialog body can consume `imePadding()` and slide its inputs above the soft
 * keyboard. The visual style (rounded shape, container color, tonal elevation)
 * mirrors AlertDialog so the popup still matches the class-detail popup style
 * used elsewhere in the app.
 */
@Composable
fun LoginSheet(
    title: String,
    subtitle: String? = null,
    usernamePlaceholder: String,
    passwordPlaceholder: String,
    initialUsername: String = "",
    /**
     * What the password field starts from, for a caller that has something to offer — the
     * School Mail sign-in does, from the stored NTUST account. Never submitted for the user
     * and never laid on top of anything typed; see [signInFieldValue].
     */
    initialPassword: String = "",
    uppercaseInput: Boolean = false,
    /**
     * False to keep the account at [initialUsername]: signing in again as the stored account,
     * where another student ID would first need that account signed out, in Settings.
     */
    usernameEditable: Boolean = true,
    isLoggingIn: Boolean,
    loginError: String?,
    onLogin: (String, String) -> Unit,
    onDismiss: () -> Unit,
    /** Rendered under the subtitle, e.g. School Mail's "Forgot your password?" link. */
    footer: (@Composable () -> Unit)? = null,
) {
    // Null until the field is edited, so a prefill only ever reaches an untouched field —
    // see [signInFieldValue]. `rememberSaveable` keeps an edit across a rotation, which is
    // exactly what must not be overwritten.
    var typedUsername by rememberSaveable { mutableStateOf<String?>(null) }
    var typedPassword by rememberSaveable { mutableStateOf<String?>(null) }
    val username = signInFieldValue(typedUsername, initialUsername)
    val password = signInFieldValue(typedPassword, initialPassword)
    // Visibility toggle is intentionally NOT persisted across config changes —
    // a rotation should snap the password back to hidden so a shoulder-surf
    // window doesn't survive a screen flip.
    var passwordVisible by remember { mutableStateOf(false) }
    // Hoisted out of `OutlinedAccountIdField` so the toggle UI can sit
    // inline in the action row instead of as a floating popup chip — the
    // popup approach got fiddly inside Compose `Dialog` (IME insets,
    // window-z ordering, position math).
    // Null until the user taps the toggle; see [usesStandardKeyboard].
    var standardKeyboardChoice by rememberStandardKeyboardChoice()
    val useStandardKeyboard = usesStandardKeyboard(standardKeyboardChoice, hardwareKeyboardInUse())

    val passwordFocusRequester = remember { FocusRequester() }
    val usernameFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val canSubmit = username.isNotBlank() && password.isNotBlank() && !isLoggingIn

    fun submit() {
        if (!canSubmit) return
        keyboardController?.hide()
        onLogin(username.trim(), password)
    }

    LaunchedEffect(Unit) {
        // With both fields already filled there is nothing to type, so nothing takes focus
        // and the keyboard stays down rather than opening over a completed form.
        when {
            username.isBlank() -> usernameFocusRequester.requestFocus()
            password.isBlank() -> passwordFocusRequester.requestFocus()
            else -> Unit
        }
    }

    Dialog(
        onDismissRequest = { if (!isLoggingIn) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier
                .widthIn(min = 280.dp, max = 560.dp)
                .padding(horizontal = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Block screenshots / screen-recording of THIS dialog's window
                // while the password is revealed as plaintext (issue #88). The
                // dialog has its own window, so FLAG_SECURE on the Activity
                // window behind it would not cover this content.
                SecureScreen(secure = passwordVisible)
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedAccountIdField(
                        value = username,
                        onValueChange = { raw ->
                            val stripped = raw.filter { ch -> !ch.isWhitespace() }
                            typedUsername = if (uppercaseInput) stripped.uppercase() else stripped
                        },
                        label = usernamePlaceholder,
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                        onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                        enabled = !isLoggingIn && usernameEditable,
                        autofillHint = android.view.View.AUTOFILL_HINT_USERNAME,
                        useStandardKeyboardOverride = useStandardKeyboard,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(usernameFocusRequester),
                    )
                    TigerDuckTextField(
                        value = password,
                        onValueChange = { typedPassword = it },
                        label = { Text(passwordPlaceholder) },
                        singleLine = true, shape = FieldShape,
                        visualTransformation = if (passwordVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        trailingIcon = if (!isLoggingIn) {
                            {
                                PasswordTrailingIcons(
                                    password = password,
                                    passwordVisible = passwordVisible,
                                    onClear = { typedPassword = ""; passwordVisible = false },
                                    onToggleVisibility = { passwordVisible = !passwordVisible },
                                )
                            }
                        } else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(passwordFocusRequester)
                            .semantics { contentType = ContentType.Password },
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                        enabled = !isLoggingIn,
                    )

                    if (subtitle != null) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                Icons.Filled.Info,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    footer?.invoke()

                    if (loginError != null) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {
                                    liveRegion = LiveRegionMode.Assertive
                                },
                        ) {
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                loginError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                // The keyboard is for the student ID field, which a fixed account leaves alone.
                if (usernameEditable) {
                    FilterChip(
                        selected = useStandardKeyboard,
                        onClick = { standardKeyboardChoice = !useStandardKeyboard },
                        // Icon goes inside the label slot so the chip's content
                        // can be centered as a unit (the leadingIcon slot pins
                        // its child to the chip's start edge, which leaves the
                        // text floating off-center when the chip is full-width).
                        label = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Keyboard,
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.account_id_use_standard_keyboard))
                            }
                        },
                        enabled = !isLoggingIn,
                        modifier = Modifier.fillMaxWidth(),
                        // Match the floating chip used in onboarding / library so
                        // the highlight reads consistently across the app:
                        // unselected sits on `surfaceContainerHigh`, selected
                        // fills with `primary` on `onPrimary` content. The icon
                        // tint comes from `LocalContentColor`, which the chip
                        // sets to label/selectedLabel — so it follows along
                        // without an explicit `tint` argument.
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, enabled = !isLoggingIn) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { submit() },
                        enabled = canSubmit,
                    ) {
                        if (isLoggingIn) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.action_sign_in))
                    }
                }
            }
        }
    }
}
