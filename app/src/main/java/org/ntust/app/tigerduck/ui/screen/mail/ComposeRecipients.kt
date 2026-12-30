package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.compose.ComposeRules
import org.ntust.app.tigerduck.mail.compose.RecipientSuggestions
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.RecipientSlot
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.UiState

internal fun UiState.recipients(slot: RecipientSlot): RecipientField = when (slot) {
    RecipientSlot.TO -> to
    RecipientSlot.CC -> cc
    RecipientSlot.BCC -> bcc
}

internal fun UiState.withRecipients(slot: RecipientSlot, field: RecipientField): UiState = when (slot) {
    RecipientSlot.TO -> copy(to = field)
    RecipientSlot.CC -> copy(cc = field)
    RecipientSlot.BCC -> copy(bcc = field)
}

/** To, Cc and Bcc as they would be sent, in that order. */
internal fun UiState.parsedRecipients() = listOf(to, cc, bcc).map { ComposeRules.parseRecipients(it.entries) }

/** Whether the mail can go to anyone; without it there is nothing to send. */
internal val UiState.hasRecipient: Boolean
    get() = parsedRecipients().any { it.addresses.isNotEmpty() }

/**
 * Cc and Bcc share one row until it takes the focus, and fold into it again once both are empty
 * and another field ([slot], or null for the subject or the body) takes the focus. Only a field
 * taking it folds them, so putting the keyboard away does not.
 */
internal fun UiState.withFocusOn(slot: RecipientSlot?): UiState {
    val focused = slot == RecipientSlot.CC || slot == RecipientSlot.BCC
    return copy(showCcBcc = focused || usesCcBcc)
}

/** Whether Cc or Bcc names anyone, a contact still being read included. */
internal val UiState.usesCcBcc: Boolean
    get() = cc.entries.isNotEmpty() || bcc.entries.isNotEmpty() ||
        RecipientSlot.CC in contactsReading || RecipientSlot.BCC in contactsReading

/**
 * Who [slot]'s field suggests for what is being typed in it, leaving out anyone a bubble of the
 * mail already names. Not what is being typed: an address typed in full still suggests its
 * contact, with the name the mail gave.
 */
internal fun UiState.suggestions(slot: RecipientSlot): List<MailAddress> {
    val field = recipients(slot)
    if (field.draft.isBlank()) return emptyList()
    val taken = listOf(to, cc, bcc)
        .flatMap { f -> ComposeRules.parseRecipients(f.tokens.map { it.text }).addresses }
        .map { it.address }
    return RecipientSuggestions.matching(contacts, field.draft, taken)
}
