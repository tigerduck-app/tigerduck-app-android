package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.util.replaceIosArg

/**
 * The nickname of someone else's class table, edited from [person]'s own, for the class table's ⋮
 * and the Class tables list alike (iOS ShownPersonModel). A nickname that is the default one, the
 * school's name for a pen pal or else the student ID, starts blank with the default as the field's
 * placeholder, and a blank one saves the default.
 */
@Composable
internal fun ImportedPersonRenameDialog(person: ImportedPerson, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    val placeholder = person.defaultNickname
    var draft by rememberSaveable(person.id) { mutableStateOf(if (person.nickname == placeholder) "" else person.nickname) }
    NicknameDialog(
        draft = draft,
        onDraft = { draft = it },
        placeholder = placeholder,
        // The store keeps no blank nickname, so one with no default to stand for it can't be saved.
        canSave = draft.isNotBlank() || placeholder.isNotBlank(),
        onSave = { onRename(draft.trim().ifEmpty { placeholder }) },
        onDismiss = onDismiss,
    )
}

/**
 * The student's own nickname, which names their class table wherever it is named, edited from
 * [nickname] with the [studentId] it stands in for as the placeholder (iOS ClassTableListView). A
 * blank one names the class table by the student ID again.
 */
@Composable
internal fun OwnNicknameDialog(nickname: String, studentId: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(nickname) }
    NicknameDialog(draft, { draft = it }, studentId, canSave = true, onSave = { onSave(draft.trim()) }, onDismiss = onDismiss)
}

/** A rename, its field focused, with [placeholder] shown while it is empty. */
@Composable
private fun NicknameDialog(
    draft: String,
    onDraft: (String) -> Unit,
    placeholder: String,
    canSave: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.class_table_rename_title),
        confirmText = stringResource(R.string.action_save),
        confirmEnabled = canSave,
        onConfirm = onSave,
        dismissText = stringResource(R.string.action_cancel),
    ) {
        TigerDuckTextField(
            value = draft,
            onValueChange = onDraft,
            label = { Text(stringResource(R.string.class_table_nickname)) },
            placeholder = placeholder.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            singleLine = true, shape = FieldShape, cursorAtEnd = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSave) onSave() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        // As an alert's field is on the iPhone, so the placeholder shows from the start.
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

/**
 * Asks before [person]'s class table is removed, for the class table's ⋮ and the Class tables list
 * alike: 移除課表「name」？ with Remove, as iOS (tigerduck-app#1216).
 */
@Composable
internal fun ImportedPersonDeleteDialog(person: ImportedPerson, onDelete: () -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.class_table_remove_confirm).replaceIosArg(1, person.nickname),
        confirmText = stringResource(R.string.action_remove),
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        onConfirm = onDelete,
        dismissText = stringResource(R.string.action_cancel),
    )
}
