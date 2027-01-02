package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.notify.MailMuteRule
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.rememberEditorClose

/**
 * The add or edit sheet of one rule: the field and the operator to pick, and the value to type. Closed with
 * changes, by Cancel, Back or a tap outside, it asks first ([rememberEditorClose]).
 */
@Composable
internal fun MuteRuleDialog(
    rule: MailMuteRule,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (MailMuteRule) -> Unit,
    onDelete: () -> Unit,
) {
    var field by rememberSaveable(rule.id) { mutableStateOf(rule.field) }
    var op by rememberSaveable(rule.id) { mutableStateOf(rule.op) }
    var value by rememberSaveable(rule.id) { mutableStateOf(rule.value) }
    val edited = rule.copy(field = field, op = op, value = value.trim())
    val close = rememberEditorClose(hasChanges = edited != rule, onDismiss)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (isNew) R.string.school_mail_filter_add else R.string.school_mail_filter_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MuteChoice(MailMuteRule.Field.entries, field, { it.labelRes }, { field = it }, Modifier.weight(1f))
                    MuteChoice(MailMuteRule.Operator.entries, op, { it.labelRes }, { op = it }, Modifier.weight(1f))
                }
                TigerDuckTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(field.labelRes)) },
                    singleLine = true, shape = FieldShape,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(edited) },
                enabled = value.isNotBlank(),
            ) { Text(stringResource(if (isNew) R.string.action_add else R.string.action_done)) }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.school_mail_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> MuteChoice(
    options: List<T>,
    selected: T,
    labelRes: (T) -> Int,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        TigerDuckTextField(
            value = stringResource(labelRes(selected)),
            onValueChange = {},
            readOnly = true,
            singleLine = true, shape = FieldShape,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes(option))) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

internal val MailMuteRule.Field.labelRes: Int
    get() = when (this) {
        MailMuteRule.Field.FROM -> R.string.school_mail_filter_field_from
        MailMuteRule.Field.TO_OR_CC -> R.string.school_mail_filter_field_to_cc
        MailMuteRule.Field.SUBJECT -> R.string.school_mail_filter_field_subject
    }

internal val MailMuteRule.Operator.labelRes: Int
    get() = when (this) {
        MailMuteRule.Operator.CONTAINS -> R.string.school_mail_filter_op_contains
        MailMuteRule.Operator.IS -> R.string.school_mail_filter_op_is
    }
